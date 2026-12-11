package it.pattinaggio.core

import kotlin.math.sqrt

/** Porting di sk_prototype/kalman.py: Kalman a velocità costante su [cx, cy, s, r]. */
class BBoxKalman(initial: DoubleArray) {
    private val n = 7
    private var x = DoubleArray(n)
    private var p = Mat.eye(n).scaled(10.0)
    private val f = Mat.eye(n)
    private val h = Mat(4, n)
    private val q = Mat.eye(n)
    private val r = Mat.eye(4).scaled(5.0)
    var framesSinceUpdate = 0
    var age = 0
    var hits = 0

    init {
        val s = bboxToState(initial)
        for (i in 0..3) x[i] = s[i]
        for ((i, v) in listOf(0 to 4, 1 to 5, 2 to 6)) f[i, v] = 1.0
        for (i in 0..3) h[i, i] = 1.0
        for (i in 4 until n) for (j in 4 until n) p[i, j] = p[i, j] * 100.0
        for (i in 4 until n) q[i, i] = 0.1
    }

    fun predict(): DoubleArray {
        x = f.times(x)
        p = f.times(p).times(f.t()).plus(q)
        age++
        framesSinceUpdate++
        return stateToBbox(x)
    }

    fun update(bbox: DoubleArray) {
        val z = bboxToState(bbox)
        val hx = h.times(x)
        val y = DoubleArray(4) { z[it] - hx[it] }
        val s = h.times(p).times(h.t()).plus(r)
        val k = p.times(h.t()).times(s.inverse())
        val ky = k.times(y)
        x = DoubleArray(n) { x[it] + ky[it] }
        p = Mat.eye(n).minus(k.times(h)).times(p)
        framesSinceUpdate = 0
        hits++
    }

    fun currentBbox(): DoubleArray = stateToBbox(x)

    companion object {
        fun bboxToState(b: DoubleArray): DoubleArray {
            val w = maxOf(b[2] - b[0], 1e-6)
            val hh = maxOf(b[3] - b[1], 1e-6)
            return doubleArrayOf(b[0] + w / 2.0, b[1] + hh / 2.0, w * hh, w / hh)
        }

        fun stateToBbox(s: DoubleArray): DoubleArray {
            val area = maxOf(s[2], 1e-6)
            val w = sqrt(area * s[3])
            val h = area / maxOf(w, 1e-6)
            return doubleArrayOf(s[0] - w / 2.0, s[1] - h / 2.0, s[0] + w / 2.0, s[1] + h / 2.0)
        }
    }
}

/** Matrici piccole e dense, quanto basta per il filtro. */
class Mat(val rows: Int, val cols: Int) {
    private val a = DoubleArray(rows * cols)
    operator fun get(i: Int, j: Int) = a[i * cols + j]
    operator fun set(i: Int, j: Int, v: Double) { a[i * cols + j] = v }

    fun times(o: Mat): Mat {
        val r = Mat(rows, o.cols)
        for (i in 0 until rows) for (k in 0 until cols) {
            val v = this[i, k]
            if (v != 0.0) for (j in 0 until o.cols) r[i, j] = r[i, j] + v * o[k, j]
        }
        return r
    }

    fun times(v: DoubleArray): DoubleArray = DoubleArray(rows) { i -> (0 until cols).sumOf { this[i, it] * v[it] } }
    fun t(): Mat { val r = Mat(cols, rows); for (i in 0 until rows) for (j in 0 until cols) r[j, i] = this[i, j]; return r }
    fun plus(o: Mat): Mat { val r = Mat(rows, cols); for (i in a.indices) r.a[i] = a[i] + o.a[i]; return r }
    fun minus(o: Mat): Mat { val r = Mat(rows, cols); for (i in a.indices) r.a[i] = a[i] - o.a[i]; return r }
    fun scaled(k: Double): Mat { val r = Mat(rows, cols); for (i in a.indices) r.a[i] = a[i] * k; return r }

    /** Gauss-Jordan con pivot parziale. */
    fun inverse(): Mat {
        require(rows == cols)
        val n = rows
        val m = Array(n) { i -> DoubleArray(2 * n) { j -> if (j < n) this[i, j] else if (j - n == i) 1.0 else 0.0 } }
        for (c in 0 until n) {
            var piv = c
            for (r in c + 1 until n) if (Math.abs(m[r][c]) > Math.abs(m[piv][c])) piv = r
            val tmp = m[c]; m[c] = m[piv]; m[piv] = tmp
            val d = m[c][c]
            for (j in 0 until 2 * n) m[c][j] /= d
            for (r in 0 until n) if (r != c) {
                val f = m[r][c]
                if (f != 0.0) for (j in 0 until 2 * n) m[r][j] -= f * m[c][j]
            }
        }
        val r = Mat(n, n)
        for (i in 0 until n) for (j in 0 until n) r[i, j] = m[i][n + j]
        return r
    }

    companion object {
        fun eye(n: Int): Mat { val r = Mat(n, n); for (i in 0 until n) r[i, i] = 1.0; return r }
    }
}
