package it.pattinaggio.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import it.pattinaggio.core.JumpMarker

/**
 * Barra di scorrimento con i salti: fascia chiara fra stacco (verde) e
 * atterraggio (rosso). Si trascina e il fotogramma cambia al rilascio,
 * come nell'app Windows. Per ora i marcatori si vedono ma non si spostano.
 */
class MarkersBar(context: Context) : View(context) {

    var frameCount = 0
        set(v) { field = v; invalidate() }
    var current = 0
        set(v) { field = v; if (!dragging) invalidate() }
    var jumps: List<JumpMarker> = emptyList()
        set(v) { field = v; invalidate() }
    var onSeek: (Int) -> Unit = {}

    private var dragging = false
    private var preview = 0
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (64 * d).toInt())
    }

    private fun xOf(frame: Int): Float {
        val pad = 16 * d
        if (frameCount <= 1) return pad
        return pad + (width - 2 * pad) * frame / (frameCount - 1)
    }

    private fun frameAt(x: Float): Int {
        val pad = 16 * d
        if (frameCount <= 1) return 0
        val f = ((x - pad) / (width - 2 * pad) * (frameCount - 1)).toInt()
        return f.coerceIn(0, frameCount - 1)
    }

    override fun onDraw(c: Canvas) {
        val mid = height / 2f
        p.style = Paint.Style.FILL
        p.color = Color.rgb(70, 70, 70)
        c.drawRoundRect(xOf(0), mid - 3 * d, xOf(frameCount - 1), mid + 3 * d, 3 * d, 3 * d, p)
        for (j in jumps) {
            p.color = Color.argb(110, 255, 255, 255)
            c.drawRect(xOf(j.takeoffFrame), mid - 14 * d, xOf(j.landingFrame), mid + 14 * d, p)
            p.strokeWidth = 3 * d
            p.color = Color.rgb(0, 200, 0)
            c.drawLine(xOf(j.takeoffFrame), mid - 18 * d, xOf(j.takeoffFrame), mid + 18 * d, p)
            p.color = Color.rgb(230, 0, 0)
            c.drawLine(xOf(j.landingFrame), mid - 18 * d, xOf(j.landingFrame), mid + 18 * d, p)
        }
        val cur = if (dragging) preview else current
        p.color = Color.rgb(0, 160, 255)
        c.drawCircle(xOf(cur), mid, 9 * d, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (frameCount == 0) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true; preview = frameAt(e.x); invalidate()
            }
            MotionEvent.ACTION_MOVE -> { preview = frameAt(e.x); invalidate() }
            MotionEvent.ACTION_UP -> { dragging = false; current = frameAt(e.x); onSeek(current); invalidate() }
            MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate() }
        }
        return true
    }
}
