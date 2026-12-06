package it.pattinaggio.android

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.util.Random
import java.util.concurrent.Executors

/**
 * Passo 1 della Fase 8: misura quanto ci mette un modello ONNX a girare su
 * questo telefono. Non misura la qualita' dei keypoint, solo il tempo.
 * Si sceglie un file .onnx dal telefono (per esempio una variante di
 * RTMPose Halpe-26 o il rilevatore di persone), un backend di calcolo e il
 * numero di thread; l'app esegue input casuali della forma giusta e mostra
 * i tempi, da copiare e incollare nella chat.
 */
class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var log: TextView
    private lateinit var backendGroup: RadioGroup
    private lateinit var threadsEdit: EditText
    private lateinit var longRun: CheckBox
    private lateinit var pickButton: Button

    private val pickRequest = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        root.addView(TextView(this).apply {
            text = "Misura modelli ONNX"
            textSize = 22f
        })
        root.addView(TextView(this).apply {
            text = deviceInfo()
            textSize = 13f
            setPadding(0, 8, 0, 16)
        })

        root.addView(TextView(this).apply { text = "Backend di calcolo" })
        backendGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            addView(RadioButton(context).apply { text = "CPU (predefinita)"; id = 1; isChecked = true })
            addView(RadioButton(context).apply { text = "CPU con XNNPACK"; id = 2 })
            addView(RadioButton(context).apply { text = "NNAPI (acceleratore del telefono)"; id = 3 })
        }
        root.addView(backendGroup)

        root.addView(TextView(this).apply { text = "Numero di thread" })
        threadsEdit = EditText(this).apply {
            setText(minOf(4, Runtime.getRuntime().availableProcessors()).toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        root.addView(threadsEdit)

        longRun = CheckBox(this).apply { text = "Aggiungi prova lunga di 60 secondi (per vedere se il telefono rallenta)" }
        root.addView(longRun)

        pickButton = Button(this).apply {
            text = "Scegli un modello .onnx e misura"
            setOnClickListener { pickModel() }
        }
        root.addView(pickButton)

        root.addView(Button(this).apply {
            text = "Copia i risultati"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("misure", log.text))
                append("(risultati copiati negli appunti)")
            }
        })

        log = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, 16, 0, 0)
        }
        root.addView(log)

        setContentView(ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(root)
        })
    }

    private fun deviceInfo(): String {
        val soc = if (Build.VERSION.SDK_INT >= 31) " | SoC ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else ""
        return "${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            " | ${Runtime.getRuntime().availableProcessors()} core$soc"
    }

    private fun pickModel() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, pickRequest)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickRequest || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val backend = backendGroup.checkedRadioButtonId
        val threads = threadsEdit.text.toString().toIntOrNull()?.coerceIn(1, 16) ?: 4
        val doLong = longRun.isChecked
        pickButton.isEnabled = false
        executor.execute {
            try {
                benchmark(uri, backend, threads, doLong)
            } catch (t: Throwable) {
                append("ERRORE: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                runOnUiThread { pickButton.isEnabled = true }
            }
        }
    }

    private fun append(line: String) {
        runOnUiThread { log.append(line + "\n") }
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
        }
        return uri.lastPathSegment ?: "modello.onnx"
    }

    private fun benchmark(uri: Uri, backend: Int, threads: Int, doLong: Boolean) {
        val name = displayName(uri)
        val backendName = when (backend) {
            2 -> "XNNPACK"
            3 -> "NNAPI"
            else -> "CPU"
        }
        append("")
        append("== $name | $backendName | $threads thread ==")

        val file = File(cacheDir, "modello_misura.onnx")
        contentResolver.openInputStream(uri)!!.use { input ->
            file.outputStream().use { out -> input.copyTo(out) }
        }
        append("file: ${file.length() / 1024} KB")

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(threads)
        when (backend) {
            2 -> opts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            3 -> opts.addNnapi()
        }

        val t0 = System.nanoTime()
        val session = env.createSession(file.absolutePath, opts)
        val loadMs = (System.nanoTime() - t0) / 1e6
        append("caricamento: %.0f ms".format(loadMs))

        val inputs = HashMap<String, OnnxTensor>()
        val random = Random(1)
        try {
            for ((inputName, nodeInfo) in session.inputInfo) {
                val info = nodeInfo.info as TensorInfo
                val shape = LongArray(info.shape.size) { i -> if (info.shape[i] <= 0) 1L else info.shape[i] }
                val count = shape.fold(1L) { a, b -> a * b }.toInt()
                append("ingresso $inputName: ${shape.joinToString("x")} (${info.type})")
                inputs[inputName] = when (info.type) {
                    OnnxJavaType.FLOAT -> {
                        val arr = FloatArray(count) { random.nextFloat() }
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(arr), shape)
                    }
                    OnnxJavaType.UINT8 -> {
                        val arr = ByteArray(count)
                        random.nextBytes(arr)
                        OnnxTensor.createTensor(env, ByteBuffer.wrap(arr), shape, OnnxJavaType.UINT8)
                    }
                    else -> throw IllegalStateException("tipo di ingresso non gestito: ${info.type}")
                }
            }
            for ((outputName, nodeInfo) in session.outputInfo) {
                val info = nodeInfo.info
                if (info is TensorInfo) append("uscita $outputName: ${info.shape.joinToString("x")}")
            }

            repeat(3) { session.run(inputs).close() }

            val runs = 20
            val times = DoubleArray(runs)
            for (i in 0 until runs) {
                val s = System.nanoTime()
                session.run(inputs).close()
                times[i] = (System.nanoTime() - s) / 1e6
            }
            times.sort()
            val mean = times.average()
            append(
                "%d prove: media %.1f ms | mediana %.1f | p90 %.1f | min %.1f | max %.1f".format(
                    runs, mean, times[runs / 2], times[(runs * 0.9).toInt()], times[0], times[runs - 1]
                )
            )
            append("equivale a circa %.1f inferenze al secondo".format(1000.0 / mean))

            if (doLong) {
                append("prova lunga: 60 secondi, una riga ogni 10 secondi")
                val start = System.nanoTime()
                var windowStart = start
                var windowCount = 0
                var windowSum = 0.0
                while ((System.nanoTime() - start) < 60e9) {
                    val s = System.nanoTime()
                    session.run(inputs).close()
                    val ms = (System.nanoTime() - s) / 1e6
                    windowCount++
                    windowSum += ms
                    if ((System.nanoTime() - windowStart) >= 10e9) {
                        val sec = ((System.nanoTime() - start) / 1e9).toInt()
                        append("  fino a %d s: media %.1f ms su %d inferenze".format(sec, windowSum / windowCount, windowCount))
                        windowStart = System.nanoTime()
                        windowCount = 0
                        windowSum = 0.0
                    }
                }
            }
            append("fatto")
        } finally {
            inputs.values.forEach { it.close() }
            session.close()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }
}
