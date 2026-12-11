package it.pattinaggio.core

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.exp

class AnalysisTest {

    private fun res(path: String) = AnalysisTest::class.java.classLoader.getResourceAsStream(path)!!

    // ---------- tracker: stesso copione del Python ----------
    @Test
    fun `il tracker da gli stessi stati e le stesse caselle del Python`() {
        val scenarios = JsonParser.parseString(res("golden/tracker_scenarios.json").readBytes().toString(Charsets.UTF_8)).asJsonArray
        for ((si, sc) in scenarios.withIndex()) {
            val o = sc.asJsonObject
            val fs = o["frame_size"].asJsonArray
            val tr = SkaterTracker(fs[0].asInt, fs[1].asInt)
            val frames = o["frames"].asJsonArray
            val exp = o["expected"].asJsonArray
            for (t in 0 until frames.size()) {
                val dets = frames[t].asJsonObject["detections"].asJsonArray.mapIndexed { i, b ->
                    Detection(b.asJsonArray.map { it.asDouble }.toDoubleArray(), 1.0, emptyList(), i)
                }
                val r = tr.update(dets)
                val e = exp[t].asJsonObject
                val label = "scenario $si fotogramma $t"
                assertEquals(e["state"].asString, r.state, label)
                assertEquals(e["switch"].asBoolean, r.switch, label)
                val ei = e["det_index"]
                assertEquals(if (ei.isJsonNull) null else ei.asInt, r.detection?.rawIndex, label)
                val eb = e["bbox"].asJsonArray.map { it.asDouble }
                for (k in 0..3) assertTrue(abs(eb[k] - r.bbox[k]) < 1e-6, "$label bbox[$k]: ${eb[k]} vs ${r.bbox[k]}")
            }
        }
    }

    // ---------- glitch: sui dati reali, devono ritrovare i fotogrammi corretti dal Python ----------
    @Test
    fun `i glitch isolati sono gli stessi del Python sui dati reali`() {
        val p = SkprojReader.read(res("golden/CASSY_2Lo.skproj")).project
        // il Python ha salvato smoothed solo dove ha corretto; i grezzi sono in `keypoints`
        val out = ArrayList<FrameRecord>()
        for (i in p.frames.indices) {
            val prev = p.frames.getOrNull(i - 1); val next = p.frames.getOrNull(i + 1)
            val r = p.frames[i]
            val gl = prev != null && next != null && Glitch.isIsolatedGlitch(r, prev, next)
            assertEquals(r.interpolated, gl, "glitch fotogramma ${r.frameNumber}")
            if (gl) {
                val sm = Glitch.interpolate(prev!!, next!!)
                assertEquals(r.smoothed.size, sm.size)
                for (k in sm.indices) {
                    assertEquals(r.smoothed[k].name, sm[k].name)
                    assertTrue(abs(r.smoothed[k].x - sm[k].x) < 1e-9 && abs(r.smoothed[k].y - sm[k].y) < 1e-9)
                }
            }
            out.add(r)
        }
        assertTrue(p.frames.any { it.interpolated }, "il progetto di prova dovrebbe avere almeno un glitch")
    }

    // ---------- orchestrazione: un finto modello che rilegge i punti del progetto reale ----------
    private class Replay(val p: Project) : PoseBackend {
        var current = 0
        override fun detect(frame: FrameImage): List<DoubleArray> {
            val r = p.frames[current]
            if (r.keypoints.isEmpty()) return emptyList()
            return listOf(doubleArrayOf(0.0, 0.0, 1.0, 1.0))
        }
        override fun pose(frame: FrameImage, bbox: DoubleArray): PoseOutput {
            val kps = p.frames[current].keypoints
            return PoseOutput(DoubleArray(52) { if (it % 2 == 0) kps[it / 2].x else kps[it / 2].y }, DoubleArray(26) { kps[it].confidence })
        }
    }

    @Test
    fun `l'analisi completa riproduce stati e correzioni del progetto reale e il file si rilegge`() {
        val p = SkprojReader.read(res("golden/CASSY_2Lo.skproj")).project
        val be = Replay(p)
        val a = Analyzer(be, p.manifest.width, p.manifest.height, p.fps)
        val img = FrameImage(IntArray(4), 2, 2)
        for (r in p.frames) { be.current = r.frameNumber; a.process(r.frameNumber, img) }
        val recs = a.finish()
        assertEquals(p.frames.size, recs.size)
        for (i in recs.indices) {
            assertEquals(p.frames[i].interpolated, recs[i].interpolated, "interpolato ${recs[i].frameNumber}")
            if (p.frames[i].trackingState == "tracked") assertEquals("tracked", recs[i].trackingState, "stato ${recs[i].frameNumber}")
        }
        val bytes = Analyzer.buildSkproj(recs, "x.mp4", p.manifest.width, p.manifest.height, p.fps, "test")
        val back = SkprojReader.read(ByteArrayInputStream(bytes))
        assertTrue(back.warnings.isEmpty())
        assertEquals(recs.size, back.project.frames.size)
        assertEquals(recs.map { it.interpolated }, back.project.frames.map { it.interpolated })
        assertEquals(recs[10].keypoints, back.project.frames[10].keypoints)
        assertEquals(recs[10].bbox, back.project.frames[10].bbox)
    }

