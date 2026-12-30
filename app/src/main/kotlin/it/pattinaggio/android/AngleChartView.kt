package it.pattinaggio.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import it.pattinaggio.core.JumpMarker

/** Andamento di un angolo lungo il video, con i salti in evidenza. Tocca per andare a quel fotogramma. */
class AngleChartView(context: Context) : View(context) {
    var values: DoubleArray = DoubleArray(0)
        set(v) { field = v; invalidate() }
    var jumps: List<JumpMarker> = emptyList()
        set(v) { field = v; invalidate() }
    var current = 0
        set(v) { field = v; invalidate() }
    var label = ""
        set(v) { field = v; invalidate() }
    var onSeek: (Int) -> Unit = {}

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun left() = 40 * d
    private fun right() = width - 8 * d
    private fun top() = 22 * d
    private fun bottom() = height - 8 * d

    private fun xOf(i: Int): Float =
        if (values.size <= 1) left() else left() + (right() - left()) * i / (values.size - 1)

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.rgb(34, 34, 34))
        p.color = Color.WHITE; p.textSize = 12 * d; p.style = Paint.Style.FILL
        c.drawText(label, 8 * d, 15 * d, p)
        val finite = values.filter { !it.isNaN() }
        if (finite.isEmpty()) { c.drawText("Nessun dato per questo angolo", left(), height / 2f, p); return }
        var lo = Math.floor(finite.min() / 10) * 10
        var hi = Math.ceil(finite.max() / 10) * 10
        if (hi - lo < 20) { lo -= 10; hi += 10 }
        fun yOf(v: Double): Float = (bottom() - (v - lo) / (hi - lo) * (bottom() - top())).toFloat()

        p.strokeWidth = 1f; p.textSize = 10 * d
        for (k in 0..4) {
            val v = lo + (hi - lo) * k / 4
            val y = yOf(v)
            p.color = Color.rgb(70, 70, 70); c.drawLine(left(), y, right(), y, p)
            p.color = Color.LTGRAY; c.drawText(String.format("%.0f", v), 4 * d, y + 4 * d, p)
        }
        for (j in jumps) {
            p.color = Color.argb(70, 255, 255, 255)
            c.drawRect(xOf(j.takeoffFrame.coerceIn(0, values.size - 1)), top(), xOf(j.landingFrame.coerceIn(0, values.size - 1)), bottom(), p)
            p.strokeWidth = 2 * d
            p.color = Color.rgb(0, 200, 0); c.drawLine(xOf(j.takeoffFrame), top(), xOf(j.takeoffFrame), bottom(), p)
            p.color = Color.rgb(230, 0, 0); c.drawLine(xOf(j.landingFrame), top(), xOf(j.landingFrame), bottom(), p)
        }
        // linea: si interrompe dove il dato manca (niente valori inventati)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = Color.rgb(0, 170, 255)
        var path = Path(); var open = false
        for (i in values.indices) {
            if (values[i].isNaN()) { if (open) { c.drawPath(path, p); path = Path(); open = false }; continue }
            if (!open) { path.moveTo(xOf(i), yOf(values[i])); open = true } else path.lineTo(xOf(i), yOf(values[i]))
        }
        if (open) c.drawPath(path, p)
        p.style = Paint.Style.FILL
        p.strokeWidth = 2 * d; p.color = Color.YELLOW
        c.drawLine(xOf(current), top(), xOf(current), bottom(), p)
        values.getOrNull(current)?.takeIf { !it.isNaN() }?.let {
            c.drawCircle(xOf(current), yOf(it), 4 * d, p)
            p.textSize = 12 * d
            c.drawText(String.format("%.0f°", it), width - 52 * d, 15 * d, p)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (values.isEmpty()) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val f = ((e.x - left()) / (right() - left()) * (values.size - 1)).toInt().coerceIn(0, values.size - 1)
            onSeek(f)
        }
        return true
    }
}
