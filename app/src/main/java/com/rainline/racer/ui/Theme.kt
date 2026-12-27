package com.rainline.racer.ui

import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.rainline.racer.R

object Palette {
    val Ink = Color(0xFF07090C)
    val Yellow = Color(0xFFFFC21A)
    val Paper = Color(0xFFF3F5F4)
    val Mist = Color(0xFFB4C0C4)
    val Flame = Color(0xFF74CBFF)
    val Danger = Color(0xFFFF5436)
}

private val Barlow = FontFamily(
    Font(R.font.barlow_condensed_medium, FontWeight.Medium),
    Font(R.font.barlow_condensed_semi_bold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold_italic, FontWeight.Bold, FontStyle.Italic),
)

object Type {
    /** Numbers and the wordmark. Tabular figures stop the speed read-out from jittering. */
    val Display = TextStyle(
        fontFamily = Barlow,
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Italic,
        fontFeatureSettings = "tnum",
        color = Palette.Paper,
    )
    val Action = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, color = Palette.Paper)
    val Label = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 18.sp, color = Palette.Mist)
}

/** Parallelogram with the same slant as the race number. */
val Slant = GenericShape { size, _ ->
    val lean = size.height * 0.18f
    moveTo(lean, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width - lean, size.height)
    lineTo(0f, size.height)
    close()
}

@Composable
fun RainlineTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Yellow,
            onPrimary = Palette.Ink,
            background = Palette.Ink,
            onBackground = Palette.Paper,
            surface = Palette.Ink,
            onSurface = Palette.Paper,
        ),
        content = content,
    )
}
