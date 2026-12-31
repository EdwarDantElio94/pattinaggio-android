package it.pattinaggio.android

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.FrameLayout
import android.widget.TextView
import it.pattinaggio.core.Angles
import it.pattinaggio.core.JumpStats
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
    private val reqAnalysis = 2004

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
    private lateinit var chart: AngleChartView
    private lateinit var infoScroll: ScrollView
    private lateinit var chartPanel: LinearLayout
    private lateinit var jumpsScroll: ScrollView
    private lateinit var jumpsText: TextView
    private var series: Map<String, DoubleArray> = emptyMap()
    private var chartAngle = Angles.ALL_NAMES.first()
    private val angleButtons = HashMap<String, Button>()

    // riproduzione
    private val handler = Handler(Looper.getMainLooper())
    private var playing = false
    private var playStartNs = 0L
    private var playStartIndex = 0
    private var speed = 1.0
    private var fetchBusy = false
    private lateinit var playButton: Button
    private lateinit var speedButton: Button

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
            text = "Analizza un video"
            setOnClickListener { startActivityForResult(Intent(context, AnalysisActivity::class.java), reqAnalysis) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
        buttons.addView(Button(this).apply {
            text = "Apri progetto"
            setOnClickListener { pick(reqProject) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        videoButton = Button(this).apply {
            text = "Collega video"
            isEnabled = false
            setOnClickListener { pick(reqVideo) }
        }
        buttons.addView(videoButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons)

        status = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 13f; text = "Versione ${Updater.installedBuild(this@ViewerActivity)}. Premi Analizza un video, oppure apri un progetto già analizzato." }
        root.addView(status)

        frameView = FrameView(this)
        root.addView(frameView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.42).toInt()))

        bar = MarkersBar(this).apply { onSeek = { stopPlay(); goTo(it) } }
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun navBtn(label: String, w: Float, f: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; textSize = 13f; setOnClickListener { f() }
        }.also { nav.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w)) }
        navBtn("−10", 1f) { stopPlay(); goTo(index - 10) }
        navBtn("◀ 1", 1f) { stopPlay(); goTo(index - 1) }
        playButton = navBtn("▶ Play", 1.5f) { togglePlay() }
        navBtn("1 ▶", 1f) { stopPlay(); goTo(index + 1) }
        navBtn("+10", 1f) { stopPlay(); goTo(index + 10) }
        speedButton = navBtn("1x", 1f) { cycleSpeed() }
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
        infoScroll = ScrollView(this).apply { addView(info) }

        chart = AngleChartView(this).apply { onSeek = { stopPlay(); goTo(it) } }
        chartPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sel = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (n in Angles.ALL_NAMES) {
            val bt = Button(this).apply {
                text = Angles.LABELS[n] ?: n; textSize = 11f; isAllCaps = false
                setOnClickListener { chartAngle = n; refreshChart() }
            }
            angleButtons[n] = bt
            sel.addView(bt)
        }
        chartPanel.addView(HorizontalScrollView(this).apply { addView(sel) })
        chartPanel.addView(chart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (170 * dp).toInt()))

        jumpsText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE
        }
        jumpsScroll = ScrollView(this).apply { addView(jumpsText) }

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tab(label: String, which: Int) = tabs.addView(Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { showTab(which) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tab("Fotogramma", 0); tab("Grafico angoli", 1); tab("Salti", 2)
        root.addView(tabs)

        val panelBox = FrameLayout(this)
        panelBox.addView(infoScroll); panelBox.addView(chartPanel); panelBox.addView(jumpsScroll)
        root.addView(panelBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (230 * dp).toInt()))
        showTab(0)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(24, 24, 24))
            addView(root)
        })

        checkForUpdate()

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
        if (requestCode == reqAnalysis) {
            data?.getStringExtra("skproj_path")?.let { path ->
                loadProjectFile(java.io.File(path))
                data.getStringExtra("video_uri")?.let { loadVideo(Uri.parse(it)) }
            }
            return
        }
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
                    series = Angles.series(p.frames)
                    bar.jumps = jumps
                    bar.frameCount = p.frames.size
                    bar.current = 0
                    videoButton.isEnabled = true
                    val warn = if (result.warnings.isEmpty()) "" else "\n" + result.warnings.joinToString("\n")
                    status.text = "${p.info.videoName ?: "progetto"}: ${p.frames.size} fotogrammi, ${p.jumps.size} salti. " +
                        "Segna i salti con Stacco qui / Atterraggio qui per vedere tempo di volo e altezza.$warn"
                    refreshChart()
                    refreshJumps()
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
                refreshChart(); refreshJumps()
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

    // ---------- aggiornamento automatico ----------

    private fun checkForUpdate() {
        io.execute {
            val r = Updater.latest() ?: return@execute
            if (r.build <= Updater.installedBuild(this)) return@execute
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("C'è una versione nuova")
                    .setMessage("Disponibile la versione ${r.build} (hai la ${Updater.installedBuild(this)}). Vuoi scaricarla e installarla ora? Il download è di circa ${r.size / 1_000_000} MB.")
                    .setPositiveButton("Aggiorna") { _, _ -> startUpdate(r) }
                    .setNegativeButton("Più tardi", null)
                    .show()
            }
        }
    }

    private fun startUpdate(r: Updater.Release) {
        if (!Updater.canInstall(this)) {
            AlertDialog.Builder(this)
                .setTitle("Serve un permesso")
                .setMessage("Per installare gli aggiornamenti Android chiede di consentirlo a questa app (una volta sola). Si apre la pagina giusta: attiva l'interruttore, torna indietro e riapri l'app.")
                .setPositiveButton("Apri") { _, _ ->
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Annulla", null).show()
            return
        }
        io.execute {
            try {
                val f = Updater.download(this, r) { pct -> setStatus("Scarico l'aggiornamento… $pct%") }
                setStatus("Installo l'aggiornamento: conferma quando Android lo chiede.")
                Updater.install(this, f)
            } catch (t: Throwable) {
                setStatus("Aggiornamento non riuscito: ${t.message}")
            }
        }
    }

    private fun showTab(which: Int) {
        infoScroll.visibility = if (which == 0) android.view.View.VISIBLE else android.view.View.GONE
        chartPanel.visibility = if (which == 1) android.view.View.VISIBLE else android.view.View.GONE
        jumpsScroll.visibility = if (which == 2) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun refreshChart() {
        chart.values = series[chartAngle] ?: DoubleArray(0)
        chart.jumps = jumps
        chart.label = Angles.LABELS[chartAngle] ?: chartAngle
        for ((n, b) in angleButtons) b.alpha = if (n == chartAngle) 1f else 0.6f
    }

    private fun refreshJumps() {
        val p = project ?: return
        if (jumps.isEmpty()) {
            jumpsText.text = "Nessun salto segnato.\nVai al fotogramma dello stacco e premi Stacco qui, poi all'atterraggio e premi Atterraggio qui."
            return
        }
        fun f(v: Double?) = if (v == null) "  -" else String.format(Locale.ROOT, "%3.0f", v)
        val sb = StringBuilder()
        for ((i, j) in jumps.withIndex()) {
            val t = Jumps.flightTimeS(j, p.fps)
            val h = Jumps.estimateHeight(t, p.fps)
            sb.append(String.format(Locale.ROOT, "%s (fotogrammi %d-%d)\n", j.displayName(i + 1), j.takeoffFrame, j.landingFrame))
            sb.append(String.format(Locale.ROOT, "Tempo di volo %.3f s", t))
            Jumps.heightText(h)?.let { sb.append("  ·  altezza ").append(it) }
            sb.append("\n")
            sb.append("Angolo (gradi)        stacco  min  max  atterr.\n")
            for (s in JumpStats.compute(series, p.frames, j)) {
                val label = (Angles.LABELS[s.name] ?: s.name).take(20)
                sb.append(String.format(Locale.ROOT, "%-20s  %5s %4s %4s  %5s\n", label, f(s.atTakeoff), f(s.min), f(s.max), f(s.atLanding)))
            }
            sb.append("\n")
        }
        sb.append("Min e max sono presi durante il volo. Gli angoli sono proiettati sull'immagine (2D). '-' = non calcolabile.")
        jumpsText.text = sb.toString()
    }

    private fun goTo(i: Int) {
        val p = project ?: return
        index = i.coerceIn(0, p.frames.size - 1)
        showFrame()
    }

    private fun applyRecord() {
        val p = project ?: return
        if (p.frames.isEmpty()) return
        val rec = p.frames[index]
        bar.current = index
        chart.current = index
        frameView.record = rec
        frameView.frameNumber = rec.frameNumber
        val jump = Trajectory.activeJump(jumps, rec.frameNumber)
        frameView.flight = jump?.let { j ->
            flights.getOrPut(j.takeoffFrame to j.landingFrame) { Trajectory.build(p.byFrame, j.takeoffFrame, j.landingFrame) }
        }
        frameView.invalidate()
        info.text = infoText(p, index)
    }

    /** Fotogramma del video (ridotto se il video è grande: più veloce, lo scheletro è in coordinate del progetto). */
    private fun grabFrame(r: MediaMetadataRetriever, p: Project, frameNo: Int): Bitmap? {
        val us = ((frameNo + 0.5) / p.fps * 1_000_000).toLong()
        return try {
            val maxSide = 960
            val w = p.manifest.width
            val h = p.manifest.height
            if (Build.VERSION.SDK_INT >= 27 && w > 0 && h > 0 && maxOf(w, h) > maxSide) {
                val k = maxSide.toDouble() / maxOf(w, h)
                r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, (w * k).toInt(), (h * k).toInt())
            } else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (t: Throwable) { null }
    }

    private fun showFrame() {
        val p = project ?: return
        if (p.frames.isEmpty()) return
        applyRecord()
        val r = retriever ?: return
        val req = frameRequest.incrementAndGet()
        val frameNo = p.frames[index].frameNumber
        io.execute {
            if (req != frameRequest.get()) return@execute  // nel frattempo l'utente è andato altrove
            val bmp = grabFrame(r, p, frameNo)
            runOnUiThread {
                if (req == frameRequest.get()) {
                    frameView.bitmap = bmp
                    frameView.invalidate()
                }
            }
        }
    }

    // ---------- riproduzione ----------

    private fun togglePlay() { if (playing) stopPlay() else startPlay() }

    private fun startPlay() {
        val p = project ?: return
        if (p.frames.size < 2) return
        if (index >= p.frames.size - 1) { index = 0; applyRecord() }
        frameRequest.incrementAndGet()   // annulla eventuali richieste di fotogramma in corso
        playing = true
        fetchBusy = false
        playStartNs = System.nanoTime()
        playStartIndex = index
        playButton.text = "⏸ Pausa"
        handler.post(tick)
    }

    private fun stopPlay() {
        if (!playing) return
        playing = false
        handler.removeCallbacks(tick)
        playButton.text = "▶ Play"
        showFrame()   // allinea l'immagine al fotogramma in cui ci si è fermati
    }

    private fun cycleSpeed() {
        val speeds = doubleArrayOf(0.25, 0.5, 1.0, 2.0)
        speed = speeds[(speeds.indexOfFirst { it == speed } + 1) % speeds.size]
        speedButton.text = if (speed == 1.0) "1x" else if (speed < 1) "${speed}x" else "2x"
        if (playing) { playStartNs = System.nanoTime(); playStartIndex = index }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            val p = project ?: return
            val r = retriever
            val last = p.frames.size - 1
            val elapsed = (System.nanoTime() - playStartNs) / 1e9
            val target = (playStartIndex + elapsed * p.fps * speed).toInt().coerceAtMost(last)
            if (target != index && !fetchBusy) {
                if (r == null) {            // senza video: solo scheletro, nessun ritardo
                    index = target; applyRecord()
                } else {
                    // si mostra un fotogramma solo quando la sua immagine è pronta: scheletro e video restano insieme
                    fetchBusy = true
                    val frameNo = p.frames[target].frameNumber
                    io.execute {
                        val bmp = grabFrame(r, p, frameNo)
                        runOnUiThread {
                            fetchBusy = false
                            if (playing) {
                                index = target
                                applyRecord()
                                frameView.bitmap = bmp
                                frameView.invalidate()
                            }
                        }
                    }
                }
            }
            if (target >= last && !fetchBusy && index >= last) { stopPlay(); return }
            handler.postDelayed(this, 10)
        }
    }

    override fun onPause() {
        super.onPause()
        stopPlay()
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
