package it.pattinaggio.core

/** Riepilogo di un angolo durante un salto (gradi). Null dove non calcolabile. */
data class AngleStat(
    val name: String,
    val atTakeoff: Double?,
    val atLanding: Double?,
    val min: Double?,
    val minFrame: Int?,
    val max: Double?,
    val maxFrame: Int?,
)

object JumpStats {
    /**
     * `series`: Angles.series(frames), indicizzata come `frames`.
     * Minimo e massimo sono presi sul volo (stacco e atterraggio compresi).
     */
    fun compute(series: Map<String, DoubleArray>, frames: List<FrameRecord>, jump: JumpMarker): List<AngleStat> {
        val idx = frames.indices.filter { frames[it].frameNumber in jump.takeoffFrame..jump.landingFrame }
        fun at(values: DoubleArray, frame: Int): Double? {
            val i = frames.indexOfFirst { it.frameNumber == frame }
            return if (i >= 0 && !values[i].isNaN()) values[i] else null
        }
        return Angles.ALL_NAMES.map { n ->
            val v = series.getValue(n)
            val ok = idx.filter { !v[it].isNaN() }
            val mn = ok.minByOrNull { v[it] }
            val mx = ok.maxByOrNull { v[it] }
            AngleStat(
                n, at(v, jump.takeoffFrame), at(v, jump.landingFrame),
                mn?.let { v[it] }, mn?.let { frames[it].frameNumber },
                mx?.let { v[it] }, mx?.let { frames[it].frameNumber },
            )
        }
    }
}
