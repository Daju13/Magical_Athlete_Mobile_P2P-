package com.magicalathlete.p2p.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicalathlete.p2p.model.BoardAnimationEvent
import com.magicalathlete.p2p.model.PublicGameState
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Overlay exibido automaticamente em TODOS os celulares quando há rolagem de dado
 * ou movimentação no tabuleiro (ou manualmente pelo botão "Pista").
 * Renderiza a pista Mild Mile em C invertido (30 casas) nativamente via Canvas.
 */
@Composable
fun MildMileBoardOverlay(
    publicState: PublicGameState,
    animationEvent: BoardAnimationEvent?,
    isManualView: Boolean,
    onAnimationFinished: () -> Unit,
    onCloseManual: () -> Unit
) {
    val context = LocalContext.current

    // Carrega os PNGs dos corredores de assets/runners/<id>.png (com cache)
    val runnerBitmaps = remember(publicState.players.map { it.activeRunner?.id }) {
        val map = mutableMapOf<String, ImageBitmap>()
        publicState.players.forEach { p ->
            val id = p.activeRunner?.id ?: return@forEach
            if (!map.containsKey(id)) {
                runCatching {
                    context.assets.open("runners/$id.png").use { stream ->
                        BitmapFactory.decodeStream(stream)?.asImageBitmap()?.let { bmp ->
                            map[id] = bmp
                        }
                    }
                }
            }
        }
        map
    }

    // Estado animado das posições (float para interpolação suave casa a casa)
    val animatedPositions = remember { mutableStateMapOf<String, Float>() }
    var displayedDie by remember { mutableStateOf<Int?>(null) }
    var isDieRolling by remember { mutableStateOf(false) }

    // Inicializa posições atuais se não houver animação em andamento
    LaunchedEffect(publicState.players, animationEvent?.seqId) {
        if (animationEvent == null) {
            publicState.players.forEach { p ->
                animatedPositions[p.id] = p.position.toFloat()
            }
            displayedDie = null
            isDieRolling = false
            return@LaunchedEffect
        }

        // 1. Posiciona todos no ponto inicial antes do movimento
        animationEvent.fromPositions.forEach { (id, pos) ->
            animatedPositions[id] = pos.toFloat()
        }

        // 2. Animação do dado girando na tela de todos os celulares
        if (animationEvent.dieValue != null) {
            isDieRolling = true
            repeat(9) {
                displayedDie = Random.nextInt(1, 7)
                delay(70)
            }
            displayedDie = animationEvent.dieValue
            isDieRolling = false
            delay(350)
        } else {
            displayedDie = null
            isDieRolling = false
        }

        // 3. Caminhada passo a passo de cada peão que mudou de casa
        val maxDelta = animationEvent.toPositions.maxOfOrNull { (id, target) ->
            val start = animationEvent.fromPositions[id] ?: target
            abs(target - start)
        } ?: 0

        if (maxDelta > 0) {
            val steps = maxDelta.coerceAtMost(12)
            for (step in 1..steps) {
                val fraction = step.toFloat() / steps.toFloat()
                animationEvent.toPositions.forEach { (id, target) ->
                    val start = (animationEvent.fromPositions[id] ?: target).toFloat()
                    animatedPositions[id] = start + (target - start) * fraction
                }
                delay(150)
            }
        }

        // Garante posição final exata
        animationEvent.toPositions.forEach { (id, target) ->
            animatedPositions[id] = target.toFloat()
        }

        // 4. Pausa breve para leitura do resultado/poder e libera o próximo turno
        delay(850)
        onAnimationFinished()
    }

    val dieRotation by rememberInfiniteTransition(label = "dieSpin").animateFloat(
        initialValue = -18f,
        targetValue = 18f,
        animationSpec = infiniteRepeatable(
            animation = tween(110, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dieAngle"
    )

    Surface(
        color = Color(0xF2090D16),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Cabeçalho do Tabuleiro
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "PISTA MILD MILE • CORRIDA ${publicState.raceNumber}/${publicState.maxRaces}",
                        color = Color(0xFFF59E0B),
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp
                    )
                    Text(
                        text = animationEvent?.headline
                            ?: publicState.logs.firstOrNull()
                            ?: "Acompanhe as posições na pista",
                        color = Color(0xFFE2E8F0),
                        fontSize = 12.sp,
                        maxLines = 2
                    )
                }
                if (isManualView) {
                    Button(
                        onClick = onCloseManual,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                    ) {
                        Text("Fechar", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Canvas Nativo da Pista Mild Mile (C invertido com 30 casas + Dado 3D no centro)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val tileCenters = computeInvertedCTrackCenters(size.width, size.height)

                    // 1. Linha guia conectando as casas
                    if (tileCenters.size > 1) {
                        val path = Path().apply {
                            moveTo(tileCenters[0].x, tileCenters[0].y)
                            for (i in 1 until tileCenters.size) {
                                lineTo(tileCenters[i].x, tileCenters[i].y)
                            }
                        }
                        drawPath(
                            path = path,
                            color = Color(0xFF334155),
                            style = Stroke(width = 6f)
                        )
                    }

                    // 2. Desenha cada uma das 31 casas (0 = START .. 30 = FINISH)
                    val tileRadius = (minOf(size.width / 13f, size.height / 14f) * 0.44f).coerceIn(16f, 34f)
                    tileCenters.forEachIndexed { index, center ->
                        val isStart = index == 0
                        val isFinish = index == 30
                        val isSecondCorner = index == 14 // Referência do poder do Blimp

                        val bgColor = when {
                            isStart -> Color(0xFF16A34A)
                            isFinish -> Color(0xFFDC2626)
                            isSecondCorner -> Color(0xFF0369A1)
                            index % 2 == 0 -> Color(0xFF1E293B)
                            else -> Color(0xFF273549)
                        }

                        drawCircle(
                            color = bgColor,
                            radius = tileRadius,
                            center = center
                        )
                        drawCircle(
                            color = if (isFinish) Color(0xFFFACC15) else Color(0xFF64748B),
                            radius = tileRadius,
                            center = center,
                            style = Stroke(width = if (isFinish || isStart) 3.5f else 1.8f)
                        )

                        // Número da casa
                        drawContext.canvas.nativeCanvas.apply {
                            val paint = android.graphics.Paint().apply {
                                color = android.graphics.Color.LTGRAY
                                textSize = tileRadius * 0.62f
                                textAlign = android.graphics.Paint.Align.CENTER
                                isFakeBoldText = true
                            }
                            val label = when {
                                isStart -> "INÍCIO"
                                isFinish -> "FIM"
                                else -> index.toString()
                            }
                            drawText(label, center.x, center.y + tileRadius * 0.22f, paint)
                        }
                    }

                    // 3. Desenha os peões dos jogadores sobre as casas
                    val groupedByTile = publicState.players
                        .filter { it.activeRunner != null && !it.eliminated }
                        .groupBy { (animatedPositions[it.id] ?: it.position.toFloat()).roundToInt().coerceIn(0, 30) }

                    groupedByTile.forEach { (_, playersOnTile) ->
                        playersOnTile.forEachIndexed { stackIdx, player ->
                            val rawPos = (animatedPositions[player.id] ?: player.position.toFloat()).coerceIn(0f, 30f)
                            val baseCenter = interpolateTrackPosition(tileCenters, rawPos)

                            // Pequeno deslocamento quando múltiplos corredores dividem a mesma casa
                            val offsetAngle = stackIdx * 1.4f
                            val spread = if (playersOnTile.size > 1) tileRadius * 0.42f else 0f
                            val pawnCenter = Offset(
                                x = baseCenter.x + kotlin.math.cos(offsetAngle) * spread,
                                y = baseCenter.y + kotlin.math.sin(offsetAngle) * spread
                            )

                            val pawnRadius = tileRadius * 0.68f
                            val runner = player.activeRunner!!
                            val accent = parseHexColor(runner.color)

                            // Aura do jogador da vez
                            if (player.id == publicState.currentTurnPlayerId) {
                                drawCircle(
                                    color = Color(0xFFF59E0B).copy(alpha = 0.35f),
                                    radius = pawnRadius * 1.32f,
                                    center = pawnCenter
                                )
                            }

                            drawCircle(
                                color = Color(0xFF0F172A),
                                radius = pawnRadius,
                                center = pawnCenter
                            )
                            drawCircle(
                                color = accent,
                                radius = pawnRadius,
                                center = pawnCenter,
                                style = Stroke(width = 3.5f)
                            )

                            val bmp = runnerBitmaps[runner.id]
                            if (bmp != null) {
                                val imgSize = (pawnRadius * 1.5f).roundToInt()
                                drawImage(
                                    image = bmp,
                                    dstOffset = IntOffset(
                                        (pawnCenter.x - imgSize / 2f).roundToInt(),
                                        (pawnCenter.y - imgSize / 2f).roundToInt()
                                    ),
                                    dstSize = IntSize(imgSize, imgSize)
                                )
                            } else {
                                drawContext.canvas.nativeCanvas.apply {
                                    val paint = android.graphics.Paint().apply {
                                        textSize = pawnRadius * 1.05f
                                        textAlign = android.graphics.Paint.Align.CENTER
                                    }
                                    drawText(runner.icon, pawnCenter.x, pawnCenter.y + pawnRadius * 0.36f, paint)
                                }
                            }

                            // Indicador de queda (tripped)
                            if (player.tripped) {
                                drawContext.canvas.nativeCanvas.apply {
                                    val paint = android.graphics.Paint().apply {
                                        textSize = pawnRadius * 0.75f
                                        textAlign = android.graphics.Paint.Align.CENTER
                                    }
                                    drawText("💫", pawnCenter.x + pawnRadius * 0.6f, pawnCenter.y - pawnRadius * 0.5f, paint)
                                }
                            }
                        }
                    }

                    // 4. Dado animado no centro da pista
                    displayedDie?.let { dieFace ->
                        val dieSize = minOf(size.width, size.height) * 0.22f
                        val center = Offset(size.width * 0.44f, size.height * 0.50f)
                        rotate(degrees = if (isDieRolling) dieRotation else 0f, pivot = center) {
                            drawDieFace(center, dieSize, dieFace, isDieRolling)
                        }
                    }
                }
            }

            // Legenda rápida dos corredores na pista
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E293B), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                publicState.players.forEach { p ->
                    val pos = (animatedPositions[p.id] ?: p.position.toFloat()).roundToInt()
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${p.activeRunner?.icon ?: "🏃"} ${p.name}",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                        Text(
                            text = if (p.eliminated) "Eliminado" else "Casa $pos",
                            color = Color(0xFF38BDF8),
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * Calcula as 31 coordenadas (0 = START .. 30 = FINISH) no formato em "C" invertido
 * adaptado à tela retrato dos smartphones.
 */
private fun computeInvertedCTrackCenters(width: Float, height: Float): List<Offset> {
    val padX = width * 0.11f
    val padY = height * 0.08f
    val usableW = max(1f, width - padX * 2f)
    val usableH = max(1f, height - padY * 2f)

    // Distribuição em C invertido:
    // Casas 0..8: borda esquerda subindo de baixo para cima
    // Casas 9..14: topo indo da esquerda para a direita (casa 14 = segunda curva)
    // Casas 15..22: borda direita descendo de cima para baixo
    // Casas 23..30: base indo da direita para a esquerda até a chegada (30)
    val points = mutableListOf<Offset>()

    // 0..8 (9 casas na esquerda, subindo)
    for (i in 0..8) {
        val t = i / 8f
        points.add(Offset(padX, padY + usableH * (1f - t)))
    }
    // 9..14 (6 casas no topo, indo para a direita)
    for (i in 1..6) {
        val t = i / 6f
        points.add(Offset(padX + usableW * t, padY))
    }
    // 15..22 (8 casas na direita, descendo)
    for (i in 1..8) {
        val t = i / 8f
        points.add(Offset(padX + usableW, padY + usableH * t))
    }
    // 23..30 (8 casas na base, indo para a esquerda até FINISH = 30)
    for (i in 1..8) {
        val t = i / 8f
        points.add(Offset(padX + usableW * (1f - t * 0.78f), padY + usableH))
    }

    return points
}

private fun interpolateTrackPosition(centers: List<Offset>, pos: Float): Offset {
    if (centers.isEmpty()) return Offset.Zero
    val clamped = pos.coerceIn(0f, (centers.size - 1).toFloat())
    val low = clamped.toInt()
    val high = (low + 1).coerceAtMost(centers.size - 1)
    val frac = clamped - low
    val a = centers[low]
    val b = centers[high]
    return Offset(
        x = a.x + (b.x - a.x) * frac,
        y = a.y + (b.y - a.y) * frac
    )
}

private fun DrawScope.drawDieFace(center: Offset, size: Float, value: Int, isRolling: Boolean) {
    val half = size / 2f
    val topLeft = Offset(center.x - half, center.y - half)

    // Sombra
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.45f),
        topLeft = Offset(topLeft.x + 6f, topLeft.y + 8f),
        size = Size(size, size),
        cornerRadius = CornerRadius(size * 0.2f, size * 0.2f)
    )

    // Corpo do dado
    drawRoundRect(
        color = if (isRolling) Color(0xFFFEF3C7) else Color.White,
        topLeft = topLeft,
        size = Size(size, size),
        cornerRadius = CornerRadius(size * 0.2f, size * 0.2f)
    )
    drawRoundRect(
        color = Color(0xFFF59E0B),
        topLeft = topLeft,
        size = Size(size, size),
        cornerRadius = CornerRadius(size * 0.2f, size * 0.2f),
        style = Stroke(width = 4f)
    )

    val pipRadius = size * 0.085f
    val d = size * 0.26f
    val pipOffsets = when (value) {
        1 -> listOf(Offset(0f, 0f))
        2 -> listOf(Offset(-d, -d), Offset(d, d))
        3 -> listOf(Offset(-d, -d), Offset(0f, 0f), Offset(d, d))
        4 -> listOf(Offset(-d, -d), Offset(d, -d), Offset(-d, d), Offset(d, d))
        5 -> listOf(Offset(-d, -d), Offset(d, -d), Offset(0f, 0f), Offset(-d, d), Offset(d, d))
        else -> listOf(Offset(-d, -d), Offset(d, -d), Offset(-d, 0f), Offset(d, 0f), Offset(-d, d), Offset(d, d))
    }

    pipOffsets.forEach { delta ->
        drawCircle(
            color = if (value == 1 || value == 6) Color(0xFFDC2626) else Color(0xFF0F172A),
            radius = pipRadius,
            center = Offset(center.x + delta.x, center.y + delta.y)
        )
    }
}