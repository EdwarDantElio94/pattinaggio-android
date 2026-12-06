package it.pattinaggio.core

import java.util.Locale

/** Porting della parte di sk_prototype/jumps.py: tempo di volo, altezza e margine. */
object Jumps {
    const val GRAVITY = 9.81

    data class Height(val cm: Double, val marginCm: Double, val marginPct: Double)

    fun flightTimeS(j: JumpMarker, fps: Double): Double =
        if (fps == 0.0) 0.0 else (j.landingFrame - j.takeoffFrame) / fps

    /** h = g*t²/8, margine da ±1 fotogramma su ciascun confine. Tutto 0 se non calcolabile. */
    fun estimateHeight(flightTimeS: Double, fps: Double): Height {
        if (flightTimeS <= 0 || fps == 0.0) return Height(0.0, 0.0, 0.0)
        val h = GRAVITY * flightTimeS * flightTimeS / 8
        val dt = 2 / fps
        val m = GRAVITY * flightTimeS * dt / 4
        val pct = if (h > 0) m / h * 100 else 0.0
        return Height(h * 100, m * 100, pct)
    }

    fun estimatedHeight(j: JumpMarker, fps: Double) = estimateHeight(flightTimeS(j, fps), fps)

    /** "20 cm (±3 cm, ±17%)" oppure null se l'altezza non è calcolabile. */
    fun heightText(h: Height, asciiOnly: Boolean = false): String? {
        if (h.cm == 0.0) return null
        val pm = if (asciiOnly) "+/-" else "±"
        return String.format(Locale.ROOT, "%s cm (%s%s cm, %s%s%%)", pyRound0(h.cm), pm, pyRound0(h.marginCm), pm, pyRound0(h.marginPct))
    }

    /** Come Python f"{x:.0f}": arrotonda al pari più vicino sui .5 esatti. */
    private fun pyRound0(x: Double): String =
        java.math.BigDecimal(x).setScale(0, java.math.RoundingMode.HALF_EVEN).toPlainString()
}
