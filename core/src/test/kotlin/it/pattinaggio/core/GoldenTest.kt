package it.pattinaggio.core

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.math.abs

/**
 * Confronta i risultati del Kotlin con quelli calcolati dal Python
 * (golden/CASSY_2Lo/expected.json). Tolleranze: vedi GOLDEN.md.
 */
class GoldenTest {

    private val expected: JsonObject = resource("golden/expected.json").readBytes()
        .toString(Charsets.UTF_8).let { JsonParser.parseString(it).asJsonObject }

    private fun resource(path: String) =
        GoldenTest::class.java.classLoader.getResourceAsStream(path) ?: error("risorsa mancante: $path")

    private fun load(name: String): Project {
        val r = SkprojReader.read(resource("golden/$name"))
        assertTrue(r.warnings.isEmpty(), "avvisi inattesi: ${r.warnings}")
        return r.project
    }

    private fun near(label: String, exp: Double, got: Double, tol: Double, relative: Boolean) {
        val limit = if (relative) tol * maxOf(1.0, abs(exp), abs(got)) else tol
        if (abs(exp - got) > limit) fail<Unit>("$label: atteso $exp, ottenuto $got (tolleranza $limit)")
    }

    private fun JsonElement.dblOrNull(): Double? = if (isJsonNull) null else asDouble

    @ParameterizedTest
    @ValueSource(strings = ["CASSY_2Lo.skproj", "CASSY_2Lo_chiavi_extra.skproj"])
    fun `risultati identici al Python`(file: String) {
        val p = load(file)
        val fps = expected["fps"].asDouble
        near("fps", fps, p.fps, 1e-9, true)
        assertEquals(expected["width"].asInt, p.manifest.width)
        assertEquals(expected["height"].asInt, p.manifest.height)
        assertEquals(expected["n_frames"].asInt, p.frames.size)
        assertEquals(expected["project"].asJsonObject["video_name"].asString, p.info.videoName)

        // nomi degli angoli
        assertEquals(expected["angle_names"].asJsonArray.map { it.asString }, Angles.ALL_NAMES)

        checkFrames(p, expected["frames"].asJsonArray)
        checkJumps(p, expected["jumps"].asJsonArray, fps)
    }

    private fun checkFrames(p: Project, frames: JsonArray) {
        assertEquals(frames.size(), p.frames.size)
        for ((i, fe) in frames.withIndex()) {
            val e = fe.asJsonObject
            val rec = p.frames[i]
            val fn = e["frame_number"].asInt
            assertEquals(fn, rec.frameNumber)
            assertEquals(e["tracking_state"].asString, rec.trackingState, "stato fotogramma $fn")
            assertEquals(e["interpolated"].asBoolean, rec.interpolated, "interpolato fotogramma $fn")

            val angles = Angles.computeAll(rec.effectiveKeypoints)
            val ea = e["angles"].asJsonObject
            for (name in Angles.ALL_NAMES) {
                val exp = ea[name].dblOrNull()
                val got = angles[name]
                if (exp == null || got == null) {
                    assertEquals(exp == null, got == null, "angolo $name nullo? fotogramma $fn")
                } else near("angolo $name fotogramma $fn", exp, got, 0.001, false)
            }

            val sp = if (rec.trackingState == "tracked") Trajectory.skatePoint(rec.effectiveKeypoints) else null
            val esp = e["skate_point"]
            if (esp.isJsonNull) {
                assertTrue(sp == null, "punto pattini inatteso al fotogramma $fn")
            } else {
                assertTrue(sp != null, "punto pattini mancante al fotogramma $fn")
                near("pattini x $fn", esp.asJsonArray[0].asDouble, sp!!.first, 1e-6, false)
                near("pattini y $fn", esp.asJsonArray[1].asDouble, sp.second, 1e-6, false)
            }
        }
    }

    private fun checkJumps(p: Project, jumps: JsonArray, fps: Double) {
        assertEquals(jumps.size(), p.jumps.size)
        for ((i, je) in jumps.withIndex()) {
            val e = je.asJsonObject
            val j = p.jumps[i]
            assertEquals(e["name"].asString, j.name)
            assertEquals(e["takeoff_frame"].asInt, j.takeoffFrame)
            assertEquals(e["landing_frame"].asInt, j.landingFrame)
            val ft = Jumps.flightTimeS(j, fps)
            near("tempo di volo", e["flight_time_s"].asDouble, ft, 1e-9, true)
            val h = Jumps.estimateHeight(ft, fps)
            near("altezza", e["height_cm"].asDouble, h.cm, 1e-9, true)
            near("margine cm", e["height_margin_cm"].asDouble, h.marginCm, 1e-9, true)
            near("margine %", e["height_margin_pct"].asDouble, h.marginPct, 1e-9, true)
            assertEquals(e["height_text"].asString, Jumps.heightText(h), "testo altezza")

            val te = e["trajectory"].asJsonObject
            val t = Trajectory.build(p.byFrame, j.takeoffFrame, j.landingFrame)
            assertEquals(te["n_flight_frames"].asInt, t.nFlightFrames)
            assertEquals(te["has_parabola"].asBoolean, t.hasParabola, "parabola presente (${j.name})")
            assertEquals(te["fit_reason"].asString, t.fitReason)
            val ep = te["points"].asJsonArray
            assertEquals(ep.size(), t.points.size, "numero punti misurati")
            for ((k, pe) in ep.withIndex()) {
                val a = pe.asJsonArray
                assertEquals(a[0].asInt, t.points[k].frame)
                near("punto $k x", a[1].asDouble, t.points[k].x, 1e-6, false)
                near("punto $k y", a[2].asDouble, t.points[k].y, 1e-6, false)
            }
            if (te["has_parabola"].asBoolean) {
                te["x_coef"].asJsonArray.forEachIndexed { k, v -> near("x_coef[$k]", v.asDouble, t.xCoef!![k], 1e-6, true) }
                te["y_coef"].asJsonArray.forEachIndexed { k, v -> near("y_coef[$k]", v.asDouble, t.yCoef!![k], 1e-6, true) }
                near("rms_px", te["rms_px"].asDouble, t.rmsPx!!, 1e-6, true)
            }
        }
    }
}
