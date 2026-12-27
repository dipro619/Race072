package com.rainline.racer.engine

/** Turns vsync timestamps into a clamped delta, so a hitch or a resume never teleports the car. */
class FrameClock {
    private var last = 0L

    fun reset() {
        last = 0L
    }

    fun tick(frameTimeNanos: Long): Float {
        val delta = if (last == 0L) 0f else (frameTimeNanos - last) / 1_000_000_000f
        last = frameTimeNanos
        return delta.coerceIn(0f, MAX_DELTA)
    }

    companion object {
        const val MAX_DELTA = 1f / 15f
    }
}
