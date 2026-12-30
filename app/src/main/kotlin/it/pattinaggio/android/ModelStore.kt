package it.pattinaggio.android

import android.content.Context
import java.io.File

/**
 * I due modelli (rilevatore di persone e posa) sono dentro l'APK: la prima volta
 * si copiano nella memoria dell'app, poi si riusano. Nessuna scelta manuale.
 */
object ModelStore {
    const val DETECTOR_ASSET = "models/rilevatore.onnx"
    const val POSE_ASSET = "models/posa.onnx"

    class Models(val detector: File, val pose: File)

    fun ensure(context: Context): Models {
        val dir = File(context.filesDir, "modelli").apply { mkdirs() }
        val det = copyIfNeeded(context, DETECTOR_ASSET, File(dir, "rilevatore.onnx"))
        val pose = copyIfNeeded(context, POSE_ASSET, File(dir, "posa.onnx"))
        return Models(det, pose)
    }

    private fun copyIfNeeded(context: Context, asset: String, dest: File): File {
        val size = try {
            context.assets.openFd(asset).use { it.length }
        } catch (t: Throwable) {
            throw IllegalStateException("L'APK non contiene i modelli ($asset): va ricompilato.")
        }
        if (dest.exists() && dest.length() == size) return dest
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        context.assets.open(asset).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        if (!tmp.renameTo(dest)) throw IllegalStateException("Non riesco a preparare ${dest.name}")
        return dest
    }
}
