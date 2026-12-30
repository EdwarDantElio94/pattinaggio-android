package it.pattinaggio.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot

/** Porting di sk_prototype/angles.py. 180° = arto disteso. */
object Angles {
    const val MIN_CONFIDENCE = 0.3

    private data class Joint(val name: String, val a: String, val vertex: String, val c: String)

    private val JOINTS = listOf(
        Joint("ginocchio_sx", "left_hip", "left_knee", "left_ankle"),
        Joint("ginocchio_dx", "right_hip", "right_knee", "right_ankle"),
        Joint("gomito_sx", "left_shoulder", "left_elbow", "left_wrist"),
        Joint("gomito_dx", "right_shoulder", "right_elbow", "right_wrist"),
        Joint("anca_sx", "left_shoulder", "left_hip", "left_knee"),
        Joint("anca_dx", "right_shoulder", "right_hip", "right_knee"),
        Joint("gomito_busto_sx", "left_elbow", "left_shoulder", "left_hip"),
        Joint("gomito_busto_dx", "right_elbow", "right_shoulder", "right_hip"),
    )

    val ALL_NAMES: List<String> = JOINTS.map { it.name } + "inclinazione_busto"

    /** Nomi leggibili (come nel report Windows). */
    val LABELS: Map<String, String> = mapOf(
        "ginocchio_sx" to "Ginocchio sinistro",
        "ginocchio_dx" to "Ginocchio destro",
        "gomito_sx" to "Gomito sinistro",
        "gomito_dx" to "Gomito destro",
        "anca_sx" to "Anca sinistra",
        "anca_dx" to "Anca destra",
        "inclinazione_busto" to "Inclinazione busto",
        "gomito_busto_sx" to "Gomito sx rispetto al busto",
        "gomito_busto_dx" to "Gomito dx rispetto al busto",
    )

    /** Per ogni angolo, un valore per fotogramma (NaN dove non calcolabile). */
    fun series(frames: List<FrameRecord>): Map<String, DoubleArray> {
        val out = ALL_NAMES.associateWith { DoubleArray(frames.size) { Double.NaN } }
        for ((i, r) in frames.withIndex()) {
            val a = computeAll(r.effectiveKeypoints)
            for (n in ALL_NAMES) a[n]?.let { out.getValue(n)[i] = it }
        }
        return out
    }

    private fun angleAtVertex(a: Keypoint, v: Keypoint, c: Keypoint): Double? {
        val v1x = a.x - v.x
        val v1y = a.y - v.y
        val v2x = c.x - v.x
        val v2y = c.y - v.y
        val m1 = hypot(v1x, v1y)
        val m2 = hypot(v2x, v2y)
        if (m1 < 1e-6 || m2 < 1e-6) return null
        val cos = ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cos))
    }

    private fun jointAngle(kp: Map<String, Keypoint>, j: Joint, minConf: Double): Double? {
        val a = kp[j.a] ?: return null
        val v = kp[j.vertex] ?: return null
        val c = kp[j.c] ?: return null
        if (a.confidence < minConf || v.confidence < minConf || c.confidence < minConf) return null
        return angleAtVertex(a, v, c)
    }

    private fun trunkLean(kp: Map<String, Keypoint>, minConf: Double): Double? {
        val ls = kp["left_shoulder"]
        val rs = kp["right_shoulder"]
        if (ls == null || rs == null || ls.confidence < minConf || rs.confidence < minConf) return null
        val sx = (ls.x + rs.x) / 2
        val sy = (ls.y + rs.y) / 2
        val lh = kp["left_hip"]
        val rh = kp["right_hip"]
        val hx: Double
        val hy: Double
        if (lh != null && rh != null && lh.confidence >= minConf && rh.confidence >= minConf) {
            hx = (lh.x + rh.x) / 2
            hy = (lh.y + rh.y) / 2
        } else {
            val hc = kp["hip_center"]
            if (hc == null || hc.confidence < minConf) return null
            hx = hc.x
            hy = hc.y
        }
        val dx = sx - hx
        val dy = sy - hy
        if (abs(dx) < 1e-6 && abs(dy) < 1e-6) return null
        return Math.toDegrees(atan2(abs(dx), abs(dy)))
    }

    /** Tutti gli angoli di un fotogramma: nome -> gradi, null se non calcolabile. */
    fun computeAll(keypoints: List<Keypoint>, minConf: Double = MIN_CONFIDENCE): Map<String, Double?> {
        val kp = keypoints.associateBy { it.name }
        val out = LinkedHashMap<String, Double?>()
        for (j in JOINTS) out[j.name] = jointAngle(kp, j, minConf)
        out["inclinazione_busto"] = trunkLean(kp, minConf)
        return out
    }
}
