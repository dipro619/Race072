package com.rainline.racer.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rainline.racer.audio.GameAudio
import com.rainline.racer.engine.GameTextures
import com.rainline.racer.engine.QualityPreset
import com.rainline.racer.engine.RenderLoop
import com.rainline.racer.engine.SceneRenderer
import com.rainline.racer.storage.GamePreferences
import com.rainline.racer.world.DriverInput
import com.rainline.racer.world.GameWorld
import com.rainline.racer.world.Phase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Everything Compose reads. Values only change when the rounded number changes, which keeps recomposition small. */
@Stable
class UiState {
    var ready by mutableStateOf(false)
        internal set
    var failure by mutableStateOf<String?>(null)
        internal set
    var phase by mutableStateOf(Phase.MENU)
        internal set
    var kmh by mutableIntStateOf(0)
        internal set
    var score by mutableIntStateOf(0)
        internal set
    var coins by mutableIntStateOf(0)
        internal set
    var nitro by mutableFloatStateOf(1f)
        internal set
    var boosting by mutableStateOf(false)
        internal set
    var gameOver by mutableStateOf(false)
        internal set
    var best by mutableIntStateOf(0)
        internal set
    var newBest by mutableStateOf(false)
        internal set
    var quality by mutableStateOf(QualityPreset.MEDIUM)
        internal set
    var sound by mutableStateOf(true)
        internal set
}

/** Connects the simulation, renderer, audio, storage and UI. Lives as long as the activity. */
class GameController(private val context: Context, scope: CoroutineScope) {
    val ui = UiState()

    private val input = DriverInput()
    private val preferences = GamePreferences(context)
    private val audio = GameAudio()
    private val world = GameWorld(seed = System.nanoTime().toInt())
    private val loop = RenderLoop(::frame)
    private var renderer: SceneRenderer? = null
    private var resumed = false
    private var leftHeld = false
    private var rightHeld = false

    init {
        ui.quality = preferences.quality
        ui.sound = preferences.sound
        ui.best = preferences.bestScore
        scope.launch {
            try {
                val started = SystemClock.elapsedRealtime()
                val textures = GameTextures.generate()
                val generated = SystemClock.elapsedRealtime()
                renderer = SceneRenderer(context, textures).also { it.setQuality(ui.quality) }
                Log.i("Rainline", "textures ${generated - started} ms, scene ${SystemClock.elapsedRealtime() - generated} ms")
                ui.ready = true
                if (resumed) begin()
            } catch (e: RuntimeException) {
                Log.e("Rainline", "could not start the renderer", e)
                ui.failure = "This device could not start the 3D engine. OpenGL ES 3.0 is required."
            }
        }
    }

    // ---------------------------------------------------------------------------------- lifecycle ---

    fun onResume() {
        resumed = true
        if (ui.ready) begin()
    }

    /** Frames and sound start together, once there is a scene to show. */
    private fun begin() {
        loop.start()
        if (ui.sound) audio.start()
    }

    fun onPause() {
        resumed = false
        pause()
        loop.stop()
        audio.stop()
    }

    fun onDestroy() {
        loop.stop()
        audio.stop()
        renderer?.destroy()
        renderer = null
    }

    fun attachSurface(view: SurfaceView) {
        renderer?.attach(view)
    }

    fun detachSurface() {
        renderer?.detach()
    }

    // ------------------------------------------------------------------------------------- actions ---

    fun play() {
        releasePedals()
        ui.newBest = false
        world.start()
        publish()
    }

    fun pause() {
        releasePedals()
        world.pause()
        publish()
    }

    fun resume() {
        world.resume()
        publish()
    }

    fun openMenu() {
        releasePedals()
        world.toMenu()
        publish()
    }

    fun chooseQuality(preset: QualityPreset) {
        ui.quality = preset
        preferences.quality = preset
        renderer?.setQuality(preset)
    }

    fun toggleSound() {
        ui.sound = !ui.sound
        preferences.sound = ui.sound
        if (ui.sound) audio.start() else audio.stop()
    }

    fun holdLeft(held: Boolean) {
        leftHeld = held
        steer()
    }

    fun holdRight(held: Boolean) {
        rightHeld = held
        steer()
    }

    fun holdBrake(held: Boolean) {
        input.brake = held
    }

    fun holdNitro(held: Boolean) {
        input.nitro = held
    }

    private fun steer() {
        input.steer = (if (rightHeld) 1f else 0f) - (if (leftHeld) 1f else 0f)
    }

    private fun releasePedals() {
        leftHeld = false
        rightHeld = false
        input.release()
    }

    // --------------------------------------------------------------------------------------- frame ---

    private fun frame(frameTimeNanos: Long, dt: Float) {
        val scene = renderer ?: return
        world.update(dt, input)

        if (world.coinsThisFrame > 0) audio.coin()
        if (world.crashedThisFrame) {
            scene.jolt()
            audio.crash()
            ui.newBest = preferences.submitScore(world.score)
            ui.best = preferences.bestScore
        }
        val car = world.player
        audio.drive(
            speed = car.speed,
            load = if (car.brake > 0.3f) 0f else 0.55f + 0.45f * car.boost,
            boost = car.boost,
            level = when (world.phase) {
                Phase.RUNNING -> 1f
                Phase.MENU -> 0.35f
                Phase.CRASHED -> 0.25f
                Phase.PAUSED -> 0f
            },
        )
        scene.render(world, frameTimeNanos, if (world.phase == Phase.PAUSED) 0f else dt)
        publish()
    }

    private fun publish() {
        val car = world.player
        ui.phase = world.phase
        ui.kmh = car.kmh.roundToInt()
        ui.score = world.score
        ui.coins = world.coinCount
        ui.nitro = (car.nitro * 100f).roundToInt() / 100f
        ui.boosting = car.boosting
        // Let the crash play out before covering it.
        ui.gameOver = world.phase == Phase.CRASHED && car.crashTime > 1.1f
    }
}
