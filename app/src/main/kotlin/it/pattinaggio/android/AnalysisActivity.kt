package it.pattinaggio.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import it.pattinaggio.core.Analyzer
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Passo 4 della Fase 8: analizza un video direttamente sul telefono.
 * Si scelgono (una volta sola, restano memorizzati) il modello del rilevatore
 * e quello della posa, poi il video. Alla fine l'analisi si apre nel visore.
 */
class AnalysisActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var cancel = false
    @Volatile private var running = false

    private val reqDet = 3001
    private val reqPose = 3002
    private val reqVideo = 3003

    private lateinit var status: TextView
    private lateinit var modelsInfo: TextView
    private lateinit var startBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var modeGroup: RadioGroup
    private var videoUri: Uri? = null

    private val detFile get() = File(filesDir, "modelli/rilevatore.onnx")
    private val poseFile get() = File(filesDir, "modelli/posa.onnx")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (32 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        root.addView(TextView(this).apply { text = "Analizza un video"; textSize = 22f })
        modelsInfo = TextView(this).apply { textSize = 13f; setPadding(0, 8, 0, 8) }
        root.addView(modelsInfo)

        fun btn(label: String, f: () -> Unit) = Button(this).apply { text = label; setOnClickListener { f() } }
        root.addView(btn("1. Scegli il modello del rilevatore (yolox)") { pick(reqDet) })
        root.addView(btn("2. Scegli il modello della posa (rtmpose)") { pick(reqPose) })
        root.addView(btn("3. Scegli il video") { pick(reqVideo) })

        root.addView(TextView(this).apply { text = "Rilevatore di persone"; setPadding(0, 16, 0, 0) })
        modeGroup = RadioGroup(this).apply {
            addView(RadioButton(context).apply { text = "A ogni fotogramma (come su Windows, più lento)"; id = 1; isChecked = true })
            addView(RadioButton(context).apply { text = "Ogni 10 fotogrammi (veloce, da confrontare con Windows)"; id = 2 })
        }
        root.addView(modeGroup)

        startBtn = btn("Avvia l'analisi") { start() }
        cancelBtn = btn("Annulla") { cancel = true }.apply { isEnabled = false }
        root.addView(startBtn)
        root.addView(cancelBtn)
        status = TextView(this).apply {
            textSize = 13f; typeface = android.graphics.Typeface.MONOSPACE; setPadding(0, 16, 0, 0); setTextColor(Color.DKGRAY)
        }
        root.addView(status)
        setContentView(ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addView(root)
        })
        refreshModels()
    }

    private fun refreshModels() {
        fun s(f: File) = if (f.exists()) "pronto (${f.length() / 1024} KB)" else "non scelto"
        modelsInfo.text = "Rilevatore: ${s(detFile)}\nPosa: ${s(poseFile)}\nVideo: ${videoUri?.lastPathSegment ?: "non scelto"}"
    }

    private fun pick(code: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            if (code == reqVideo) addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            reqVideo -> {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
                videoUri = uri; refreshModels()
            }
            reqDet, reqPose -> {
                val dest = if (requestCode == reqDet) detFile else poseFile
                status.text = "Copio il modello…"
                io.execute {
                    try {
                        dest.parentFile!!.mkdirs()
                        contentResolver.openInputStream(uri)!!.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
                        runOnUiThread { status.text = "Modello copiato."; refreshModels() }
                    } catch (t: Throwable) {
                        runOnUiThread { status.text = "Non riesco a copiare il modello: ${t.message}" }
                    }
                }
            }
        }
    }

    private fun say(s: String) = runOnUiThread { status.text = s }

    private fun start() {
        val video = videoUri
        if (running) return
        if (video == null || !detFile.exists() || !poseFile.exists()) { status.text = "Servono i due modelli e il video."; return }
        val every = if (modeGroup.checkedRadioButtonId == 2) 10 else 1
        val name = (video.lastPathSegment ?: "video.mp4").substringAfterLast('/')
        cancel = false; running = true
        startBtn.isEnabled = false; cancelBtn.isEnabled = true
        io.execute {
            try {
                say("Carico i modelli…")
                OrtBackend(detFile, poseFile).use { backend ->
                    VideoFrames(this, video).use { vf ->
                        val first = vf.frame(0) ?: throw IllegalStateException("non riesco a leggere il primo fotogramma")
                        val analyzer = Analyzer(backend, first.width, first.height, vf.fps, detectorEvery = every)
                        val t0 = System.nanoTime()
                        for (i in 0 until vf.frameCount) {
                            if (cancel) { say("Analisi annullata."); return@execute }
                            val img = if (i == 0) first else vf.frame(i) ?: throw IllegalStateException("fotogramma $i non leggibile")
                            analyzer.process(i, img)
                            if (i % 3 == 0 || i == vf.frameCount - 1) {
                                val el = (System.nanoTime() - t0) / 1e9
                                val perFrame = el / (i + 1)
                                say(String.format(Locale.ROOT, "Fotogramma %d / %d\n%.0f ms a fotogramma · restano circa %.0f s\nrilevatore usato %d volte",
                                    i + 1, vf.frameCount, perFrame * 1000, perFrame * (vf.frameCount - i - 1), analyzer.detectorCalls))
                            }
                        }
                        val total = (System.nanoTime() - t0) / 1e9
                        val records = analyzer.finish()
                        val bytes = Analyzer.buildSkproj(records, name, first.width, first.height, vf.fps,
                            if (every == 1) "android-rilevatore-ogni-fotogramma" else "android-rilevatore-ogni-$every")
                        val out = File(filesDir, "ultima_analisi.skproj")
                        out.writeBytes(bytes)
                        val tracked = records.count { it.trackingState == "tracked" }
                        say(String.format(Locale.ROOT, "Fatto in %.1f s (%.0f ms a fotogramma).\n%d fotogrammi, %d agganciati, %d corretti.\nApro il visore…",
                            total, total * 1000 / records.size, records.size, tracked, records.count { it.interpolated }))
                        runOnUiThread {
                            startActivity(Intent(this, ViewerActivity::class.java)
                                .putExtra("skproj_path", out.absolutePath)
                                .putExtra("video_uri", video.toString()))
                        }
                    }
                }
            } catch (t: Throwable) {
                say("Errore: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                running = false
                runOnUiThread { startBtn.isEnabled = true; cancelBtn.isEnabled = false }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cancel = true
        io.shutdown()
    }
}
