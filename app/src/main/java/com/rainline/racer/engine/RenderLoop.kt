package com.rainline.racer.engine

import android.view.Choreographer

/** Calls back once per vsync with a clamped delta. Stops completely while the app is in the background. */
class RenderLoop(private val onFrame: (frameTimeNanos: Long, dt: Float) -> Unit) : Choreographer.FrameCallback {
    private val choreographer = Choreographer.getInstance()
    private val clock = FrameClock()
    private var running = false

    fun start() {
        if (running) return
        running = true
        clock.reset()
        choreographer.postFrameCallback(this)
    }

    fun stop() {
        running = false
        choreographer.removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        choreographer.postFrameCallback(this)
        onFrame(frameTimeNanos, clock.tick(frameTimeNanos))
    }
}
