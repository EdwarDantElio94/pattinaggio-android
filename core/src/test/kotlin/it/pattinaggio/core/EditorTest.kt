package it.pattinaggio.core

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class EditorTest {
    private val a = JumpMarker(10, 30, "A")
    private val b = JumpMarker(50, 70, "B")

    private fun ok(r: EditResult) = (r as EditResult.Ok).jumps

    @Test
    fun `aggiungere ordina e rifiuta sovrapposizioni e intervalli invalidi`() {
        assertEquals(listOf(a, b), ok(JumpEditor.add(listOf(b), 10, 30, "A")))
        assertTrue(JumpEditor.add(listOf(a), 25, 40) is EditResult.Rejected)
        assertTrue(JumpEditor.add(listOf(a), 40, 40) is EditResult.Rejected)
        assertTrue(JumpEditor.add(emptyList(), 40, 30) is EditResult.Rejected)
    }

    @Test
    fun `spostare i marcatori non puo incrociarsi ne sovrapporsi`() {
        val l = listOf(a, b)
        assertEquals(12, ok(JumpEditor.moveTakeoff(l, 0, 12))[0].takeoffFrame)
        assertTrue(JumpEditor.moveTakeoff(l, 0, 30) is EditResult.Rejected)
        assertTrue(JumpEditor.moveLanding(l, 0, 55) is EditResult.Rejected)
        assertTrue(JumpEditor.moveLanding(l, 0, 10) is EditResult.Rejected)
        assertEquals(40, ok(JumpEditor.moveLanding(l, 0, 40))[0].landingFrame)
    }

    @Test
    fun `indexAt rimuovi rinomina`() {
        val l = listOf(a, b)
        assertEquals(1, JumpEditor.indexAt(l, 60))
        assertEquals(-1, JumpEditor.indexAt(l, 40))
        assertEquals(listOf(b), ok(JumpEditor.remove(l, 0)))
        assertEquals("X", ok(JumpEditor.rename(l, 1, " X "))[1].name)
    }

    @Test
    fun `la copia salvata si rilegge e conserva gli altri file`() {
        val orig = EditorTest::class.java.classLoader.getResourceAsStream("golden/CASSY_2Lo_chiavi_extra.skproj")!!
            .use { SkprojReader.read(it).project }
        val newJumps = listOf(JumpMarker(5, 20, "Prova"), JumpMarker(100, 120))
        val out = ByteArrayOutputStream()
        SkprojWriter.write(orig, newJumps, out)
        val back = SkprojReader.read(ByteArrayInputStream(out.toByteArray())).project
        assertEquals(newJumps, back.jumps)
        assertEquals(orig.frames.size, back.frames.size)
        for ((name, bytes) in orig.entries) {
            if (name != "jumps.json") assertArrayEquals(bytes, back.entries[name], name)
        }
    }
}

class StatsTest {
    @Test
    fun `minimo e massimo sul volo coincidono con i valori del Python`() {
        val res = StatsTest::class.java.classLoader
        val p = SkprojReader.read(res.getResourceAsStream("golden/CASSY_2Lo.skproj")!!).project
        val exp = com.google.gson.JsonParser.parseString(res.getResourceAsStream("golden/expected.json")!!.readBytes().toString(Charsets.UTF_8)).asJsonObject
        val series = Angles.series(p.frames)
        val j = p.jumps[0]
        val stats = JumpStats.compute(series, p.frames, j)
        val frames = exp["frames"].asJsonArray
        for (s in stats) {
            val vals = frames.filter { it.asJsonObject["frame_number"].asInt in j.takeoffFrame..j.landingFrame }
                .mapNotNull { f -> f.asJsonObject["angles"].asJsonObject[s.name].takeIf { !it.isJsonNull }?.asDouble }
            if (vals.isEmpty()) { assertEquals(null, s.min); continue }
            assertEquals(vals.min(), s.min!!, 0.001, s.name)
            assertEquals(vals.max(), s.max!!, 0.001, s.name)
        }
        assertTrue(stats.any { it.atTakeoff != null })
    }
}