    // ---------- codec: casi con risposta nota ----------
    @Test
    fun `preprocess RTMPose campiona il punto giusto su un'immagine lineare`() {
        val w = 100; val h = 200
        // blu = x + 2y, verde = 0, rosso = 0 (valori < 256 solo su una parte: usiamo x + y/2 per restare nel byte)
        val px = IntArray(w * h) { i -> val x = i % w; val y = i / w; (x + y / 2) and 0xFF }
        val img = FrameImage(px, w, h)
        val inW = 48; val inH = 64
        val bbox = doubleArrayOf(25.0, 50.0, 75.0, 150.0)
        val prep = RtmPoseCodec.preprocess(img, bbox, inW, inH)
        assertArrayEquals(doubleArrayOf(50.0, 100.0), prep.center, 1e-9)
        // scala: 62.5 x 125 -> proporzioni 0.75 -> larghezza 93.75
        assertEquals(93.75, prep.scale[0], 1e-9)
        assertEquals(125.0, prep.scale[1], 1e-9)
        val k = inW / 93.75
        for ((dx, dy) in listOf(24 to 32, 10 to 20, 40 to 50)) {
            val sx = 50.0 + (dx - inW / 2.0) / k
            val sy = 100.0 + (dy - inH / 2.0) / k
            val expectedBlue = sx + sy / 2   // lineare: l'interpolazione bilineare è esatta lontano dai salti di int
            val got = prep.input[dy * inW + dx] * RtmPoseCodec.STD[0] + RtmPoseCodec.MEAN[0]
            assertEquals(expectedBlue, got, 0.6, "pixel $dx,$dy")  // y/2 intero introduce un po' di scalino
        }
    }

    @Test
    fun `decode SimCC mette i punti dove devono stare`() {
        val k = 26; val inW = 192; val inH = 256
        val wx = inW * 2; val wy = inH * 2
        val sx = FloatArray(k * wx); val sy = FloatArray(k * wy)
        for (j in 0 until k) { sx[j * wx + 100 + j] = 0.9f; sy[j * wy + 200 + 2 * j] = 0.7f }
        val center = doubleArrayOf(300.0, 400.0); val scale = doubleArrayOf(192.0, 256.0)  // 1 pixel modello = 1 pixel video
        val d = RtmPoseCodec.decode(sx, sy, k, wx, wy, center, scale, inW, inH)
        for (j in 0 until k) {
            assertEquals((100 + j) / 2.0 + 300 - 96, d.xy[2 * j], 1e-9)
            assertEquals((200 + 2 * j) / 2.0 + 400 - 128, d.xy[2 * j + 1], 1e-9)
            assertEquals(0.8, d.scores[j], 1e-6)
        }
        // risposta nulla: punto a -1 e punteggio 0
        val z = RtmPoseCodec.decode(FloatArray(wx), FloatArray(wy), 1, wx, wy, center, scale, inW, inH)
        assertEquals(0.0, z.scores[0], 0.0)
        assertEquals(-0.5 + 300 - 96, z.xy[0], 1e-9)
    }

    @Test
    fun `YOLOX decodifica una casella nota e fa pulizia dei doppioni`() {
        val inH = 64; val inW = 64; val cols = 6   // 1 classe
        val n = 8 * 8 + 4 * 4 + 2 * 2
        val out = FloatArray(n * cols)
        fun set(i: Int, cx: Float, cy: Float, w: Float, h: Float, obj: Float, cls: Float) {
            val o = i * cols
            out[o] = cx; out[o + 1] = cy; out[o + 2] = w; out[o + 3] = h; out[o + 4] = obj; out[o + 5] = cls
        }
        // ancora 0 del livello stride 8 (cella 0,0): centro = (dx + 0)*8
        set(0, 3.0f, 4.0f, kotlin.math.ln(2.0).toFloat(), kotlin.math.ln(3.0).toFloat(), 0.95f, 0.9f)   // cx=24 cy=32 w=16 h=24
        set(1, 2.0f, 4.0f, kotlin.math.ln(2.0).toFloat(), kotlin.math.ln(3.0).toFloat(), 0.9f, 0.9f)    // cella (1,0): cx=24 cy=32 stessa casella
        set(5, 0.0f, 0.0f, 0.0f, 0.0f, 0.5f, 0.5f)                                                       // sotto soglia
        val boxes = YoloxCodec.postprocess(out, n, cols, inH, inW, 0.5)
        assertEquals(1, boxes.size)
        val b = boxes[0]
        assertEquals((24.0 - 8) / 0.5, b.x1, 1e-4); assertEquals((32.0 - 12) / 0.5, b.y1, 1e-4)
        assertEquals((24.0 + 8) / 0.5, b.x2, 1e-4); assertEquals((32.0 + 12) / 0.5, b.y2, 1e-4)
        assertEquals(0.95 * 0.9, b.score, 1e-6)
    }

    @Test
    fun `YOLOX preprocess mantiene le proporzioni e riempie con 114`() {
        val w = 40; val h = 20
        val img = FrameImage(IntArray(w * h) { 0xFF000000.toInt() or (200 shl 16) or (100 shl 8) or 50 }, w, h)  // R=200 G=100 B=50
        val p = YoloxCodec.preprocess(img, 32, 32)
        assertEquals(0.8, p.ratio, 1e-12)
        val plane = 32 * 32
        assertEquals(50f, p.input[0]); assertEquals(100f, p.input[plane]); assertEquals(200f, p.input[2 * plane])  // BGR
        assertEquals(114f, p.input[20 * 32 + 5])   // sotto l'immagine ridimensionata (16 righe)
        @Suppress("UNUSED_VARIABLE") val unused = exp(0.0)
    }
}
