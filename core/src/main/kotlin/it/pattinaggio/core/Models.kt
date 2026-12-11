package it.pattinaggio.core

/** Un punto del corpo (Halpe-26). Coordinate in pixel del video. */
data class Keypoint(val name: String, val x: Double, val y: Double, val confidence: Double)

/** Un fotogramma del .skproj. Solo i campi che servono ai calcoli. */
data class FrameRecord(
    val frameNumber: Int,
    val trackingState: String,
    val interpolated: Boolean,
    /** Keypoint grezzi. */
    val keypoints: List<Keypoint>,
    /** Keypoint lisciati (derived.smoothed_keypoints), vuoti se assenti. */
    val smoothed: List<Keypoint>,
    val timestampMs: Double = 0.0,
    val fps: Double = 0.0,
    /** (x1, y1, x2, y2) */
    val bbox: List<Double> = emptyList(),
    val trackingSwitch: Boolean = false,
) {
    /** Come il Python: i lisciati se ci sono, altrimenti i grezzi. */
    val effectiveKeypoints: List<Keypoint> get() = smoothed.ifEmpty { keypoints }
}

data class ProjectInfo(
    val schemaVersion: Int?,
    val videoName: String?,
    val createdAt: String?,
)

data class Manifest(
    val schemaVersion: Int?,
    val fps: Double,
    val width: Int,
    val height: Int,
    val nFrames: Int,
)

/** Salto segnato a mano: due numeri di frame e un nome. */
data class JumpMarker(val takeoffFrame: Int, val landingFrame: Int, val name: String = "") {
    fun displayName(index: Int): String = name.trim().ifEmpty { "Salto $index" }
}

class Project(
    val info: ProjectInfo,
    val manifest: Manifest,
    val frames: List<FrameRecord>,
    val jumps: List<JumpMarker>,
    /** config.json grezzo (può non esserci); i campi sconosciuti si ignorano. */
    val configJson: String?,
    /** Tutti i file dello zip così come letti: servono per riscrivere il progetto senza perdere nulla. */
    val entries: Map<String, ByteArray> = emptyMap(),
) {
    val fps: Double get() = manifest.fps
    val byFrame: Map<Int, FrameRecord> by lazy { frames.associateBy { it.frameNumber } }
}
