package it.pattinaggio.core

import kotlin.math.abs
import kotlin.math.hypot

/** Porting del rilevamento dei glitch isolati di problem_detector.py. */
object Glitch {
    const val ANOMALOUS_BONE_CHANGE_RATIO = 0.5
    const val NEIGHBOR_AGREEMENT_RATIO = 0.2

    private val KEY_BONES = listOf(
        "left_shoulder" to "left_hip", "right_shoulder" to "right_hip",
        "left_hip" to "left_knee", "right_hip" to "right_knee",
        "left_knee" to "left_ankle", "right_knee" to "right_ankle",
    )

    private fun boneLength(kp: Map<String, Keypoint>, a: String, b: String): Double? {
        val p = kp[a] ?: return null
        val q = kp[b] ?: return null
        return hypot(p.x - q.x, p.y - q.y)
    }

    private fun isolated(now: Map<String, Keypoint>, prev: Map<String, Keypoint>, next: Map<String, Keypoint>): Boolean {
        for ((a, b) in KEY_BONES) {
            val ln = boneLength(now, a, b) ?: continue
            val lp = boneLength(prev, a, b)
            val lx = boneLength(next, a, b)
            val rp = if (lp != null && lp > 1e-3) abs(ln - lp) / lp else null
            val rx = if (lx != null && lx > 1e-3) abs(ln - lx) / lx else null
            val dp = rp != null && rp > ANOMALOUS_BONE_CHANGE_RATIO
            val dx = rx != null && rx > ANOMALOUS_BONE_CHANGE_RATIO
            if (rp != null && rx != null) {
                val rpn = if (lp!! > 1e-3) abs(lp - lx!!) / lp else null
                val agree = rpn != null && rpn <= NEIGHBOR_AGREEMENT_RATIO
                if ((dp || dx) && agree) return true
            }
        }
        return false
    }

    private fun usable(r: FrameRecord) = r.trackingState == "tracked" && r.keypoints.isNotEmpty()

    /** Vero solo se il fotogramma è un glitch isolato con entrambi i vicini affidabili. */
    fun isIsolatedGlitch(rec: FrameRecord, prev: FrameRecord?, next: FrameRecord?): Boolean {
        if (prev == null || next == null) return false
        if (!usable(rec) || !usable(prev) || !usable(next)) return false
        return isolated(rec.keypoints.associateBy { it.name }, prev.keypoints.associateBy { it.name }, next.keypoints.associateBy { it.name })
    }

    /** Punto medio dei vicini, nell'ordine dei punti del fotogramma precedente. */
    fun interpolate(prev: FrameRecord, next: FrameRecord): List<Keypoint> {
        val nb = next.keypoints.associateBy { it.name }
        return prev.keypoints.mapNotNull { p ->
            val n = nb[p.name] ?: return@mapNotNull null
            Keypoint(p.name, (p.x + n.x) / 2.0, (p.y + n.y) / 2.0, (p.confidence + n.confidence) / 2.0)
        }
    }
}
