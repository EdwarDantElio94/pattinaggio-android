package it.pattinaggio.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import it.pattinaggio.core.Analyzer
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Analizza un video sul telefono: si sceglie il video, si preme Avvia.
 * I modelli sono già nell'APK. Alla fine restituisce il progetto al visore.
 */
class AnalysisActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var cancel = false
    @Volatile private var running = false
    private val reqVideo = 3003

    private lateinit var status: TextView
    private lateinit var startBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var modeGroup: RadioGroup
    private var videoUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (40 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        root.addView(TextView(this).apply { text = "Analizza un video"; textSize = 22f })
        root.addView(Button(this).apply { text = "Scegli il video"; setOnClickListener { pickVideo() } })
        root.addView(TextView(this).apply { text = "Velocità"; setPadding(0, (16 * dp).toInt(), 0, 0) })
        modeGroup = RadioGroup(this).apply {
            addView(RadioButton(context).apply { text = "Veloce (consigliata)"; id = 1; isChecked = true })
            addView(RadioButton(context).apply { text = "Accurata (più lenta, cerca il pattinatore a ogni fotogramma)"; id = 2 })
        }
        root.addView(modeGroup)
        startBtn = Button(this).apply { text = "Avvia l'analisi"; isEnabled = false; setOnClickListener { start() } }
        cancelBtn = Button(this).apply { text = "Annulla"; isEnabled = false; setOnClickListener { cancel = true } }
        root.addView(startBtn)
        root.addView(cancelBtn)
        status = TextView(this).apply {
            textSize = 14f; typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, (16 * dp).toInt(), 0, 0); setTextColor(Color.DKGRAY)
            text = "Scegli un video da analizzare. Tieni lo schermo acceso durante l'analisi."
        }
        root.addView(status)
        setContentView(android.widget.ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addView(root)
        })
        pickVideo()
    }

    private fun pickVideo() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "video/*"
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, reqVideo)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != reqVideo || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
        videoUri = uri
        startBtn.isEnabled = !running
        status.text = "Video scelto: ${displayName(uri)}\nPremi Avvia l'analisi."
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) return c.getString(i)
        }
        return uri.lastPathSegment ?: "video"
    }

    private fun say(s: String) = runOnUiThread { status.text = s }

    private fun start() {
        val video = videoUri ?: return
        if (running) return
        val every = if (modeGroup.checkedRadioButtonId == 2) 1 else 10
        val name = displayName(video)
        cancel = false; running = true
        startBtn.isEnabled = false; cancelBtn.isEnabled = true
        io.execute {
            try {
                say("Preparo i modelli (solo la prima volta)…")
                val models = ModelStore.ensure(this)
                say("Carico i modelli…")
                OrtBackend(models.detector, models.pose).use { backend ->
                    VideoFrames(this, video).use { vf ->
                        val first = vf.frame(0) ?: throw IllegalStateException("non riesco a leggere il primo fotogramma del video")
                        val analyzer = Analyzer(backend, first.width, first.height, vf.fps, detectorEvery = every)
                        val t0 = System.nanoTime()
                        for (i in 0 until vf.frameCount) {
                            if (cancel) { say("Analisi annullata."); return@execute }
                            val img = if (i == 0) first else vf.frame(i) ?: throw IllegalStateException("fotogramma $i non leggibile")
                            analyzer.process(i, img)
                            if (i % 3 == 0 || i == vf.frameCount - 1) {
                                val el = (System.nanoTime() - t0) / 1e9
                                val per = el / (i + 1)
                                say(String.format(Locale.ROOT, "Fotogramma %d / %d\n%.0f ms a fotogramma\nrestano circa %.0f s",
                                    i + 1, vf.frameCount, per * 1000, per * (vf.frameCount - i - 1)))
                            }
                        }
                        val records = analyzer.finish()
                        val bytes = Analyzer.buildSkproj(records, name, first.width, first.height, vf.fps,
                            if (every == 1) "android-accurata" else "android-veloce")
                        val out = File(filesDir, "ultima_analisi.skproj")
                        out.writeBytes(bytes)
                        val total = (System.nanoTime() - t0) / 1e9
                        val tracked = records.count { it.trackingState == "tracked" }
                        say(String.format(Locale.ROOT, "Fatto in %.0f s: %d fotogrammi, %d con pattinatore agganciato.", total, records.size, tracked))
                        runOnUiThread {
                            setResult(RESULT_OK, Intent().putExtra("skproj_path", out.absolutePath).putExtra("video_uri", video.toString()))
                            finish()
                        }
                    }
                }
            } catch (t: Throwable) {
                say("Errore: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                running = false
                runOnUiThread { startBtn.isEnabled = videoUri != null; cancelBtn.isEnabled = false }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cancel = true
        io.shutdown()
    }
}
