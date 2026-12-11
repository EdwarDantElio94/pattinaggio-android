package it.pattinaggio.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Versione più alta dello schema che questo lettore conosce. */
const val SUPPORTED_SCHEMA_VERSION = 1

class SkprojException(message: String) : Exception(message)

/**
 * Legge un file .skproj (zip). Regole del contratto (vedi SCHEMA.md):
 * i campi sconosciuti si ignorano sempre; se schema_version è più alto di
 * quello supportato lo si segnala in `warnings` ma si prova a leggere lo stesso.
 */
object SkprojReader {

    class Result(val project: Project, val warnings: List<String>)

    fun read(input: InputStream): Result {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) files[e.name] = zip.readBytes()
            }
        }
        val projectJson = files["project.json"] ?: throw SkprojException("project.json mancante: non è un progetto valido")
        val manifestJson = files["frame_data/manifest.json"] ?: throw SkprojException("frame_data/manifest.json mancante")
        val framesGz = files["frame_data/frames.jsonl.gz"] ?: throw SkprojException("frame_data/frames.jsonl.gz mancante")

        val warnings = ArrayList<String>()
        val pj = parseObject(projectJson)
        val info = ProjectInfo(pj.int("schema_version"), pj.str("video_name"), pj.str("created_at"))
        if ((info.schemaVersion ?: 0) > SUPPORTED_SCHEMA_VERSION) {
            warnings += "Il progetto usa lo schema ${info.schemaVersion}, più recente di quello conosciuto " +
                "($SUPPORTED_SCHEMA_VERSION): alcune informazioni potrebbero non essere mostrate."
        }

        val mj = parseObject(manifestJson)
        val manifest = Manifest(
            schemaVersion = mj.int("schema_version"),
            fps = mj.dbl("fps") ?: throw SkprojException("fps mancante nel manifest"),
            width = mj.int("width") ?: 0,
            height = mj.int("height") ?: 0,
            nFrames = mj.int("n_frames") ?: 0,
        )

        val frames = ArrayList<FrameRecord>()
        GZIPInputStream(framesGz.inputStream()).bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isBlank()) continue
                frames += parseFrame(JsonParser.parseString(line).asJsonObject)
            }
        }

        val jumps = files["jumps.json"]?.let { bytes ->
            val arr = JsonParser.parseString(String(bytes, Charsets.UTF_8))
            if (arr.isJsonArray) arr.asJsonArray.mapNotNull { parseJump(it) } else emptyList()
        } ?: emptyList()

        val config = files["config.json"]?.let { String(it, Charsets.UTF_8) }
        return Result(Project(info, manifest, frames, jumps, config, files), warnings)
    }

    private fun parseObject(bytes: ByteArray): JsonObject =
        JsonParser.parseString(String(bytes, Charsets.UTF_8)).asJsonObject

    private fun parseJump(e: JsonElement): JumpMarker? {
        if (!e.isJsonObject) return null
        val o = e.asJsonObject
        val t = o.int("takeoff_frame") ?: return null
        val l = o.int("landing_frame") ?: return null
        return JumpMarker(t, l, o.str("name") ?: "")
    }

    private fun parseKeypoints(a: JsonElement?): List<Keypoint> {
        if (a == null || !a.isJsonArray) return emptyList()
        val out = ArrayList<Keypoint>()
        for (e in a.asJsonArray) {
            if (!e.isJsonObject) continue
            val o = e.asJsonObject
            val name = o.str("name") ?: continue
            val x = o.dbl("x") ?: continue
            val y = o.dbl("y") ?: continue
            out += Keypoint(name, x, y, o.dbl("confidence") ?: 0.0)
        }
        return out
    }

    private fun parseFrame(o: JsonObject): FrameRecord {
        val derived = o.get("derived")?.takeIf { it.isJsonObject }?.asJsonObject
        return FrameRecord(
            frameNumber = o.int("frame_number") ?: throw SkprojException("record senza frame_number"),
            trackingState = o.str("tracking_state") ?: "",
            interpolated = derived?.get("interpolated")?.let { it.isJsonPrimitive && it.asBoolean } ?: false,
            keypoints = parseKeypoints(o.get("keypoints")),
            smoothed = parseKeypoints(derived?.get("smoothed_keypoints")),
            timestampMs = o.dbl("timestamp_ms") ?: 0.0,
            fps = o.dbl("fps") ?: 0.0,
            bbox = o.get("bbox")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
                if (it.isJsonPrimitive && it.asJsonPrimitive.isNumber) it.asDouble else null
            } ?: emptyList(),
            trackingSwitch = o.get("tracking_switch")?.let { it.isJsonPrimitive && it.asBoolean } ?: false,
        )
    }

    private fun JsonObject.str(k: String): String? =
        get(k)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.int(k: String): Int? =
        get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

    private fun JsonObject.dbl(k: String): Double? =
        get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
}
