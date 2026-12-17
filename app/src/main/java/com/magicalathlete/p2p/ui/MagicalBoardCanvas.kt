package com.magicalathlete.p2p.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.magicalathlete.p2p.model.PublicPlayerInfo
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val SVG_WIDTH = 1852f
private const val SVG_HEIGHT = 566f

@Composable
internal fun MagicalBoardCanvas(
    modifier: Modifier,
    boardImage: ImageBitmap?,
    players: List<PublicPlayerInfo>,
    animatedPositions: Map<String, Float>,
    portraits: Map<String, ImageBitmap>,
    currentTurnPlayerId: String?,
    displayedDie: Int,
    isDieRolling: Boolean,
    dieRotation: Float
) {
    Canvas(modifier) {
        drawRect(Color(0xFF171D20))
        val scale = min(size.width / SVG_WIDTH, size.height / SVG_HEIGHT)
        val boardWidth = SVG_WIDTH * scale
        val boardHeight = SVG_HEIGHT * scale
        val originX = (size.width - boardWidth) / 2f
        val originY = (size.height - boardHeight) / 2f

        fun point(x: Float, y: Float) = Offset(originX + x * scale, originY + y * scale)

        if (boardImage != null) {
            drawImage(
                image = boardImage,
                dstOffset = IntOffset(originX.roundToInt(), originY.roundToInt()),
                dstSize = IntSize(boardWidth.roundToInt(), boardHeight.roundToInt())
            )
        }

        // Posição 0 é o START; as casas seguintes seguem o percurso do SVG:
        // 12 no topo, 2 na lateral direita, 15 na base e 1 na lateral esquerda.
        val track = buildList {
            add(point(205f, 102f))
            for (i in 0 until 12) add(point(456.5f + i * 117.55f, 102.5f))
            add(point(1749.5f, 222f))
            add(point(1749.5f, 344f))
            for (i in 0 until 15) add(point(1749.5f - i * 117.5f, 464f))
            add(point(104.5f, 303f))
        }

        val activePlayers = players.filter { it.activeRunner != null && !it.eliminated }
        val grouped = activePlayers.groupBy {
            (animatedPositions[it.id] ?: it.position.toFloat()).roundToInt().coerceIn(0, 30)
        }
        grouped.forEach { (_, playersOnTile) ->
            playersOnTile.forEachIndexed { stackIndex, player ->
                val position = (animatedPositions[player.id] ?: player.position.toFloat()).coerceIn(0f, 30f)
                val low = position.toInt()
                val high = (low + 1).coerceAtMost(30)
                val fraction = position - low
                val a = track[low]
                val b = track[high]
                val base = Offset(
                    a.x + (b.x - a.x) * fraction,
                    a.y + (b.y - a.y) * fraction
                )
                val spread = if (playersOnTile.size > 1) 17f * scale else 0f
                val angle = stackIndex * 1.7f
                val center = Offset(
                    base.x + cos(angle) * spread,
                    base.y + sin(angle) * spread
                )
                val runner = player.activeRunner ?: return@forEachIndexed
                val frameSize = 82f * scale
                val frameTopLeft = Offset(center.x - frameSize / 2f, center.y - frameSize / 2f)
                drawRoundRect(
                    Color(0xFF111820),
                    topLeft = Offset(frameTopLeft.x - 2f * scale, frameTopLeft.y - 2f * scale),
                    size = Size(frameSize + 4f * scale, frameSize + 4f * scale),
                    cornerRadius = CornerRadius(frameSize * 0.2f)
                )
                val portrait = portraits[runner.id]
                if (portrait != null) {
                    drawImage(
                        image = portrait,
                        dstOffset = IntOffset(
                            (frameTopLeft.x + frameSize * 0.09f).roundToInt(),
                            (frameTopLeft.y + frameSize * 0.09f).roundToInt()
                        ),
                        dstSize = IntSize((frameSize * 0.82f).roundToInt(), (frameSize * 0.82f).roundToInt())
                    )
                } else {
                    drawCircle(Color.White, frameSize * 0.35f, center)
                }
                val accent = parseHexColor(runner.color)
                drawRoundRect(
                    accent,
                    topLeft = frameTopLeft,
                    size = Size(frameSize, frameSize),
                    cornerRadius = CornerRadius(frameSize * 0.2f),
                    style = Stroke(3f * scale)
                )
                if (player.id == currentTurnPlayerId) {
                    drawRoundRect(
                        Color(0xFFFFD54F),
                        topLeft = Offset(frameTopLeft.x - 4f * scale, frameTopLeft.y - 4f * scale),
                        size = Size(frameSize + 8f * scale, frameSize + 8f * scale),
                        cornerRadius = CornerRadius(frameSize * 0.24f),
                        style = Stroke(3f * scale)
                    )
                }
            }
        }

        if (displayedDie in 1..6) {
            val dieSize = min(boardWidth, boardHeight) * 0.20f
            val center = point(926f, 283f)
            rotate(if (isDieRolling) dieRotation else 0f, pivot = center) {
                drawBoardDie(center, dieSize, displayedDie, isDieRolling)
            }
        }
    }
}

private fun DrawScope.drawBoardDie(center: Offset, size: Float, value: Int, rolling: Boolean) {
    val half = size / 2f
    val topLeft = Offset(center.x - half, center.y - half)
    drawRoundRect(
        Color.Black.copy(alpha = 0.45f),
        Offset(topLeft.x + 6f, topLeft.y + 8f),
        Size(size, size),
        CornerRadius(size * 0.2f)
    )
    drawRoundRect(
        if (rolling) Color(0xFFFEF3C7) else Color.White,
        topLeft, Size(size, size), CornerRadius(size * 0.2f)
    )
    drawRoundRect(
        Color(0xFFF59E0B),
        topLeft, Size(size, size), CornerRadius(size * 0.2f), style = Stroke(4f)
    )
    val d = size * 0.26f
    val pip = size * 0.085f
    val offsets = when (value) {
        1 -> listOf(Offset(0f, 0f))
        2 -> listOf(Offset(-d, -d), Offset(d, d))
        3 -> listOf(Offset(-d, -d), Offset(0f, 0f), Offset(d, d))
        4 -> listOf(Offset(-d, -d), Offset(d, -d), Offset(-d, d), Offset(d, d))
        5 -> listOf(Offset(-d, -d), Offset(d, -d), Offset(0f, 0f), Offset(-d, d), Offset(d, d))
        else -> listOf(Offset(-d, -d), Offset(d, -d), Offset(-d, 0f), Offset(d, 0f), Offset(-d, d), Offset(d, d))
    }
    offsets.forEach {
        drawCircle(
            if (value == 1 || value == 6) Color(0xFFDC2626) else Color(0xFF0F172A),
            pip,
            Offset(center.x + it.x, center.y + it.y)
        )
    }
}
