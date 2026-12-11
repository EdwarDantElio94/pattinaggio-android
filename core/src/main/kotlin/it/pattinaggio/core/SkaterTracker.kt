package it.pattinaggio.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class Detection(val bbox: DoubleArray, val score: Double, val keypoints: List<Keypoint>, val rawIndex: Int = 0)

class TrackResult(val state: String, val bbox: DoubleArray, val detection: Detection?, val switch: Boolean = false)

/** Parametri del tracker: stessi nomi e valori di PipelineConfig. */
data class TrackerConfig(
    val iouThreshold: Double = 0.3,
    val maxFramesLost: Int = 15,
    val maxAreaRatio: Double = 0.5,
    val minHeightWidthRatio: Double = 1.1,
    val edgeMarginRatio: Double = 0.02,
    val reacquireEdgeFraction: Double = 0.35,
    val reacquireSizeRatioMin: Double = 0.3,
    val reacquireSizeRatioMax: Double = 3.0,
)

/** Porting di sk_prototype/tracker.py (un solo pattinatore per video). */
class SkaterTracker(private val frameW: Int, private val frameH: Int, private val cfg: TrackerConfig = TrackerConfig()) {

    var kf: BBoxKalman? = null
        private set
    var initialized = false
        private set
    private var exitSide: String? = null
    private var lastKnownArea: Double? = null

    companion object {
        fun iou(a: DoubleArray, b: DoubleArray): Double {
            val iw = max(0.0, min(a[2], b[2]) - max(a[0], b[0]))
            val ih = max(0.0, min(a[3], b[3]) - max(a[1], b[1]))
            val inter = iw * ih
            val union = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1]) + max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1]) - inter
            return if (union <= 0) 0.0 else inter / union
        }

        fun area(b: DoubleArray) = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    }

    private fun center(b: DoubleArray) = doubleArrayOf((b[0] + b[2]) / 2.0, (b[1] + b[3]) / 2.0)

    private fun isPlausible(b: DoubleArray): Boolean {
        val w = max(0.0, b[2] - b[0])
        val h = max(0.0, b[3] - b[1])
        if (w <= 0 || h <= 0) return false
        val frameArea = frameW.toDouble() * frameH
        if (frameArea > 0 && (w * h) / frameArea > cfg.maxAreaRatio) return false
        if (h / w < cfg.minHeightWidthRatio) return false
        return true
    }

    private fun isOutsideFrame(b: DoubleArray): Boolean {
        val c = center(b)
        val mx = frameW * cfg.edgeMarginRatio
        val my = frameH * cfg.edgeMarginRatio
        return c[0] < -mx || c[0] > frameW + mx || c[1] < -my || c[1] > frameH + my
    }

    private fun exitSideFor(b: DoubleArray): String? {
        val c = center(b)
        val overs = listOf("left" to -c[0], "right" to c[0] - frameW, "top" to -c[1], "bottom" to c[1] - frameH)
        val best = overs.maxByOrNull { it.second }!!  // a parità, il primo (come max() di Python)
        return if (best.second > 0) best.first else null
    }

    private fun pickPlausible(dets: List<Detection>): Detection? {
        val pl = dets.filter { isPlausible(it.bbox) }
        if (pl.isEmpty()) return null
        val cx0 = frameW / 2.0
        val cy0 = frameH / 2.0
        fun scoreFn(d: Detection): Double {
            val a = area(d.bbox)
            val c = center(d.bbox)
            val dist = hypot(c[0] - cx0, c[1] - cy0)
            val maxDist = hypot(cx0, cy0).let { if (it == 0.0) 1.0 else it }
            val centrality = 1.0 - min(dist / maxDist, 1.0)
            return a * (0.7 + 0.3 * centrality)
        }
        return pl.maxByOrNull { scoreFn(it) }
    }

    private fun pickNearExit(dets: List<Detection>): Detection? {
        val side = exitSide ?: return null
        val lastArea = lastKnownArea ?: return null
        val cands = ArrayList<Detection>()
        for (d in dets) {
            if (!isPlausible(d.bbox)) continue
            val ratio = area(d.bbox) / max(lastArea, 1e-6)
            if (ratio < cfg.reacquireSizeRatioMin || ratio > cfg.reacquireSizeRatioMax) continue
            val c = center(d.bbox)
            val near = when (side) {
                "left" -> c[0] < frameW * cfg.reacquireEdgeFraction
                "right" -> c[0] > frameW * (1 - cfg.reacquireEdgeFraction)
                "top" -> c[1] < frameH * cfg.reacquireEdgeFraction
                "bottom" -> c[1] > frameH * (1 - cfg.reacquireEdgeFraction)
                else -> false
            }
            if (near) cands.add(d)
        }
        return cands.maxByOrNull { area(it.bbox) }
    }

    private fun resetExit() { exitSide = null; lastKnownArea = null }

    private fun reinitialize(dets: List<Detection>): TrackResult? {
        val near = pickNearExit(dets)
        if (near != null) {
            kf = BBoxKalman(near.bbox); resetExit()
            return TrackResult("tracked", near.bbox, near)
        }
        val d = pickPlausible(dets) ?: return null
        kf = BBoxKalman(d.bbox); resetExit()
        return TrackResult("tracked", d.bbox, d, switch = true)
    }

    fun update(dets: List<Detection>): TrackResult {
        if (!initialized) {
            val d = pickPlausible(dets) ?: return TrackResult("lost", doubleArrayOf(0.0, 0.0, 0.0, 0.0), null)
            kf = BBoxKalman(d.bbox)
            initialized = true
            resetExit()
            return TrackResult("tracked", d.bbox, d)
        }
        val k = kf!!
        val predicted = k.predict()
        var best: Detection? = null
        var bestIou = 0.0
        for (d in dets) {
            val s = iou(predicted, d.bbox)
            if (s > bestIou) { bestIou = s; best = d }
        }
        if (best != null && bestIou >= cfg.iouThreshold) {
            k.update(best.bbox)
            resetExit()
            return TrackResult("tracked", k.currentBbox(), best)
        }
        if (isOutsideFrame(predicted) && exitSide == null) {
            exitSide = exitSideFor(predicted)
            lastKnownArea = area(k.currentBbox())
        }
        if (k.framesSinceUpdate <= cfg.maxFramesLost) return TrackResult("predicted", predicted, null)
        return reinitialize(dets) ?: TrackResult("lost", predicted, null)
    }
}
