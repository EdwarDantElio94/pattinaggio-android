package it.pattinaggio.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import it.pattinaggio.core.FrameRecord
import it.pattinaggio.core.Trajectory
import kotlin.math.min

/** Mostra il fotogramma (o sfondo nero) con scheletro e traiettoria dei pattini sopra. */
class FrameView(context: Context) : View(context) {

    var bitmap: Bitmap? = null
    var projectWidth = 0
    var projectHeight = 0
    var record: FrameRecord? = null
    var flight: Trajectory.Flight? = null
    var frameNumber = 0
    var showSkeleton = true
    var showTrajectory = true
    var blackBackground = false

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.BLACK; strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        if (projectWidth <= 0 || projectHeight <= 0) return
        val s = min(width.toFloat() / projectWidth, height.toFloat() / projectHeight)
        val tx = (width - projectWidth * s) / 2f
        val ty = (height - projectHeight * s) / 2f
        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(s, s)
        val bmp = bitmap
        if (!blackBackground && bmp != null) {
            canvas.drawBitmap(bmp, null, RectF(0f, 0f, projectWidth.toFloat(), projectHeight.toFloat()), null)
        }
        val px = 1f / s  // un pixel dello schermo, in coordinate del progetto
        if (showTrajectory) drawTrajectory(canvas, px)
        if (showSkeleton) drawSkeleton(canvas, px)
        canvas.restore()
    }

    private fun drawSkeleton(canvas: Canvas, px: Float) {
        val kps = record?.effectiveKeypoints ?: return
        if (kps.isEmpty()) return
        val byName = kps.associateBy { it.name }
        line.strokeWidth = 2.5f * px
        for ((a, b) in Skeleton.EDGES) {
            val pa = byName[a] ?: continue
            val pb = byName[b] ?: continue
            if (pa.confidence < Skeleton.DRAW_CONFIDENCE || pb.confidence < Skeleton.DRAW_CONFIDENCE) continue
            line.color = Skeleton.colorOf(a)
            canvas.drawLine(pa.x.toFloat(), pa.y.toFloat(), pb.x.toFloat(), pb.y.toFloat(), line)
        }
        for (k in kps) {
            if (k.confidence < Skeleton.DRAW_CONFIDENCE) continue
            dot.color = Skeleton.colorOf(k.name)
            canvas.drawCircle(k.x.toFloat(), k.y.toFloat(), 4f * px, dot)
        }
    }

    private fun drawTrajectory(canvas: Canvas, px: Float) {
        val f = flight ?: return
        val measured = f.measuredUntil(frameNumber)
        // Parabola tratteggiata (bianca) sopra, punti e linea misurata sotto.
        if (measured.size >= 2) {
            val path = Path()
            measured.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat()) }
            outline.strokeWidth = 5f * px
            canvas.drawPath(path, outline)
            line.strokeWidth = 2.5f * px
            line.color = Color.YELLOW
            line.pathEffect = null
            canvas.drawPath(path, line)
        }
        for (p in measured) {
            dot.color = Color.YELLOW
            canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), 3f * px, dot)
        }
        val par = f.parabolaUntil(frameNumber)
        if (par.size >= 2) {
            val path = Path()
            par.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.first.toFloat(), p.second.toFloat()) else path.lineTo(p.first.toFloat(), p.second.toFloat()) }
            outline.strokeWidth = 4.5f * px
            outline.pathEffect = DashPathEffect(floatArrayOf(10f * px, 7f * px), 0f)
            canvas.drawPath(path, outline)
            outline.pathEffect = null
            line.strokeWidth = 2f * px
            line.color = Color.WHITE
            line.pathEffect = DashPathEffect(floatArrayOf(10f * px, 7f * px), 0f)
            canvas.drawPath(path, line)
            line.pathEffect = null
        }
        measured.firstOrNull { it.frame == f.takeoff }?.let {
            dot.color = Color.rgb(0, 200, 0); canvas.drawCircle(it.x.toFloat(), it.y.toFloat(), 5f * px, dot)
        }
        if (frameNumber >= f.landing) measured.firstOrNull { it.frame == f.landing }?.let {
            dot.color = Color.rgb(230, 0, 0); canvas.drawCircle(it.x.toFloat(), it.y.toFloat(), 5f * px, dot)
        }
    }
}
