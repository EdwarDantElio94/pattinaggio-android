package it.pattinaggio.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Aggiornamento dall'interno dell'app: all'apertura cerca l'ultima "release"
 * pubblicata su GitHub (tag build-N); se N è più alto della versione
 * installata, propone di scaricarla e installarla. Android chiede sempre una
 * conferma finale (non si può fare in modo del tutto silenzioso).
 */
object Updater {
    private const val REPO = "EdwarDantElio94/pattinaggio-android"

    class Release(val build: Int, val url: String, val size: Long)

    @Suppress("DEPRECATION")
    fun installedBuild(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode

    /** L'ultima release, o null se non c'è, non c'è rete o qualcosa non torna. */
    fun latest(): Release? {
        return try {
            val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "analisi-pattinaggio")
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val tag = j.getString("tag_name")
            if (!tag.startsWith("build-")) return null
            val build = tag.removePrefix("build-").toIntOrNull() ?: return null
            val assets = j.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) return Release(build, a.getString("browser_download_url"), a.optLong("size"))
            }
            null
        } catch (_: Throwable) { null }
    }

    fun download(context: Context, r: Release, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "aggiornamenti").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "app-${r.build}.apk")
        val c = URL(r.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "analisi-pattinaggio")
        check(c.responseCode == 200) { "download non riuscito (HTTP ${c.responseCode})" }
        val total = if (c.contentLengthLong > 0) c.contentLengthLong else r.size
        var done = 0L
        var last = -1
        c.inputStream.use { i ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct != last) { last = pct; onProgress(pct) }
                    }
                }
            }
        }
        check(out.length() > 1_000_000) { "file scaricato troppo piccolo" }
        return out
    }

    fun canInstall(context: Context) =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun install(context: Context, apk: File) {
        val pi = context.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        pi.openSession(id).use { s ->
            apk.inputStream().use { i ->
                s.openWrite("app.apk", 0, apk.length()).use { o -> i.copyTo(o); s.fsync(o) }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags)
            s.commit(pending.intentSender)
        }
    }
}

/** Riceve l'esito dell'installazione e apre la conferma di Android quando serve. */
class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (confirm != null) context.startActivity(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> android.widget.Toast.makeText(
                context, "Aggiornamento non riuscito: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""),
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }
}
