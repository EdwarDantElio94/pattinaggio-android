package it.pattinaggio.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.min

/** Scheletro e tempi sopra l'anteprima della fotocamera (anteprima in FIT_CENTER). */
class LiveOverlay(context: Context) : View(context) {
    @Volatile var result: LiveEngine.Result? = null
    var info: String = ""

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 6f }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f * resources.displayMetrics.scaledDensity }
    private val bg = Paint().apply { color = Color.argb(150, 0, 0, 0) }

    override fun onDraw(c: Canvas) {
        val r = result
        if (r != null && r.frameW > 0 && r.keypointsOk()) {
            val s = min(width.toFloat() / r.frameW, height.toFloat() / r.frameH)
            val tx = (width - r.frameW * s) / 2f
            val ty = (height - r.frameH * s) / 2f
            val by = r.keypoints.associateBy { it.name }
            for ((a, b) in Skeleton.EDGES) {
                val pa = by[a] ?: continue; val pb = by[b] ?: continue
                if (pa.confidence < Skeleton.DRAW_CONFIDENCE || pb.confidence < Skeleton.DRAW_CONFIDENCE) continue
                line.color = Skeleton.colorOf(a)
                c.drawLine(tx + pa.x.toFloat() * s, ty + pa.y.toFloat() * s, tx + pb.x.toFloat() * s, ty + pb.y.toFloat() * s, line)
            }
            for (k in r.keypoints) {
                if (k.confidence < Skeleton.DRAW_CONFIDENCE) continue
                dot.color = Skeleton.colorOf(k.name)
                c.drawCircle(tx + k.x.toFloat() * s, ty + k.y.toFloat() * s, 8f, dot)
            }
        }
        val lines = info.split('\n')
        val h = (lines.size * text.textSize * 1.25f) + 16f
        c.drawRect(0f, 0f, width.toFloat(), h, bg)
        lines.forEachIndexed { i, l -> c.drawText(l, 12f, 12f + (i + 1) * text.textSize * 1.2f, text) }
    }

    private fun LiveEngine.Result.keypointsOk() = keypoints.isNotEmpty()
}
