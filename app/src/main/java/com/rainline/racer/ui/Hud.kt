package com.rainline.racer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Locale

internal fun formatScore(value: Int): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

/**
 * In-game HUD. The two halves of the screen steer; pedals sit under the thumbs at the bottom. Each
 * zone tracks its own pointer, so steering, braking and nitro work at the same time.
 */
@Composable
fun Hud(ui: UiState, controller: GameController) {
    Box(Modifier.fillMaxSize()) {
        // Scrims keep the numbers readable over bright signs and headlights.
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(170.dp)
                .background(Brush.verticalGradient(listOf(Palette.Ink.copy(alpha = 0.72f), Color.Transparent))),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(230.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink.copy(alpha = 0.78f)))),
        )
        SteeringZones(controller)

        Column(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(start = 20.dp, top = 10.dp)) {
            Text(formatScore(ui.score), style = Type.Display.copy(fontSize = 52.sp, lineHeight = 50.sp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoinIcon(Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text("${ui.coins}", style = Type.Action.copy(fontSize = 22.sp, color = Palette.Yellow))
            }
        }
        PauseButton(controller::pause, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp))

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Pedal("Brake", Palette.Danger, controller::holdBrake, Modifier.weight(1f, fill = false))
            Speedometer(ui)
            Pedal("Nitro", Palette.Flame, controller::holdNitro, Modifier.weight(1f, fill = false), enabled = ui.nitro > 0.12f || ui.boosting)
        }
    }
}

@Composable
private fun Speedometer(ui: UiState) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${ui.kmh}", style = Type.Display.copy(fontSize = 76.sp, lineHeight = 66.sp))
        Text("km/h", style = Type.Label)
        Spacer(Modifier.height(10.dp))
        val fill = ui.nitro
        val colour = if (ui.boosting) Palette.Paper else Palette.Flame
        Box(
            Modifier
                .size(width = 116.dp, height = 9.dp)
                .clip(Slant)
                .background(Palette.Paper.copy(alpha = 0.2f))
                .drawBehind { drawRect(colour, size = Size(size.width * fill, size.height)) }
                .semantics { contentDescription = "Nitro ${(fill * 100).toInt()} percent" },
        )
    }
}

/** Reports press and release for one pointer, independent of other touches. */
private fun Modifier.hold(onHold: (Boolean) -> Unit) = pointerInput(onHold) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onHold(true)
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
            }
        } finally {
            onHold(false)
        }
    }
}

@Composable
private fun Pedal(label: String, accent: Color, onHold: (Boolean) -> Unit, modifier: Modifier, enabled: Boolean = true) {
    var held by remember { mutableStateOf(false) }
    val press: (Boolean) -> Unit = remember(onHold) { { held = it; onHold(it) } }
    Box(
        modifier
            .widthIn(max = 104.dp)
            .fillMaxWidth()
            .height(88.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(Slant)
            .background(if (held) accent else Palette.Ink.copy(alpha = 0.62f))
            .drawBehind { drawRect(accent, topLeft = Offset(0f, size.height - 5.dp.toPx())) }
            .hold(press)
            .semantics {
                role = Role.Button
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Action.copy(color = if (held) Palette.Ink else Palette.Paper), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun BoxScope.SteeringZones(controller: GameController) {
    // The arrows explain the control at the start of a run and then get out of the way.
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(4500)
        hint = false
    }
    val visibility by animateFloatAsState(if (hint) 0.9f else 0f, tween(700), label = "hint")
    val dismiss: ((Boolean) -> Unit) -> (Boolean) -> Unit = { target ->
        { held ->
            if (held) hint = false
            target(held)
        }
    }
    val left = remember(controller) { dismiss(controller::holdLeft) }
    val right = remember(controller) { dismiss(controller::holdRight) }
    Row(Modifier.align(Alignment.Center).fillMaxSize().padding(top = 110.dp)) {
        SteeringZone("Steer left", pointsLeft = true, visibility, left, Modifier.weight(1f))
        SteeringZone("Steer right", pointsLeft = false, visibility, right, Modifier.weight(1f))
    }
}

@Composable
private fun SteeringZone(label: String, pointsLeft: Boolean, visibility: Float, onHold: (Boolean) -> Unit, modifier: Modifier) {
    Box(
        modifier.fillMaxHeight().hold(onHold).semantics {
            role = Role.Button
            contentDescription = label
        },
        contentAlignment = if (pointsLeft) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Canvas(Modifier.padding(26.dp).size(width = 26.dp, height = 52.dp).alpha(visibility)) {
            val tip = if (pointsLeft) 0f else size.width
            val tail = size.width - tip
            val arrow = Path().apply {
                moveTo(tail, 0f)
                lineTo(tip, size.height / 2f)
                lineTo(tail, size.height)
            }
            drawPath(arrow, Palette.Paper, style = Stroke(5.dp.toPx(), cap = StrokeCap.Square, join = StrokeJoin.Miter))
        }
    }
}

@Composable
private fun PauseButton(onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier.size(52.dp).clip(Slant).background(Palette.Ink.copy(alpha = 0.55f))
            .clickable(role = Role.Button, onClickLabel = "Pause", onClick = onClick)
            .semantics { contentDescription = "Pause" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val bar = Size(size.width * 0.3f, size.height)
            drawRect(Palette.Paper, size = bar)
            drawRect(Palette.Paper, topLeft = Offset(size.width - bar.width, 0f), size = bar)
        }
    }
}

@Composable
internal fun CoinIcon(modifier: Modifier) {
    Canvas(modifier) {
        drawCircle(Palette.Yellow)
        drawCircle(Palette.Ink.copy(alpha = 0.55f), radius = size.minDimension * 0.32f, style = Stroke(size.minDimension * 0.1f))
    }
}
