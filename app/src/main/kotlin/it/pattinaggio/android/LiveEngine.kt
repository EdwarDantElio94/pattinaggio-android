package it.pattinaggio.android

import it.pattinaggio.core.Detection
import it.pattinaggio.core.FrameImage
import it.pattinaggio.core.Halpe26
import it.pattinaggio.core.Keypoint
import it.pattinaggio.core.SkaterTracker
import it.pattinaggio.core.PoseBackend

/**
 * Motore del Live: segue il pattinatore sul flusso della fotocamera.
 * - il rilevatore gira su un thread a parte, sull'ultimo fotogramma
 *   disponibile, e serve solo ad agganciare il pattinatore (all'inizio e
 *   quando lo si perde);
 * - la posa gira a ogni fotogramma sulla casella prevista dal tracker.
 * Nessuna analisi, nessun salvataggio: solo scheletro e tempi.
 */
class LiveEngine(private val backend: PoseBackend) {

    class Result(
        val keypoints: List<Keypoint>,
        val frameW: Int,
        val frameH: Int,
        val state: String,
        val poseMs: Double,
        val detectorMs: Double,
        val fps: Double,
    )

    @Volatile private var latestFrame: FrameImage? = null
    @Volatile private var detBoxes: List<DoubleArray> = emptyList()
    @Volatile private var detMs = 0.0
    @Volatile private var running = true
    private var detThread: Thread? = null

    private var tracker: SkaterTracker? = null
    private var sizeW = 0
    private var sizeH = 0
    private var lastState = "lost"
    private var poseMsAvg = 0.0
    private var lastTime = 0L
    private var fpsAvg = 0.0

    fun start() {
        detThread = Thread {
            var seen: FrameImage? = null
            while (running) {
                val f = latestFrame
                if (f == null || f === seen) { Thread.sleep(5); continue }
                seen = f
                val t0 = System.nanoTime()
                try {
                    detBoxes = backend.detect(f)
                } catch (_: Throwable) { detBoxes = emptyList() }
                detMs = (System.nanoTime() - t0) / 1e6
            }
        }.apply { isDaemon = true; name = "live-detector"; start() }
    }

    fun stop() { running = false }

    private fun expand(b: DoubleArray, f: Double): DoubleArray {
        val w = b[2] - b[0]; val h = b[3] - b[1]
        return doubleArrayOf(b[0] - w * f, b[1] - h * f, b[2] + w * f, b[3] + h * f)
    }

    fun onFrame(img: FrameImage): Result {
        if (tracker == null || img.width != sizeW || img.height != sizeH) {
            tracker = SkaterTracker(img.width, img.height); sizeW = img.width; sizeH = img.height; lastState = "lost"
        }
        val tr = tracker!!
        latestFrame = img
        val t0 = System.nanoTime()
        val tracked = tr.initialized && lastState == "tracked"
        val boxes = if (tracked) listOf(expand(tr.kf!!.currentBbox(), 0.12))
        else detBoxes.sortedByDescending { (it[2] - it[0]) * (it[3] - it[1]) }.take(3)
        val dets = ArrayList<Detection>()
        boxes.forEachIndexed { i, b ->
            val out = backend.pose(img, b)
            val kps = Halpe26.NAMES.mapIndexed { j, n -> Keypoint(n, out.xy[2 * j], out.xy[2 * j + 1], out.scores[j]) }
            val valid = kps.filter { it.confidence > 0.05 }
            if (valid.isEmpty()) return@forEachIndexed
            val bb = doubleArrayOf(valid.minOf { it.x }, valid.minOf { it.y }, valid.maxOf { it.x }, valid.maxOf { it.y })
            dets.add(Detection(bb, kps.sumOf { it.confidence } / kps.size, kps, i))
        }
        val res = tr.update(dets)
        lastState = res.state
        val ms = (System.nanoTime() - t0) / 1e6
        poseMsAvg = if (poseMsAvg == 0.0) ms else poseMsAvg * 0.9 + ms * 0.1
        val now = System.nanoTime()
        if (lastTime != 0L) {
            val inst = 1e9 / (now - lastTime)
            fpsAvg = if (fpsAvg == 0.0) inst else fpsAvg * 0.9 + inst * 0.1
        }
        lastTime = now
        return Result(res.detection?.keypoints ?: emptyList(), img.width, img.height, res.state, poseMsAvg, detMs, fpsAvg)
    }
}
