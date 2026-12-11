package it.pattinaggio.core

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Rilevatore di persone YOLOX: preparazione e lettura dell'uscita, riscritte
 * da rtmlib (yolox.py / object_detection/post_processings.py).
 * Come in rtmlib (det_mode "human") si restituiscono le caselle di TUTTE le
 * classi sopra soglia, non solo "persona": per avere gli stessi risultati del
 * Windows non le filtro (`personOnly` le restringe alla classe 0).
 */
object YoloxCodec {
    const val NMS_THR = 0.45
    const val SCORE_THR = 0.7

    class Prep(val input: FloatArray, val ratio: Double)

    fun preprocess(img: FrameImage, inH: Int, inW: Int): Prep {
        val w = img.width
        val h = img.height
        val plane = inH * inW
        val out = FloatArray(3 * plane) { 114f }
        val px = img.argb
        if (h == inH && w == inW) {
            for (i in 0 until plane) {
                val p = px[i]
                out[i] = (p and 0xFF).toFloat()
                out[plane + i] = ((p shr 8) and 0xFF).toFloat()
                out[2 * plane + i] = ((p shr 16) and 0xFF).toFloat()
            }
            return Prep(out, 1.0)
        }
        val ratio = min(inH.toDouble() / h, inW.toDouble() / w)
        val nw = (w * ratio).toInt()
        val nh = (h * ratio).toInt()
        val scx = w.toDouble() / nw
        val scy = h.toDouble() / nh
        for (dy in 0 until nh) {
            val sy = (dy + 0.5) * scy - 0.5
            val y0 = floor(sy).toInt()
            val fy = sy - y0
            val ya = y0.coerceIn(0, h - 1)
            val yb = (y0 + 1).coerceIn(0, h - 1)
            for (dx in 0 until nw) {
                val sx = (dx + 0.5) * scx - 0.5
                val x0 = floor(sx).toInt()
                val fx = sx - x0
                val xa = x0.coerceIn(0, w - 1)
                val xb = (x0 + 1).coerceIn(0, w - 1)
                val p00 = px[ya * w + xa]; val p01 = px[ya * w + xb]
                val p10 = px[yb * w + xa]; val p11 = px[yb * w + xb]
                val o = dy * inW + dx
                for (c in 0..2) {
                    val sh = 8 * c
                    val v = (1 - fy) * ((1 - fx) * ((p00 shr sh) and 0xFF) + fx * ((p01 shr sh) and 0xFF)) +
                        fy * ((1 - fx) * ((p10 shr sh) and 0xFF) + fx * ((p11 shr sh) and 0xFF))
                    out[c * plane + o] = Math.round(v).toFloat()
                }
            }
        }
        return Prep(out, ratio)
    }

    class Box(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val score: Double, val cls: Int) {
        fun toArray() = doubleArrayOf(x1, y1, x2, y2)
    }

    /** `out`: uscita (1, N, cols) appiattita. `cols` 4 o >5: senza NMS interno; 5: con NMS interno. */
    fun postprocess(out: FloatArray, n: Int, cols: Int, inH: Int, inW: Int, ratio: Double,
                    personOnly: Boolean = false): List<Box> {
        val boxes = ArrayList<Box>()
        if (cols == 4 || cols > 5) {
            val strides = intArrayOf(8, 16, 32)
            val gx = ArrayList<Int>(); val gy = ArrayList<Int>(); val st = ArrayList<Int>()
            for (s in strides) {
                for (y in 0 until inH / s) for (x in 0 until inW / s) { gx.add(x); gy.add(y); st.add(s) }
            }
            require(gx.size == n) { "numero di ancore ${gx.size} diverso da $n" }
            val nCls = cols - 5
            val bx1 = DoubleArray(n); val by1 = DoubleArray(n); val bx2 = DoubleArray(n); val by2 = DoubleArray(n)
            for (i in 0 until n) {
                val o = i * cols
                val cx = (out[o].toDouble() + gx[i]) * st[i]
                val cy = (out[o + 1].toDouble() + gy[i]) * st[i]
                val w = exp(out[o + 2].toDouble()) * st[i]
                val h = exp(out[o + 3].toDouble()) * st[i]
                bx1[i] = (cx - w / 2.0) / ratio
                by1[i] = (cy - h / 2.0) / ratio
                bx2[i] = (cx + w / 2.0) / ratio
                by2[i] = (cy + h / 2.0) / ratio
            }
            val classes = if (personOnly) 0..0 else 0 until nCls
            for (c in classes) {
                val valid = (0 until n).filter { out[it * cols + 4].toDouble() * out[it * cols + 5 + c] > SCORE_THR }
                if (valid.isEmpty()) continue
                val sc = DoubleArray(valid.size) { out[valid[it] * cols + 4].toDouble() * out[valid[it] * cols + 5 + c] }
                val keep = nms(valid.map { bx1[it] }.toDoubleArray(), valid.map { by1[it] }.toDoubleArray(),
                    valid.map { bx2[it] }.toDoubleArray(), valid.map { by2[it] }.toDoubleArray(), sc, NMS_THR)
                for (k in keep) boxes.add(Box(bx1[valid[k]], by1[valid[k]], bx2[valid[k]], by2[valid[k]], sc[k], c))
            }
        } else if (cols == 5) {
            for (i in 0 until n) {
                val o = i * 5
                if (out[o + 4] > 0.3f) boxes.add(Box(out[o] / ratio, out[o + 1] / ratio, out[o + 2] / ratio, out[o + 3] / ratio, out[o + 4].toDouble(), 0))
            }
        }
        return boxes
    }

    /** NMS a classe singola con la convenzione "+1" di rtmlib. Ritorna gli indici tenuti. */
    fun nms(x1: DoubleArray, y1: DoubleArray, x2: DoubleArray, y2: DoubleArray, scores: DoubleArray, thr: Double): List<Int> {
        val areas = DoubleArray(scores.size) { (x2[it] - x1[it] + 1) * (y2[it] - y1[it] + 1) }
        var order = scores.indices.sortedByDescending { scores[it] }
        val keep = ArrayList<Int>()
        while (order.isNotEmpty()) {
            val i = order[0]
            keep.add(i)
            val rest = ArrayList<Int>()
            for (j in order.drop(1)) {
                val xx1 = max(x1[i], x1[j]); val yy1 = max(y1[i], y1[j])
                val xx2 = min(x2[i], x2[j]); val yy2 = min(y2[i], y2[j])
                val w = max(0.0, xx2 - xx1 + 1); val h = max(0.0, yy2 - yy1 + 1)
                val inter = w * h
                val ovr = inter / (areas[i] + areas[j] - inter)
                if (ovr <= thr) rest.add(j)
            }
            order = rest
        }
        return keep
    }
}
