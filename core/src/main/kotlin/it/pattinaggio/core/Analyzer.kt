package it.pattinaggio.core

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Ciò che serve dai modelli: il resto (tracker, glitch, file) è in questo modulo. */
interface PoseBackend {
    /** Caselle (x1, y1, x2, y2) delle persone trovate nel fotogramma. */
    fun detect(frame: FrameImage): List<DoubleArray>

    /** Posa dentro una casella: 26 coppie (x, y) e 26 punteggi. */
    fun pose(frame: FrameImage, bbox: DoubleArray): PoseOutput
}

class PoseOutput(val xy: DoubleArray, val scores: DoubleArray)

/**
 * Analisi di un video, un fotogramma alla volta, con la stessa logica della
 * pipeline Windows: persone -> tracker -> record; alla fine i glitch isolati
 * fra due fotogrammi buoni si correggono con la media dei vicini (nel campo
 * `smoothed`, il dato grezzo non si tocca).
 *
 * `detectorEvery` = 1: il rilevatore gira a ogni fotogramma (come Windows).
 * Più alto: nei fotogrammi in mezzo si usa la casella prevista dal tracker,
 * allargata, per risparmiare tempo. Il rilevatore gira comunque subito se il
 * pattinatore non è agganciato.
 */
class Analyzer(
    private val backend: PoseBackend,
    val width: Int,
    val height: Int,
    val fps: Double,
    private val trackerConfig: TrackerConfig = TrackerConfig(),
    private val detectorEvery: Int = 1,
) {
    private val tracker = SkaterTracker(width, height, trackerConfig)
    private val raw = ArrayList<FrameRecord>()
    private var lastState = "lost"
    private var detectorRuns = 0

    val detectorCalls: Int get() = detectorRuns
    val framesDone: Int get() = raw.size

    fun process(frameNumber: Int, frame: FrameImage) {
        val needDetect = detectorEvery <= 1 || frameNumber % detectorEvery == 0 ||
            !tracker.initialized || lastState != "tracked"
        val boxes: List<DoubleArray> = if (needDetect) {
            detectorRuns++
            backend.detect(frame)
        } else {
            listOf(expand(tracker.kf!!.currentBbox(), 0.12))
        }
        val dets = ArrayList<Detection>()
        boxes.forEachIndexed { i, b ->
            val out = backend.pose(frame, b)
            val kps = Halpe26.NAMES.mapIndexed { j, n -> Keypoint(n, out.xy[2 * j], out.xy[2 * j + 1], out.scores[j]) }
            val valid = kps.filter { it.confidence > 0.05 }
            if (valid.isEmpty()) return@forEachIndexed
            val bb = doubleArrayOf(valid.minOf { it.x }, valid.minOf { it.y }, valid.maxOf { it.x }, valid.maxOf { it.y })
            dets.add(Detection(bb, kps.sumOf { it.confidence } / kps.size, kps, i))
        }
        val res = tracker.update(dets)
        lastState = res.state
        raw.add(
            FrameRecord(
                frameNumber = frameNumber,
                trackingState = res.state,
                interpolated = false,
                keypoints = res.detection?.keypoints ?: emptyList(),
                smoothed = emptyList(),
                timestampMs = frameNumber / fps * 1000.0,
                fps = fps,
                bbox = res.bbox.toList(),
                trackingSwitch = res.switch,
            )
        )
    }

    private fun expand(b: DoubleArray, f: Double): DoubleArray {
        val w = b[2] - b[0]
        val h = b[3] - b[1]
        return doubleArrayOf(b[0] - w * f, b[1] - h * f, b[2] + w * f, b[3] + h * f)
    }

    /** Applica la correzione dei glitch isolati e dà i record finali. */
    fun finish(): List<FrameRecord> {
        val out = ArrayList<FrameRecord>(raw.size)
        for (i in raw.indices) {
            val prev = raw.getOrNull(i - 1)
            val next = raw.getOrNull(i + 1)
            val r = raw[i]
            if (prev != null && next != null && Glitch.isIsolatedGlitch(r, prev, next)) {
                out.add(r.copy(interpolated = true, smoothed = Glitch.interpolate(prev, next)))
            } else out.add(r)
        }
        return out
    }

    companion object {
        /** Scrive un .skproj valido anche per l'app Windows (stessi file e stesse chiavi). */
        fun buildSkproj(
            records: List<FrameRecord>, videoName: String, width: Int, height: Int, fps: Double,
            modelName: String, cfg: TrackerConfig = TrackerConfig(), jumps: List<JumpMarker> = emptyList(),
            createdAt: String = OffsetDateTime.now(ZoneOffset.UTC).toString(),
        ): ByteArray {
            val gson = GsonBuilder().setPrettyPrinting().serializeNulls().create()
            val project = JsonObject().apply {
                addProperty("schema_version", 1)
                addProperty("video_name", videoName)
                addProperty("video_path_hint", "")
                addProperty("created_at", createdAt)
                addProperty("frame_data_schema_version", 1)
            }
            val manifest = JsonObject().apply {
                addProperty("schema_version", 1)
                addProperty("video_name", videoName)
                addProperty("fps", fps)
                addProperty("width", width)
                addProperty("height", height)
                addProperty("model_name", modelName)
                addProperty("n_frames", records.size)
            }
            // Solo chiavi che anche le versioni Windows meno recenti conoscono.
            val config = JsonObject().apply {
                addProperty("model", "real")
                addProperty("device", "cpu")
                addProperty("max_samples_per_category", 20)
                add("max_frames", com.google.gson.JsonNull.INSTANCE)
                addProperty("iou_threshold", cfg.iouThreshold)
                addProperty("max_frames_lost", cfg.maxFramesLost)
                addProperty("max_area_ratio", cfg.maxAreaRatio)
                addProperty("min_height_width_ratio", cfg.minHeightWidthRatio)
                addProperty("edge_margin_ratio", cfg.edgeMarginRatio)
                addProperty("reacquire_edge_fraction", cfg.reacquireEdgeFraction)
                addProperty("reacquire_size_ratio_min", cfg.reacquireSizeRatioMin)
                addProperty("reacquire_size_ratio_max", cfg.reacquireSizeRatioMax)
            }
            val framesGz = ByteArrayOutputStream().also { bos ->
                GZIPOutputStream(bos).bufferedWriter(Charsets.UTF_8).use { w ->
                    val compact = GsonBuilder().serializeNulls().create()
                    for (r in records) {
                        w.write(compact.toJson(recordJson(r)))
                        w.write("\n")
                    }
                }
            }.toByteArray()

            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
                put("project.json", gson.toJson(project).toByteArray())
                put("frame_data/manifest.json", gson.toJson(manifest).toByteArray())
                put("frame_data/frames.jsonl.gz", framesGz)
                put("config.json", gson.toJson(config).toByteArray())
                put("jumps.json", SkprojWriter.jumpsJson(jumps).toByteArray())
            }
            return out.toByteArray()
        }

        private fun kpJson(k: Keypoint) = JsonObject().apply {
            addProperty("name", k.name); addProperty("x", k.x); addProperty("y", k.y); addProperty("confidence", k.confidence)
        }

        fun recordJson(r: FrameRecord): JsonObject = JsonObject().apply {
            addProperty("frame_number", r.frameNumber)
            addProperty("timestamp_ms", r.timestampMs)
            addProperty("fps", r.fps)
            add("bbox", JsonArray().also { a -> r.bbox.forEach { a.add(it) } })
            addProperty("tracking_state", r.trackingState)
            addProperty("tracking_switch", r.trackingSwitch)
            add("keypoints", JsonArray().also { a -> r.keypoints.forEach { a.add(kpJson(it)) } })
            add("derived", JsonObject().also { d ->
                if (r.interpolated) {
                    d.add("smoothed_keypoints", JsonArray().also { a -> r.smoothed.forEach { a.add(kpJson(it)) } })
                    d.addProperty("interpolated", true)
                }
            })
        }
    }
}
