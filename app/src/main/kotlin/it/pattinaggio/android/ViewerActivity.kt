package it.pattinaggio.android

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import it.pattinaggio.core.Angles
import it.pattinaggio.core.EditResult
import it.pattinaggio.core.JumpEditor
import it.pattinaggio.core.JumpMarker
import it.pattinaggio.core.Jumps
import it.pattinaggio.core.SkprojWriter
import it.pattinaggio.core.Project
import it.pattinaggio.core.SkprojReader
import it.pattinaggio.core.Trajectory
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Passo 3 della Fase 8: apre un progetto .skproj e il suo video e mostra
 * l'analisi (scheletro, traiettoria e parabola dei pattini, salti con
 * tempo di volo e altezza, angoli). I calcoli sono quelli del modulo core.
 */
class ViewerActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    private val frameRequest = AtomicInteger()

    private val reqProject = 2001
    private val reqVideo = 2002
    private val reqSave = 2003

    private var project: Project? = null
    private var retriever: MediaMetadataRetriever? = null
    private var index = 0
    private var jumps: List<JumpMarker> = emptyList()
    private var pendingTakeoff: Int? = null
    private var dirty = false
    private val flights = HashMap<Pair<Int, Int>, Trajectory.Flight>()

    private lateinit var status: TextView
    private lateinit var frameView: FrameView
    private lateinit var bar: MarkersBar
    private lateinit var info: TextView
    private lateinit var videoButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(24, 24, 24))
            setPadding((12 * dp).toInt(), (32 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
        }

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "Apri progetto"
            setOnClickListener { pick(reqProject) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        videoButton = Button(this).apply {
            text = "Scegli video"
            isEnabled = false
            setOnClickListener { pick(reqVideo) }
        }
        buttons.addView(videoButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons)
        val buttons2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons2.addView(Button(this).apply {
            text = "Analizza video"
            setOnClickListener { startActivity(Intent(context, AnalysisActivity::class.java)) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons2.addView(Button(this).apply {
            text = "Live"
            setOnClickListener { startActivity(Intent(context, LiveActivity::class.java)) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons2.addView(Button(this).apply {
            text = "Misura modelli"
            setOnClickListener { startActivity(Intent(context, MainActivity::class.java)) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons2)

        status = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 13f; text = "Apri un progetto .skproj." }
        root.addView(status)

        frameView = FrameView(this)
        root.addView(frameView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        bar = MarkersBar(this).apply { onSeek = { goTo(it) } }
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        for ((label, step) in listOf("−10" to -10, "◀" to -1, "▶" to 1, "+10" to 10)) {
            nav.addView(Button(this).apply {
                text = label
                setOnClickListener { goTo(index + step) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(nav)

        val edit = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun eb(label: String, f: () -> Unit) = edit.addView(Button(this).apply {
            text = label; textSize = 11f; setOnClickListener { f() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        eb("Stacco qui") { markTakeoff() }
        eb("Atterraggio qui") { markLanding() }
        eb("Nome") { renameJump() }
        eb("Elimina") { deleteJump() }
        eb("Salva copia") { saveCopy() }
        root.addView(edit)

        val checks = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun check(label: String, on: Boolean, f: (Boolean) -> Unit) = CheckBox(this).apply {
            text = label; isChecked = on; setTextColor(Color.WHITE); textSize = 12f
            setOnCheckedChangeListener { _, v -> f(v); frameView.invalidate() }
        }
        checks.addView(check("Scheletro", true) { frameView.showSkeleton = it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        checks.addView(check("Parabola", true) { frameView.showTrajectory = it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        checks.addView(check("Sfondo nero", false) { frameView.blackBackground = it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(checks)

        info = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE
        }
        root.addView(ScrollView(this).apply { addView(info) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (150 * dp).toInt()))

        setContentView(root)

        intent.getStringExtra("skproj_path")?.let { path ->
            loadProjectFile(java.io.File(path))
            intent.getStringExtra("video_uri")?.let { loadVideo(Uri.parse(it)) }
        }
    }

    private fun pick(code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(i, code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            reqProject -> loadProject(uri)
            reqVideo -> loadVideo(uri)
            reqSave -> writeCopy(uri)
        }
    }

    private fun setStatus(s: String) = runOnUiThread { status.text = s }

    private fun loadProject(uri: Uri) = loadProjectFrom { contentResolver.openInputStream(uri)!! }

    private fun loadProjectFile(f: java.io.File) = loadProjectFrom { f.inputStream() }

    private fun loadProjectFrom(open: () -> java.io.InputStream) {
        setStatus("Leggo il progetto…")
        io.execute {
            try {
                val result = open().use { SkprojReader.read(it) }
                val p = result.project
                runOnUiThread {
                    project = p
                    flights.clear()
                    index = 0
                    frameView.projectWidth = p.manifest.width
                    frameView.projectHeight = p.manifest.height
                    frameView.bitmap = null
                    jumps = p.jumps
                    pendingTakeoff = null
                    dirty = false
                    bar.jumps = jumps
                    bar.frameCount = p.frames.size
                    bar.current = 0
                    videoButton.isEnabled = true
                    val warn = if (result.warnings.isEmpty()) "" else "\n" + result.warnings.joinToString("\n")
                    status.text = "${p.info.videoName ?: "progetto"}: ${p.frames.size} fotogrammi, ${p.jumps.size} salti. " +
                        "Ora scegli il video (oppure guarda subito lo scheletro).$warn"
                    showFrame()
                }
            } catch (t: Throwable) {
                setStatus("Non riesco a leggere il progetto: ${t.message}")
            }
        }
    }

    private fun loadVideo(uri: Uri) {
        val p = project ?: return
        setStatus("Apro il video…")
        io.execute {
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(this, uri)
                var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                val mismatch = w > 0 && h > 0 && p.manifest.width > 0 &&
                    Math.abs(w.toDouble() / h - p.manifest.width.toDouble() / p.manifest.height) > 0.01
                runOnUiThread {
                    retriever?.release()
                    retriever = r
                    status.text = if (mismatch)
                        "Attenzione: il video (${w}x$h) non ha le proporzioni del progetto (${p.manifest.width}x${p.manifest.height}): forse è un altro video."
                    else "Video caricato."
                    showFrame()
                }
            } catch (t: Throwable) {
                setStatus("Non riesco ad aprire il video: ${t.message}")
            }
        }
    }

    private fun applyEdit(r: EditResult, ok: String) {
        when (r) {
            is EditResult.Ok -> {
                jumps = r.jumps; dirty = true; bar.jumps = jumps
                status.text = "$ok (modifiche non ancora salvate: usa Salva copia)"
                showFrame()
            }
            is EditResult.Rejected -> status.text = "Non fatto: ${r.reason}"
        }
    }

    private fun curFrame(): Int? = project?.frames?.getOrNull(index)?.frameNumber

    private fun markTakeoff() {
        val f = curFrame() ?: return
        val i = JumpEditor.indexAt(jumps, f)
        if (i >= 0) applyEdit(JumpEditor.moveTakeoff(jumps, i, f), "Stacco spostato al fotogramma $f")
        else { pendingTakeoff = f; status.text = "Stacco segnato al fotogramma $f: vai all'atterraggio e premi Atterraggio qui." }
    }

    private fun markLanding() {
        val f = curFrame() ?: return
        val i = JumpEditor.indexAt(jumps, f)
        val pend = pendingTakeoff
        if (pend != null && i < 0) {
            val r = JumpEditor.add(jumps, pend, f)
            if (r is EditResult.Ok) pendingTakeoff = null
            applyEdit(r, "Salto aggiunto: $pend–$f")
        } else if (i >= 0) {
            applyEdit(JumpEditor.moveLanding(jumps, i, f), "Atterraggio spostato al fotogramma $f")
        } else status.text = "Prima segna lo stacco con Stacco qui."
    }

    private fun renameJump() {
        val f = curFrame() ?: return
        val i = JumpEditor.indexAt(jumps, f)
        if (i < 0) { status.text = "Mettiti dentro un salto (fra stacco e atterraggio) per cambiarne il nome."; return }
        val input = EditText(this).apply { setText(jumps[i].name) }
        AlertDialog.Builder(this).setTitle("Nome del salto").setView(input)
            .setPositiveButton("OK") { _, _ -> applyEdit(JumpEditor.rename(jumps, i, input.text.toString()), "Nome cambiato") }
            .setNegativeButton("Annulla", null).show()
    }

    private fun deleteJump() {
        val f = curFrame() ?: return
        val i = JumpEditor.indexAt(jumps, f)
        if (i < 0) { status.text = "Mettiti dentro un salto per eliminarlo."; return }
        AlertDialog.Builder(this).setTitle("Eliminare il salto?")
            .setPositiveButton("Elimina") { _, _ -> applyEdit(JumpEditor.remove(jumps, i), "Salto eliminato") }
            .setNegativeButton("Annulla", null).show()
    }

    private fun saveCopy() {
        val p = project ?: return
        val base = (p.info.videoName ?: "progetto").substringBeforeLast('.')
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "$base.skproj")
        }, reqSave)
    }

    private fun writeCopy(uri: Uri) {
        val p = project ?: return
        val snapshot = jumps
        io.execute {
            try {
                contentResolver.openOutputStream(uri)!!.use { SkprojWriter.write(p, snapshot, it) }
                runOnUiThread { dirty = false; status.text = "Copia salvata. Si apre anche con l'app Windows." }
            } catch (t: Throwable) {
                setStatus("Non riesco a salvare: ${t.message}")
            }
        }
    }

    private fun goTo(i: Int) {
        val p = project ?: return
        index = i.coerceIn(0, p.frames.size - 1)
        showFrame()
    }

    private fun showFrame() {
        val p = project ?: return
        if (p.frames.isEmpty()) return
        val rec = p.frames[index]
        bar.current = index
        frameView.record = rec
        frameView.frameNumber = rec.frameNumber
        val jump = Trajectory.activeJump(jumps, rec.frameNumber)
        frameView.flight = jump?.let { j ->
            flights.getOrPut(j.takeoffFrame to j.landingFrame) { Trajectory.build(p.byFrame, j.takeoffFrame, j.landingFrame) }
        }
        frameView.invalidate()
        info.text = infoText(p, index)

        val r = retriever
        if (r != null) {
            val req = frameRequest.incrementAndGet()
            val frameNo = rec.frameNumber
            val us = ((frameNo + 0.5) / p.fps * 1_000_000).toLong()
            io.execute {
                if (req != frameRequest.get()) return@execute  // nel frattempo l'utente è andato altrove
                val bmp: Bitmap? = try {
                    r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
                } catch (t: Throwable) { null }
                runOnUiThread {
                    if (req == frameRequest.get()) {
                        frameView.bitmap = bmp
                        frameView.invalidate()
                    }
                }
            }
        }
    }

    private fun infoText(p: Project, i: Int): String {
        val rec = p.frames[i]
        val sb = StringBuilder()
        sb.append(String.format(Locale.ROOT, "Fotogramma %d / %d  ·  %.2f s  ·  %.1f fps\n",
            rec.frameNumber, p.frames.size - 1, rec.frameNumber / p.fps, p.fps))
        val jump = Trajectory.activeJump(jumps, rec.frameNumber)
        if (jump != null) {
            val n = jumps.indexOf(jump) + 1
            val t = Jumps.flightTimeS(jump, p.fps)
            val h = Jumps.estimateHeight(t, p.fps)
            sb.append(String.format(Locale.ROOT, "%s: volo %d–%d, %.3f s", jump.displayName(n), jump.takeoffFrame, jump.landingFrame, t))
            Jumps.heightText(h)?.let { sb.append(" · altezza ").append(it) }
            sb.append('\n')
            val f = flights[jump.takeoffFrame to jump.landingFrame]
            if (f != null) {
                if (f.hasParabola) sb.append(String.format(Locale.ROOT, "Parabola: scarto medio %.1f px (in pixel, non metri)\n", f.rmsPx))
                else sb.append("Parabola non mostrata: ").append(f.fitReason).append('\n')
            }
        } else sb.append("Nessun salto ancora in questo punto.\n")
        val a = Angles.computeAll(rec.effectiveKeypoints)
        sb.append("Angoli (gradi):\n")
        for (name in Angles.ALL_NAMES) {
            val v = a[name]
            sb.append(String.format(Locale.ROOT, " %-20s %s\n", name, if (v == null) "n/d" else String.format(Locale.ROOT, "%.0f", v)))
        }
        if (rec.trackingState != "tracked") sb.append("Stato tracciamento: ").append(rec.trackingState).append('\n')
        return sb.toString()
    }

    override fun onDestroy() {
        super.onDestroy()
        retriever?.release()
        io.shutdown()
    }
}
