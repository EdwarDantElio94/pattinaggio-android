package it.pattinaggio.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.util.Size
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import it.pattinaggio.core.FrameImage
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Passo 5 della Fase 8: modalità Live. Fotocamera posteriore, scheletro
 * aggiornato di continuo, tempi per fotogramma. Nessuna analisi né
 * salvataggio. Usa il modello di posa "Live" (consigliato rtmpose-s) se è
 * stato scelto, altrimenti quello dell'analisi.
 */
class LiveActivity : ComponentActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private lateinit var preview: PreviewView
    private lateinit var overlay: LiveOverlay
    private lateinit var message: TextView
    private var engine: LiveEngine? = null
    private var backend: OrtBackend? = null
    private val reqLiveModel = 4001
    private val reqLiveDetector = 4003
    private val reqPermission = 4002
    private var poseName = ""

    private val detFile get() = File(filesDir, "modelli/rilevatore.onnx")
    private val liveFile get() = File(filesDir, "modelli/posa_live.onnx")
    private val poseFile get() = File(filesDir, "modelli/posa.onnx")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        overlay = LiveOverlay(this)
        root.addView(preview, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        message = TextView(this).apply { setTextColor(Color.WHITE); setBackgroundColor(Color.argb(150, 0, 0, 0)); setPadding(16, 8, 16, 8) }
        bottom.addView(message)
        bottom.addView(Button(this).apply {
            text = "Scegli il rilevatore (yolox_tiny o yolox_m)"
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, reqLiveDetector)
            }
        })
        bottom.addView(Button(this).apply {
            text = "Scegli il modello di posa per il Live (consigliato rtmpose-s)"
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, reqLiveModel)
            }
        })
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM))
        setContentView(root)

        if (!detFile.exists() || !(liveFile.exists() || poseFile.exists())) {
            message.text = "Servono due modelli: il rilevatore (yolox) e la posa (rtmpose). " +
                "Scegli quello che manca con i pulsanti qui sotto: " +
                (if (!detFile.exists()) "manca il rilevatore. " else "") +
                (if (!(liveFile.exists() || poseFile.exists())) "Manca la posa." else "")
            return
        }
        ensureCameraThenStart()
    }

    private fun ensureCameraThenStart() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startLive()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), reqPermission)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqPermission) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startLive()
            else message.text = "Senza il permesso della fotocamera il Live non può partire."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if ((requestCode != reqLiveModel && requestCode != reqLiveDetector) || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val dest = if (requestCode == reqLiveModel) liveFile else detFile
        message.text = "Copio il modello…"
        io.execute {
            try {
                dest.parentFile!!.mkdirs()
                contentResolver.openInputStream(uri)!!.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
                runOnUiThread { stopLive(); ensureCameraThenStart() }
            } catch (t: Throwable) {
                runOnUiThread { message.text = "Non riesco a copiare il modello: ${t.message}" }
            }
        }
    }

    private fun startLive() {
        val pose = if (liveFile.exists()) liveFile else poseFile
        poseName = if (liveFile.exists()) "modello Live" else "modello dell'analisi"
        if (!detFile.exists() || !pose.exists()) {
            message.text = "Manca " + (if (!detFile.exists()) "il rilevatore (yolox): scegli il file con il pulsante qui sotto." else "il modello di posa.")
            return
        }
        message.text = "Carico i modelli…"
        io.execute {
            try {
                val be = OrtBackend(detFile, pose, threads = 4, detectorThreads = 2)
                val en = LiveEngine(be)
                runOnUiThread {
                    backend = be; engine = en; en.start()
                    bindCamera(en)
                    message.text = "Live: $poseName (${be.poseW}x${be.poseH})"
                }
            } catch (t: Throwable) {
                runOnUiThread { message.text = "Errore nei modelli: ${t.javaClass.simpleName}: ${t.message}" }
            }
        }
    }

    private fun bindCamera(en: LiveEngine) {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val prev = Preview.Builder().setTargetResolution(Size(480, 640)).build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(480, 640))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy -> analyze(en, proxy) }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, prev, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(en: LiveEngine, proxy: ImageProxy) {
        try {
            val img = toUpright(proxy)
            val r = en.onFrame(img)
            overlay.result = r
            overlay.info = String.format(
                Locale.ROOT, "%s · %d x %d\nPosa+tracker %.0f ms · %.1f fps\nRilevatore %.0f ms · stato: %s",
                poseName, r.frameW, r.frameH, r.poseMs, r.fps, r.detectorMs, r.state
            )
            overlay.postInvalidate()
        } catch (t: Throwable) {
            overlay.info = "Errore: ${t.javaClass.simpleName}: ${t.message}"
            overlay.postInvalidate()
        } finally {
            proxy.close()
        }
    }

    /** RGBA della fotocamera -> ARGB dritto (ruotato come l'anteprima). */
    private fun toUpright(proxy: ImageProxy): FrameImage {
        val plane = proxy.planes[0]
        val buf = plane.buffer
        val w = proxy.width
        val h = proxy.height
        val rs = plane.rowStride
        val ps = plane.pixelStride
        val rot = proxy.imageInfo.rotationDegrees
        val ow = if (rot == 90 || rot == 270) h else w
        val oh = if (rot == 90 || rot == 270) w else h
        val out = IntArray(ow * oh)
        val bytes = ByteArray(buf.remaining()); buf.get(bytes)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val o = y * rs + x * ps
                val argb = (0xFF shl 24) or ((bytes[o].toInt() and 0xFF) shl 16) or ((bytes[o + 1].toInt() and 0xFF) shl 8) or (bytes[o + 2].toInt() and 0xFF)
                val (nx, ny) = when (rot) {
                    90 -> (h - 1 - y) to x
                    180 -> (w - 1 - x) to (h - 1 - y)
                    270 -> y to (w - 1 - x)
                    else -> x to y
                }
                out[ny * ow + nx] = argb
            }
        }
        return FrameImage(out, ow, oh)
    }

    private fun stopLive() {
        try { ProcessCameraProvider.getInstance(this).get().unbindAll() } catch (_: Throwable) {}
        engine?.stop(); engine = null
        backend?.close(); backend = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLive()
        io.shutdown(); analysisExecutor.shutdown()
    }
}
