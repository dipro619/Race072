package com.rainline.racer.ui

import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.rainline.racer.world.Phase

/** The Filament surface with Compose on top. */
@Composable
fun GameScreen(controller: GameController) {
    val ui = controller.ui

    BackHandler(enabled = ui.phase == Phase.RUNNING) { controller.pause() }
    BackHandler(enabled = ui.phase == Phase.PAUSED || ui.gameOver) { controller.openMenu() }

    Box(Modifier.fillMaxSize()) {
        if (!ui.ready) {
            LoadingScreen(ui.failure)
            return@Box
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { SurfaceView(it).also(controller::attachSurface) },
            onRelease = { controller.detachSurface() },
        )
        AnimatedVisibility(ui.phase == Phase.MENU, enter = fadeIn(), exit = fadeOut()) {
            MainMenu(
                best = ui.best,
                quality = ui.quality,
                sound = ui.sound,
                onPlay = controller::play,
                onQuality = controller::chooseQuality,
                onSound = controller::toggleSound,
            )
        }
        AnimatedVisibility(ui.phase == Phase.RUNNING, enter = fadeIn(), exit = fadeOut()) {
            Hud(ui, controller)
        }
        AnimatedVisibility(ui.phase == Phase.PAUSED, enter = fadeIn(), exit = fadeOut()) {
            PauseOverlay(controller::resume, controller::play, controller::openMenu)
        }
        AnimatedVisibility(ui.gameOver, enter = fadeIn(), exit = fadeOut()) {
            GameOverOverlay(
                score = ui.score,
                coins = ui.coins,
                best = ui.best,
                newBest = ui.newBest,
                onRestart = controller::play,
                onMenu = controller::openMenu,
            )
        }
    }
}

/** Shared dimming behind overlays. */
internal fun Modifier.dimmed() = fillMaxSize().background(Palette.Ink.copy(alpha = 0.74f))
