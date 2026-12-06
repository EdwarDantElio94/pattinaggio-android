package it.pattinaggio.core

import kotlin.math.sqrt

/** Porting di sk_prototype/trajectory.py (parabola di volo dei pattini, in pixel). */
object Trajectory {
    const val MIN_CONFIDENCE = 0.3
    const val MIN_FIT_POINTS = 4
    const val MIN_SPAN_FRACTION = 0.5
    const val CURVE_SAMPLES_PER_FRAME = 4

    data class Point(val frame: Int, val x: Double, val y: Double)

    /** Punto medio delle due caviglie, o null se una manca o ha confidenza bassa. */
    fun skatePoint(keypoints: List<Keypoint>, minConf: Double = MIN_CONFIDENCE): Pair<Double, Double>? {
        if (keypoints.isEmpty()) return null
        val byName = keypoints.associateBy { it.name }
        val la = byName["left_ankle"] ?: return null
        val ra = byName["right_ankle"] ?: return null
        if (la.confidence < minConf || ra.confidence < minConf) return null
        return Pair((la.x + ra.x) / 2.0, (la.y + ra.y) / 2.0)
    }

    class Flight(
        val takeoff: Int,
        val landing: Int,
        val points: List<Point>,
        val nFlightFrames: Int,
        /** (vx, x0) */
        val xCoef: DoubleArray?,
        /** (a, b, c) */
        val yCoef: DoubleArray?,
        val rmsPx: Double?,
        val fitReason: String,
    ) {
        val hasParabola: Boolean get() = xCoef != null && yCoef != null

        fun measuredUntil(frame: Int?): List<Point> =
            if (frame == null) points else points.filter { it.frame <= frame }

        /** Campioni (x, y) della parabola da stacco a min(frame, atterraggio). */
        fun parabolaUntil(frame: Int?): List<Pair<Double, Double>> {
            val x = xCoef ?: return emptyList()
            val y = yCoef ?: return emptyList()
            val end = if (frame == null) landing else minOf(frame, landing)
            if (end < takeoff) return emptyList()
            val n = maxOf(2, ((end - takeoff) * CURVE_SAMPLES_PER_FRAME) + 1)
            return (0 until n).map { i ->
                val t = takeoff + (end - takeoff).toDouble() * i / (n - 1)
                Pair(x[0] * t + x[1], y[0] * t * t + y[1] * t + y[2])
            }
        }
    }

    fun build(byFrame: Map<Int, FrameRecord>, takeoff: Int, landing: Int, minConf: Double = MIN_CONFIDENCE): Flight {
        val nFlight = maxOf(0, landing - takeoff + 1)
        val pts = ArrayList<Point>()
        for (fn in takeoff..landing) {
            val rec = byFrame[fn] ?: continue
            if (rec.trackingState != "tracked") continue
            val p = skatePoint(rec.effectiveKeypoints, minConf) ?: continue
            pts += Point(fn, p.first, p.second)
        }
        fun fail(reason: String) = Flight(takeoff, landing, pts, nFlight, null, null, null, reason)

        if (pts.size < MIN_FIT_POINTS) {
            return fail("punti misurati insufficienti (${pts.size}, servono almeno $MIN_FIT_POINTS)")
        }
        val frames = DoubleArray(pts.size) { pts[it].frame.toDouble() }
        val span = frames.max() - frames.min()
        if (landing > takeoff && span < MIN_SPAN_FRACTION * (landing - takeoff)) {
            return fail("i punti misurati coprono meno di metà del volo")
        }
        val xs = DoubleArray(pts.size) { pts[it].x }
        val ys = DoubleArray(pts.size) { pts[it].y }
        val t0 = frames.average()
        val tc = DoubleArray(frames.size) { frames[it] - t0 }
        val lx = polyfit(tc, xs, 1)               // [vx, x0c]
        val ly = polyfit(tc, ys, 2)               // [a, bc, cc]
        val vx = lx[0]
        val x0c = lx[1]
        val a = ly[0]
        val bc = ly[1]
        val cc = ly[2]
        if (a <= 0) {
            return fail("la curva misurata non ha l'apice verso l'alto (concavità non compatibile con un volo)")
        }
        val b = bc - 2 * a * t0
        val c = a * t0 * t0 - bc * t0 + cc
        val x0 = x0c - vx * t0
        var sum = 0.0
        for (i in frames.indices) {
            val fx = vx * frames[i] + x0
            val fy = a * frames[i] * frames[i] + b * frames[i] + c
            sum += (xs[i] - fx) * (xs[i] - fx) + (ys[i] - fy) * (ys[i] - fy)
        }
        return Flight(
            takeoff, landing, pts, nFlight,
            doubleArrayOf(vx, x0), doubleArrayOf(a, b, c),
            sqrt(sum / frames.size), "",
        )
    }

    /** Il salto di cui mostrare il tracciato: quello con lo stacco più recente <= frame. */
    fun activeJump(jumps: List<JumpMarker>, frame: Int): JumpMarker? =
        jumps.filter { it.takeoffFrame <= frame }.maxByOrNull { it.takeoffFrame }

    /** Minimi quadrati di grado `deg`; coefficienti dal più alto al più basso (come numpy.polyfit). */
    internal fun polyfit(t: DoubleArray, y: DoubleArray, deg: Int): DoubleArray {
        val n = deg + 1
        val m = Array(n) { DoubleArray(n + 1) }
        for (i in 0 until n) {
            for (j in 0 until n) {
                var s = 0.0
                for (k in t.indices) s += Math.pow(t[k], (2 * deg - i - j).toDouble())
                m[i][j] = s
            }
            var s = 0.0
            for (k in t.indices) s += Math.pow(t[k], (deg - i).toDouble()) * y[k]
            m[i][n] = s
        }
        for (col in 0 until n) {
            var piv = col
            for (r in col + 1 until n) if (Math.abs(m[r][col]) > Math.abs(m[piv][col])) piv = r
            val tmp = m[col]; m[col] = m[piv]; m[piv] = tmp
            for (r in col + 1 until n) {
                val f = m[r][col] / m[col][col]
                for (c in col until n + 1) m[r][c] -= f * m[col][c]
            }
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var s = m[i][n]
            for (j in i + 1 until n) s -= m[i][j] * x[j]
            x[i] = s / m[i][i]
        }
        return x
    }
}
