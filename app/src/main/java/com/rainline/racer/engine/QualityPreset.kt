package com.rainline.racer.engine

/**
 * What each graphics preset switches on.
 *
 * @property maxScale upper bound for dynamic resolution, relative to the panel's native size
 * @property minScale how far dynamic resolution may drop to hold the frame rate
 * @property msaa samples per pixel; 1 turns multisampling off
 * @property reflectionScale size of the planar reflection relative to the screen, 0 disables the pass
 *   and the road falls back to the environment map plus analytic lamp streaks
 * @property lampLights street lamps that are real spot lights (the rest are shaded analytically)
 */
enum class QualityPreset(
    val label: String,
    val minScale: Float,
    val maxScale: Float,
    val msaa: Int,
    val bloom: Boolean,
    val reflectionScale: Float,
    val ripples: Float,
    val rainStreaks: Int,
    val lampLights: Int,
) {
    LOW("Low", 0.40f, 0.60f, 1, false, 0f, 0f, 500, 0),
    MEDIUM("Medium", 0.50f, 0.80f, 1, true, 0.35f, 0f, 900, 2),
    HIGH("High", 0.60f, 1.00f, 4, true, 0.50f, 1f, 1500, 4),
    ;

    companion object {
        fun from(name: String?): QualityPreset = entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}
