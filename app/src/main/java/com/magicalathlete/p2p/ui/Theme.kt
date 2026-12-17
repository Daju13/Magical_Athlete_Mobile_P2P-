package com.magicalathlete.p2p.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle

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


/**
 * Texto padrão do jogo com sombra de alto contraste:
 * texto claro recebe sombra escura; texto escuro recebe sombra clara.
 */
@Composable
fun MagicalText(
    text: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
    onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}
) {
    val effectiveColor = if (color == Color.Unspecified) LocalContentColor.current else color
    val shadowColor = if (effectiveColor.luminance() >= 0.5f) Color.Black else Color.White
    val contrastedStyle = style.copy(
        shadow = Shadow(
            color = shadowColor.copy(alpha = 0.92f),
            offset = Offset(1.1f, 1.1f),
            blurRadius = 1.35f
        )
    )
    androidx.compose.material3.Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = contrastedStyle
    )
}
