package it.pattinaggio.core

/** I 26 punti Halpe-26 nell'ordine in cui li produce RTMPose. */
object Halpe26 {
    val NAMES = listOf(
        "nose", "left_eye", "right_eye", "left_ear", "right_ear",
        "left_shoulder", "right_shoulder", "left_elbow", "right_elbow",
        "left_wrist", "right_wrist", "left_hip", "right_hip",
        "left_knee", "right_knee", "left_ankle", "right_ankle",
        "head", "neck", "hip_center",
        "left_big_toe", "right_big_toe", "left_small_toe", "right_small_toe",
        "left_heel", "right_heel",
    )
    const val COUNT = 26
}
