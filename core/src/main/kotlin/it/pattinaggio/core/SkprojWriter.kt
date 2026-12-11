package it.pattinaggio.core

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Scrive una copia del progetto con la lista dei salti aggiornata. Tutti gli
 * altri file dello zip restano identici byte per byte; jumps.json segue il
 * formato che legge anche l'app Windows (takeoff_frame, landing_frame, name).
 */
object SkprojWriter {

    fun jumpsJson(jumps: List<JumpMarker>): String {
        val arr = JsonArray()
        for (j in jumps) {
            arr.add(JsonObject().apply {
                addProperty("takeoff_frame", j.takeoffFrame)
                addProperty("landing_frame", j.landingFrame)
                addProperty("name", j.name)
            })
        }
        return GsonBuilder().setPrettyPrinting().create().toJson(arr)
    }

    fun write(project: Project, jumps: List<JumpMarker>, out: OutputStream) {
        if (project.entries.isEmpty()) throw SkprojException("progetto senza contenuto originale da copiare")
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in project.entries) {
                if (name == "jumps.json") continue
                z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry()
            }
            z.putNextEntry(ZipEntry("jumps.json"))
            z.write(jumpsJson(jumps).toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
    }
}
