package com.rainline.racer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.rainline.racer.engine.QualityPreset

@Composable
private fun Wordmark() {
    // Sized from the screen width, not the font scale, so it always stays on one line.
    BoxWithConstraints {
        val size = with(LocalDensity.current) { min(78.dp, maxWidth * 0.26f).toSp() }
        Column {
            Text("Rainline", style = Type.Display.copy(fontSize = size, lineHeight = size * 0.88f), maxLines = 1, softWrap = false)
            Box(Modifier.clip(Slant).background(Palette.Yellow).padding(horizontal = 20.dp)) {
                Text("07", style = Type.Display.copy(fontSize = size * 0.74f, lineHeight = size * 0.74f, color = Palette.Ink))
            }
        }
    }
}

@Composable
fun LoadingScreen(failure: String?) {
    Column(
        Modifier.fillMaxSize().background(Palette.Ink).safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Wordmark()
        if (failure != null) {
            Text(failure, style = Type.Label.copy(color = Palette.Paper))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), color = Palette.Yellow, strokeWidth = 3.dp)
                Spacer(Modifier.width(14.dp))
                Text("Building the city", style = Type.Label)
            }
        }
    }
}

@Composable
fun MainMenu(
    best: Int,
    quality: QualityPreset,
    sound: Boolean,
    onPlay: () -> Unit,
    onQuality: (QualityPreset) -> Unit,
    onSound: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(300.dp)
                .background(Brush.verticalGradient(listOf(Palette.Ink.copy(alpha = 0.85f), Color.Transparent))),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(380.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink.copy(alpha = 0.94f)))),
        )
        Column(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Wordmark()
            if (best > 0) {
                Spacer(Modifier.height(14.dp))
                Text("Best ${formatScore(best)}", style = Type.Action)
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxWidth().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Graphics", style = Type.Label, modifier = Modifier.width(76.dp))
                Row(Modifier.weight(1f).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (preset in QualityPreset.entries) {
                        Choice(preset.label, selected = preset == quality, Modifier.weight(1f)) { onQuality(preset) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sound", style = Type.Label, modifier = Modifier.width(76.dp))
                Box(
                    Modifier.heightIn(min = 48.dp).clip(Slant)
                        .background(if (sound) Palette.Paper else Palette.Paper.copy(alpha = 0.14f))
                        .toggleable(sound, role = Role.Switch) { onSound() }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (sound) "On" else "Off", style = Type.Action.copy(fontSize = 20.sp, color = if (sound) Palette.Ink else Palette.Paper))
                }
            }
            PrimaryButton("Play", onPlay)
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 48.dp).clip(Slant)
            .background(if (selected) Palette.Paper else Palette.Paper.copy(alpha = 0.14f))
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Action.copy(fontSize = 20.sp, color = if (selected) Palette.Ink else Palette.Paper), maxLines = 1)
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(68.dp).clip(Slant).background(Palette.Yellow)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Display.copy(fontSize = 34.sp, color = Palette.Ink))
    }
}

@Composable
private fun SecondaryButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(Slant).background(Palette.Paper.copy(alpha = 0.14f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Action)
    }
}

@Composable
private fun Overlay(content: @Composable () -> Unit) {
    Box(Modifier.dimmed(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().safeDrawingPadding().padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
fun PauseOverlay(onResume: () -> Unit, onRestart: () -> Unit, onMenu: () -> Unit) {
    Overlay {
        Text("Paused", style = Type.Display.copy(fontSize = 60.sp, lineHeight = 60.sp))
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Resume", onResume)
        SecondaryButton("Restart", onRestart)
        SecondaryButton("Main menu", onMenu)
    }
}

@Composable
fun GameOverOverlay(score: Int, coins: Int, best: Int, newBest: Boolean, onRestart: () -> Unit, onMenu: () -> Unit) {
    Overlay {
        Text(if (newBest) "New best" else "Wrecked", style = Type.Action.copy(fontSize = 28.sp, color = if (newBest) Palette.Yellow else Palette.Mist))
        Text(formatScore(score), style = Type.Display.copy(fontSize = 92.sp, lineHeight = 84.sp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoinIcon(Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("$coins", style = Type.Action)
            Spacer(Modifier.width(28.dp))
            Text("Best ${formatScore(best)}", style = Type.Action)
        }
        Spacer(Modifier.height(18.dp))
        PrimaryButton("Restart", onRestart)
        SecondaryButton("Main menu", onMenu)
    }
}
