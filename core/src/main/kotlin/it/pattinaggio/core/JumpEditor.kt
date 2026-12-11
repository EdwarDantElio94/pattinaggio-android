package it.pattinaggio.core

/** Esito di una modifica ai salti: la nuova lista oppure il motivo del rifiuto. */
sealed class EditResult {
    data class Ok(val jumps: List<JumpMarker>) : EditResult()
    data class Rejected(val reason: String) : EditResult()
}

/**
 * Modifiche ai salti segnati a mano. Regole (come nell'app Windows): stacco
 * strettamente prima dell'atterraggio, i salti non si sovrappongono, la
 * lista è sempre ordinata per stacco. Uno stato non valido non si crea mai.
 */
object JumpEditor {

    /** Indice del salto che contiene il fotogramma (stacco e atterraggio inclusi), o -1. */
    fun indexAt(jumps: List<JumpMarker>, frame: Int): Int =
        jumps.indexOfFirst { frame >= it.takeoffFrame && frame <= it.landingFrame }

    private fun sorted(l: List<JumpMarker>) = l.sortedBy { it.takeoffFrame }

    private fun overlaps(others: List<JumpMarker>, takeoff: Int, landing: Int) =
        others.any { takeoff <= it.landingFrame && landing >= it.takeoffFrame }

    fun add(jumps: List<JumpMarker>, takeoff: Int, landing: Int, name: String = ""): EditResult {
        if (landing <= takeoff) return EditResult.Rejected("L'atterraggio deve venire dopo lo stacco.")
        if (overlaps(jumps, takeoff, landing)) return EditResult.Rejected("Si sovrappone a un altro salto.")
        return EditResult.Ok(sorted(jumps + JumpMarker(takeoff, landing, name)))
    }

    fun moveTakeoff(jumps: List<JumpMarker>, index: Int, frame: Int): EditResult {
        val j = jumps.getOrNull(index) ?: return EditResult.Rejected("Salto inesistente.")
        if (frame >= j.landingFrame) return EditResult.Rejected("Lo stacco deve venire prima dell'atterraggio.")
        val others = jumps.filterIndexed { i, _ -> i != index }
        if (overlaps(others, frame, j.landingFrame)) return EditResult.Rejected("Si sovrappone a un altro salto.")
        return EditResult.Ok(sorted(jumps.mapIndexed { i, x -> if (i == index) x.copy(takeoffFrame = frame) else x }))
    }

    fun moveLanding(jumps: List<JumpMarker>, index: Int, frame: Int): EditResult {
        val j = jumps.getOrNull(index) ?: return EditResult.Rejected("Salto inesistente.")
        if (frame <= j.takeoffFrame) return EditResult.Rejected("L'atterraggio deve venire dopo lo stacco.")
        val others = jumps.filterIndexed { i, _ -> i != index }
        if (overlaps(others, j.takeoffFrame, frame)) return EditResult.Rejected("Si sovrappone a un altro salto.")
        return EditResult.Ok(sorted(jumps.mapIndexed { i, x -> if (i == index) x.copy(landingFrame = frame) else x }))
    }

    fun remove(jumps: List<JumpMarker>, index: Int): EditResult =
        if (index !in jumps.indices) EditResult.Rejected("Salto inesistente.")
        else EditResult.Ok(jumps.filterIndexed { i, _ -> i != index })

    fun rename(jumps: List<JumpMarker>, index: Int, name: String): EditResult =
        if (index !in jumps.indices) EditResult.Rejected("Salto inesistente.")
        else EditResult.Ok(jumps.mapIndexed { i, x -> if (i == index) x.copy(name = name.trim()) else x })
}
