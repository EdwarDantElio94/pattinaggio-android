package it.pattinaggio.android

import android.graphics.Color

/** Scheletro Halpe-26: connessioni e colori per gruppo (stessi dell'app Windows). */
object Skeleton {
    const val DRAW_CONFIDENCE = 0.3

    val EDGES = listOf(
        "nose" to "left_eye", "nose" to "right_eye",
        "left_eye" to "left_ear", "right_eye" to "right_ear",
        "head" to "neck",
        "neck" to "left_shoulder", "neck" to "right_shoulder",
        "left_shoulder" to "right_shoulder",
        "neck" to "hip_center",
        "hip_center" to "left_hip", "hip_center" to "right_hip",
        "left_hip" to "right_hip",
        "left_shoulder" to "left_elbow", "left_elbow" to "left_wrist",
        "right_shoulder" to "right_elbow", "right_elbow" to "right_wrist",
        "left_hip" to "left_knee", "left_knee" to "left_ankle",
        "right_hip" to "right_knee", "right_knee" to "right_ankle",
        "left_ankle" to "left_heel", "left_ankle" to "left_big_toe",
        "left_big_toe" to "left_small_toe",
        "right_ankle" to "right_heel", "right_ankle" to "right_big_toe",
        "right_big_toe" to "right_small_toe",
    )

    private val GROUPS = mapOf(
        "head" to listOf("nose", "left_eye", "right_eye", "left_ear", "right_ear", "head", "neck"),
        "shoulders" to listOf("left_shoulder", "right_shoulder"),
        "elbows" to listOf("left_elbow", "right_elbow"),
        "wrists" to listOf("left_wrist", "right_wrist"),
        "hips" to listOf("left_hip", "right_hip", "hip_center"),
        "knees" to listOf("left_knee", "right_knee"),
        "ankles" to listOf("left_ankle", "right_ankle"),
        "feet" to listOf("left_big_toe", "right_big_toe", "left_small_toe", "right_small_toe", "left_heel", "right_heel"),
    )

    // Colori dell'app Windows (erano in BGR per OpenCV): qui in RGB.
    private val GROUP_COLORS = mapOf(
        "head" to Color.rgb(0, 200, 255),
        "shoulders" to Color.rgb(255, 165, 0),
        "elbows" to Color.rgb(255, 255, 0),
        "wrists" to Color.rgb(0, 255, 0),
        "hips" to Color.rgb(255, 0, 255),
        "knees" to Color.rgb(0, 0, 255),
        "ankles" to Color.rgb(255, 128, 0),
        "feet" to Color.rgb(255, 0, 128),
    )

    private val NAME_TO_COLOR: Map<String, Int> =
        GROUPS.flatMap { (g, names) -> names.map { it to GROUP_COLORS.getValue(g) } }.toMap()

    fun colorOf(name: String): Int = NAME_TO_COLOR[name] ?: Color.LTGRAY
}
