package com.magicalathlete.p2p.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Identidade visual inspirada diretamente no tabuleiro e nas cartas do jogo base.
object MagicalPalette {
    val Ink = Color(0xFF08090D)
    val Panel = Color(0xFF171923)
    val Paper = Color(0xFFFFF8E8)
    val Yellow = Color(0xFFFFBD29)
    val Blue = Color(0xFF3FA4FF)
    val Orange = Color(0xFFFE4702)
    val Green = Color(0xFF4EA040)
    val Pink = Color(0xFFFF70C5)
    val Purple = Color(0xFFB4419F)
    val White = Color(0xFFFFFFFF)
}

private val DarkColors = darkColorScheme(
    primary = MagicalPalette.Yellow,
    secondary = MagicalPalette.Blue,
    tertiary = MagicalPalette.Pink,
    background = MagicalPalette.Ink,
    surface = MagicalPalette.Panel,
    surfaceVariant = MagicalPalette.Paper,
    onPrimary = MagicalPalette.Ink,
    onSecondary = MagicalPalette.Ink,
    onBackground = MagicalPalette.White,
    onSurface = MagicalPalette.White,
    onSurfaceVariant = MagicalPalette.Ink
)

@Composable
fun MagicalAthleteP2PTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFFFACC15)): Color {
    return runCatching {
        val clean = hex.removePrefix("#")
        val value = clean.toLong(16)
        if (clean.length == 6) Color(0xFF000000 or value) else Color(value)
    }.getOrDefault(fallback)
}
