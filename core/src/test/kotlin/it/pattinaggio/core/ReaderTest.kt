package it.pattinaggio.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReaderTest {

    private fun zip(projectJson: String, withFrames: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("project.json")); z.write(projectJson.toByteArray()); z.closeEntry()
            if (withFrames) {
                z.putNextEntry(ZipEntry("frame_data/manifest.json"))
                z.write("""{"schema_version":1,"fps":30.0,"width":10,"height":20,"n_frames":1,"x":1}""".toByteArray())
                z.closeEntry()
                val gz = ByteArrayOutputStream()
                GZIPOutputStream(gz).use {
                    it.write("""{"frame_number":0,"tracking_state":"tracked","keypoints":[],"derived":{},"altro":1}""".toByteArray())
                    it.write("\n".toByteArray())
                }
                z.putNextEntry(ZipEntry("frame_data/frames.jsonl.gz")); z.write(gz.toByteArray()); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `schema piu recente produce un avviso ma si legge`() {
        val r = SkprojReader.read(ByteArrayInputStream(zip("""{"schema_version":99,"video_name":"a.mp4"}""")))
        assertEquals(1, r.warnings.size)
        assertEquals(1, r.project.frames.size)
    }

    @Test
    fun `file non valido da errore chiaro`() {
        val ex = assertThrows(SkprojException::class.java) {
            SkprojReader.read(ByteArrayInputStream(zip("""{"schema_version":1}""", withFrames = false)))
        }
        assertTrue(ex.message!!.contains("manifest"))
    }

    @Test
    fun `altezza zero se il volo non e calcolabile`() {
        val h = Jumps.estimateHeight(0.0, 30.0)
        assertEquals(0.0, h.cm)
        assertEquals(null, Jumps.heightText(h))
    }

    @Test
    fun `polyfit ritrova una parabola esatta`() {
        val t = DoubleArray(9) { it - 4.0 }
        val y = DoubleArray(9) { 2 * t[it] * t[it] - 3 * t[it] + 5 }
        val c = Trajectory.polyfit(t, y, 2)
        assertEquals(2.0, c[0], 1e-9); assertEquals(-3.0, c[1], 1e-9); assertEquals(5.0, c[2], 1e-9)
    }
}
