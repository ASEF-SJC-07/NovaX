package app.novax.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF080B14)
val Violet = Color(0xFF7C5CFF)
val Cyan = Color(0xFF22D3EE)
val Mint = Color(0xFF34D399)
val Amber = Color(0xFFFBBF24)
val Rose = Color(0xFFFB7185)
val TextHi = Color(0xFFF1F5FF)
val TextLo = Color(0xFF8B93AD)
val Accent = Brush.linearGradient(listOf(Violet, Cyan))

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Violet, secondary = Cyan, background = Bg, surface = Color(0xFF111626),
            onSurface = TextHi, onBackground = TextHi, onPrimary = Color.White,
            surfaceVariant = Color(0xFF1A2036), onSurfaceVariant = TextLo,
        ),
        typography = Typography(),
        content = content,
    )
}

@Composable
fun NovaBackground(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .drawBehind {
                drawRect(Brush.radialGradient(
                    colors = listOf(Violet.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(size.width * 0.1f, size.height * 0.02f), radius = size.width * 1.0f))
                drawRect(Brush.radialGradient(
                    colors = listOf(Cyan.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.95f, size.height * 0.55f), radius = size.width * 0.9f))
            },
        content = content,
    )
}
