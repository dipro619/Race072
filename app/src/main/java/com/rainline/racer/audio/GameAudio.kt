package com.rainline.racer.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * All sound is synthesised sample by sample into one [AudioTrack]: engine, rain, tyre roar, nitro,
 * coins and crashes. There are no audio files.
 *
 * The game thread only writes the volatile targets below; the audio thread smooths them.
 */
class GameAudio {
    @Volatile private var speed = 0f
    @Volatile private var load = 0f
    @Volatile private var boost = 0f
    @Volatile private var engineLevel = 0f

    private val coinRequests = AtomicInteger()
    private val crashRequests = AtomicInteger()

    @Volatile private var running = false
    private var worker: Thread? = null

    /** `level` fades the engine without touching rain; `load` is 0 off throttle .. 1 full throttle. */
    fun drive(speed: Float, load: Float, boost: Float, level: Float) {
        this.speed = speed
        this.load = load
        this.boost = boost
        engineLevel = level
    }

    fun coin() {
        coinRequests.incrementAndGet()
    }

    fun crash() {
        crashRequests.incrementAndGet()
    }

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "rainline-audio") { render() }
    }

    fun stop() {
        running = false
        worker?.join(500)
        worker = null
    }

    private fun render() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minimum = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(max(minimum, BLOCK * 4))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            if (track.state != AudioTrack.STATE_INITIALIZED) return
            val synth = Synth()
            val block = ShortArray(BLOCK)
            track.play()
            while (running) {
                synth.fill(block)
                if (track.write(block, 0, block.size) < 0) break
            }
            track.pause()
            track.flush()
        } finally {
            track.release()
        }
    }

    private inner class Synth {
        private var phase = 0f
        private var pitch = 40f
        private var level = 0f
        private var throttle = 0f
        private var nitro = 0f
        private var road = 0f
        private var noiseState = 0x1234567
        private var low = 0f
        private var rainLow = 0f
        private var hiss = 0f
        private var coinTime = 10f
        private var crashTime = 10f

        private fun noise(): Float {
            noiseState = noiseState * 1664525 + 1013904223
            return (noiseState shr 8) / 8388608f
        }

        fun fill(out: ShortArray) {
            if (coinRequests.getAndSet(0) > 0) coinTime = 0f
            if (crashRequests.getAndSet(0) > 0) crashTime = 0f

            // Six gears: revs climb inside each gear and drop on the shift.
            val v = speed.coerceIn(0f, 75f)
            var gear = 0
            while (gear < GEARS.size - 2 && v > GEARS[gear + 1]) gear++
            val inGear = ((v - GEARS[gear]) / (GEARS[gear + 1] - GEARS[gear])).coerceIn(0f, 1f)
            val revs = (if (gear == 0) 0.25f else 0.52f) + inGear * (if (gear == 0) 0.75f else 0.48f)
            val targetPitch = 34f + revs * 104f + boost * 12f

            for (i in out.indices) {
                pitch += (targetPitch - pitch) * 0.0006f
                level += (engineLevel - level) * 0.0004f
                throttle += (load - throttle) * 0.0008f
                nitro += (boost - nitro) * 0.0010f
                road += (v / 61f - road) * 0.0005f

                // Engine: firing harmonics plus a half-order rumble, pushed into soft clipping.
                phase += pitch / RATE
                if (phase >= 2f) phase -= 2f
                val p = phase
                var engine = 0.55f * wave(p * 0.5f) + wave(p) + 0.62f * wave(2f * p + 0.064f) +
                    0.48f * wave(3f * p + 0.175f) + (0.22f + 0.2f * throttle) * wave(4.5f * p) +
                    0.16f * throttle * wave(6f * p + 0.111f)
                engine = clip(engine * (0.7f + 0.9f * throttle)) * (0.10f + 0.10f * throttle) * level

                val white = noise()
                low += (white - low) * 0.045f
                rainLow += (white - rainLow) * 0.35f
                hiss += (white - hiss) * (0.12f + 0.25f * nitro)
                val rain = (white - rainLow) * 0.035f
                val tyres = low * 0.34f * road * level
                val jet = (hiss - low) * 0.55f * nitro * level

                var mix = engine + rain + tyres + jet

                if (coinTime < 0.4f) {
                    val f = if (coinTime < 0.07f) 988f else 1319f
                    mix += wave(coinTime * f) * 0.16f * exp(-coinTime * 9f)
                    mix += wave(coinTime * f * 2f) * 0.05f * exp(-coinTime * 14f)
                    coinTime += 1f / RATE
                }
                if (crashTime < 1.6f) {
                    val t = crashTime
                    val thump = wave(62f * t - 14f * t * t) * exp(-t * 6f) * 0.7f
                    val crunch = (hiss * 1.6f + white * 0.35f) * exp(-t * 5.5f) * 0.75f
                    val metal = (wave(t * 523f) + wave(t * 811f) + wave(t * 1247f)) * exp(-t * 9f) * 0.09f
                    val glass = white * exp(-(t - 0.18f).pow(2) * 90f) * 0.18f
                    mix += thump + crunch + metal + glass
                    crashTime += 1f / RATE
                }
                out[i] = (clip(mix * 1.25f) * 30000f).toInt().toShort()
            }
        }
    }

    private companion object {
        const val RATE = 44100
        const val BLOCK = 512

        private const val TABLE_SIZE = 2048
        private val SINE = FloatArray(TABLE_SIZE) { sin(2.0 * PI * it / TABLE_SIZE).toFloat() }

        /** Sine by table lookup; `turns` is the phase in whole cycles and must not be negative. */
        fun wave(turns: Float): Float = SINE[(turns * TABLE_SIZE).toInt() and (TABLE_SIZE - 1)]

        /** Cheap tanh: same shape, no transcendental call. */
        fun clip(x: Float): Float {
            val v = x.coerceIn(-3f, 3f)
            return v * (27f + v * v) / (27f + 9f * v * v)
        }

        /** Upper speed of each gear in m/s. */
        val GEARS = floatArrayOf(0f, 16f, 27f, 38f, 49f, 60f, 74f)
    }
}
