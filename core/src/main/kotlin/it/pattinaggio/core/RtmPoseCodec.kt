package it.pattinaggio.core

import kotlin.math.floor

/** Un'immagine come la dà Android (Bitmap.getPixels): un intero ARGB per pixel. */
class FrameImage(val argb: IntArray, val width: Int, val height: Int) {
    init { require(argb.size == width * height) { "dimensioni incoerenti" } }
}

/**
 * Preparazione e lettura dell'uscita di RTMPose, riscritte da rtmlib
 * (pre_processings.py / rtmpose.py / post_processings.py). Dettagli da
 * conservare per avere gli stessi numeri del Python:
 *  - rtmlib passa il fotogramma in ordine BGR e lo normalizza con la media e
 *    la deviazione "RGB" del modello, canale per canale nell'ordine dell'array
 *    (quindi il canale 0 è il blu, diviso 58.395).
 *  - il ritaglio è una scala + traslazione (nessuna rotazione) sulla casella
 *    allargata del 25%, con le proporzioni del modello.
 */
object RtmPoseCodec {
    val MEAN = doubleArrayOf(123.675, 116.28, 103.53)
    val STD = doubleArrayOf(58.395, 57.12, 57.375)
    const val PADDING = 1.25
    const val SIMCC_SPLIT_RATIO = 2.0

    class Prep(val input: FloatArray, val center: DoubleArray, val scale: DoubleArray)

    fun preprocess(img: FrameImage, bbox: DoubleArray, inW: Int, inH: Int): Prep {
        val cx = (bbox[0] + bbox[2]) * 0.5
        val cy = (bbox[1] + bbox[3]) * 0.5
        var sw = (bbox[2] - bbox[0]) * PADDING
        var sh = (bbox[3] - bbox[1]) * PADDING
        val aspect = inW.toDouble() / inH
        if (sw > sh * aspect) sh = sw / aspect else sw = sh * aspect
        val k = inW / sw  // pixel del modello per pixel del video
        val plane = inW * inH
        val out = FloatArray(3 * plane)
        val w = img.width
        val h = img.height
        val px = img.argb
        for (dy in 0 until inH) {
            val sy = cy + (dy - inH * 0.5) / k
            val y0 = floor(sy).toInt()
            val fy = sy - y0
            for (dx in 0 until inW) {
                val sx = cx + (dx - inW * 0.5) / k
                val x0 = floor(sx).toInt()
                val fx = sx - x0
                var b = 0.0
                var g = 0.0
                var r = 0.0
                for (j in 0..1) {
                    val yy = y0 + j
                    if (yy < 0 || yy >= h) continue
                    val wy = if (j == 0) 1 - fy else fy
                    for (i in 0..1) {
                        val xx = x0 + i
                        if (xx < 0 || xx >= w) continue
                        val wgt = wy * (if (i == 0) 1 - fx else fx)
                        val p = px[yy * w + xx]
                        b += wgt * (p and 0xFF)
                        g += wgt * ((p shr 8) and 0xFF)
                        r += wgt * ((p shr 16) and 0xFF)
                    }
                }
                val o = dy * inW + dx
                out[o] = ((b - MEAN[0]) / STD[0]).toFloat()
                out[plane + o] = ((g - MEAN[1]) / STD[1]).toFloat()
                out[2 * plane + o] = ((r - MEAN[2]) / STD[2]).toFloat()
            }
        }
        return Prep(out, doubleArrayOf(cx, cy), doubleArrayOf(sw, sh))
    }

    class Decoded(val xy: DoubleArray, val scores: DoubleArray)

    /**
     * simccX: K x wx, simccY: K x wy (appiattiti per riga). Ritorna le 26
     * coordinate nel fotogramma originale e il punteggio di ciascuna.
     */
    fun decode(
        simccX: FloatArray, simccY: FloatArray, k: Int, wx: Int, wy: Int,
        center: DoubleArray, scale: DoubleArray, inW: Int, inH: Int,
    ): Decoded {
        val xy = DoubleArray(k * 2)
        val scores = DoubleArray(k)
        for (j in 0 until k) {
            var bx = 0; var mx = simccX[j * wx]
            for (i in 1 until wx) { val v = simccX[j * wx + i]; if (v > mx) { mx = v; bx = i } }
            var by = 0; var my = simccY[j * wy]
            for (i in 1 until wy) { val v = simccY[j * wy + i]; if (v > my) { my = v; by = i } }
            val v = 0.5 * (mx.toDouble() + my.toDouble())
            var lx = bx.toDouble()
            var ly = by.toDouble()
            if (v <= 0.0) { lx = -1.0; ly = -1.0 }
            lx /= SIMCC_SPLIT_RATIO
            ly /= SIMCC_SPLIT_RATIO
            xy[2 * j] = lx / inW * scale[0] + center[0] - scale[0] / 2
            xy[2 * j + 1] = ly / inH * scale[1] + center[1] - scale[1] / 2
            scores[j] = v
        }
        return Decoded(xy, scores)
    }
}
