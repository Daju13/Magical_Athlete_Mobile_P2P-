package com.magicalathlete.p2p.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.asImageBitmap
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
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun RaceTableScreen(
    playerState: PrivatePlayerState,
    publicState: PublicGameState,
    animationEvent: BoardAnimationEvent?,
    onAnimationFinished: () -> Unit,
    onRollDice: (Boolean, Boolean, Boolean) -> Unit,
    onPromptChoice: (String) -> Unit
) {
    val context = LocalContext.current
    val portraits = remember(publicState.players.map { it.activeRunner?.id }) {
        publicState.players.mapNotNull { p ->
            val id = p.activeRunner?.id ?: return@mapNotNull null
            val image = runCatching {
                context.assets.open("runners/$id.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
            if (image == null) null else id to image
        }.toMap()
    }

    val animatedPositions = remember { mutableStateMapOf<String, Float>() }
    var displayedDie by remember { mutableIntStateOf(0) }
    var isDieRolling by remember { mutableStateOf(false) }
    var doubleRocket by remember { mutableStateOf(false) }

    LaunchedEffect(publicState.players.map { it.id to it.position }, animationEvent?.seqId) {
        if (animationEvent == null) {
            publicState.players.forEach { animatedPositions[it.id] = it.position.toFloat() }
        }
    }

    LaunchedEffect(animationEvent?.seqId) {
        val event = animationEvent ?: return@LaunchedEffect
        event.fromPositions.forEach { (id, position) -> animatedPositions[id] = position.toFloat() }

        if (event.dieValue != null) {
            isDieRolling = true
            repeat(14) {
                displayedDie = Random.nextInt(1, 7)
                delay(65)
            }
            displayedDie = event.dieValue
            isDieRolling = false
            delay(420)
        } else {
            displayedDie = 0
            isDieRolling = false
        }

        val maxSteps = event.toPositions.maxOfOrNull { (id, target) ->
            kotlin.math.abs(target - (event.fromPositions[id] ?: target))
        } ?: 0
        if (maxSteps > 0) {
            event.toPositions.forEach { (id, target) ->
                val start = event.fromPositions[id] ?: target
                val distance = target - start
                val direction = if (distance >= 0) 1 else -1
                for (step in 1..kotlin.math.abs(distance)) {
                    animatedPositions[id] = (start + direction * step).toFloat()
                    delay(185)
                }
            }
        }
        event.toPositions.forEach { (id, target) -> animatedPositions[id] = target.toFloat() }
        delay(650)
        displayedDie = 0
        onAnimationFinished()
    }

    val dieRotation by rememberInfiniteTransition(label = "raceDieSpin").animateFloat(
        initialValue = -22f,
        targetValue = 22f,
        animationSpec = infiniteRepeatable(
            animation = tween(95, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "raceDieAngle"
    )

    val palette = listOf(
        Color(0xFF55A8E8), Color(0xFFE85EAE), Color(0xFFF2A52B),
        Color(0xFF67B84B), Color(0xFFE95E52)
    )

    Row(
        Modifier.fillMaxSize().background(Color(0xFF202629)).padding(7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val outer = 10f
                val left = outer + 12f
                val right = size.width - outer - 12f
                val top = outer + 12f
                val bottom = size.height - outer - 12f
                drawRoundRect(Color(0xFF343A3B), size = size, cornerRadius = CornerRadius(25f))
                drawRoundRect(
                    Color(0xFF171D20), topLeft = Offset(outer, outer),
                    size = Size(size.width - outer * 2, size.height - outer * 2),
                    cornerRadius = CornerRadius(22f)
                )
                drawRoundRect(
                    Color.White, topLeft = Offset(outer + 8f, outer + 8f),
                    size = Size(size.width - (outer + 8f) * 2, size.height - (outer + 8f) * 2),
                    cornerRadius = CornerRadius(20f), style = Stroke(4f)
                )

                // Pista aberta em formato de U: início no alto à esquerda,
                // segue pelo topo, desce à direita e retorna pela base até a chegada.
                val trackCenters = mutableListOf<Offset>()
                val trackLeft = left + 8f
                val trackRight = right - 8f
                val trackTop = top + 8f
                val trackBottom = bottom - 8f
                for (i in 0..12) {
                    trackCenters.add(Offset(trackLeft + (trackRight - trackLeft) * i / 12f, trackTop))
                }
                for (i in 1..3) {
                    trackCenters.add(Offset(trackRight, trackTop + (trackBottom - trackTop) * i / 4f))
                }
                for (i in 14 downTo 0) {
                    trackCenters.add(Offset(trackLeft + (trackRight - trackLeft) * i / 14f, trackBottom))
                }

                val cellW = (trackRight - trackLeft) / 14f
                val cellH = (trackBottom - trackTop) / 2.25f
                trackCenters.forEachIndexed { index, center ->
                    val isStart = index == 0
                    val isFinish = index == 30
                    val width = if (isStart || isFinish) cellW * 1.45f else cellW * 0.94f
                    val height = cellH * 0.84f
                    val cellColor = when {
                        isStart -> palette[0]
                        isFinish -> palette[4]
                        else -> palette[(index + 1) % palette.size]
                    }
                    drawRoundRect(
                        cellColor, topLeft = Offset(center.x - width / 2, center.y - height / 2),
                        size = Size(width, height), cornerRadius = CornerRadius(2f)
                    )
                    drawRoundRect(
                        Color(0xFF202629), topLeft = Offset(center.x - width / 2, center.y - height / 2),
                        size = Size(width, height), cornerRadius = CornerRadius(2f), style = Stroke(2f)
                    )
                    if (isStart || isFinish || index % 5 == 0) {
                        drawContext.canvas.nativeCanvas.drawText(
                            when {
                                isStart -> "START"
                                isFinish -> "FINISH"
                                else -> index.toString()
                            },
                            center.x, center.y + height * 0.12f,
                            android.graphics.Paint().apply {
                                color = android.graphics.Color.DKGRAY
                                textSize = height * 0.32f
                                textAlign = android.graphics.Paint.Align.CENTER
                                isFakeBoldText = true
                            }
                        )
                    }
                }

                val native = drawContext.canvas.nativeCanvas
                native.drawText(
                    "MILD MILE", size.width * 0.49f, size.height * 0.53f,
                    android.graphics.Paint().apply {
                        color = android.graphics.Color.WHITE
                        textSize = cellH * 0.9f
                        textAlign = android.graphics.Paint.Align.CENTER
                        isFakeBoldText = true
                    }
                )
                native.drawText(
                    "CORRIDA ${publicState.raceNumber}/${publicState.maxRaces}",
                    size.width * 0.49f, size.height * 0.64f,
                    android.graphics.Paint().apply {
                        color = android.graphics.Color.LTGRAY
                        textSize = cellH * 0.24f
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                )

                val activePlayers = publicState.players.filter { it.activeRunner != null && !it.eliminated }
                val grouped = activePlayers.groupBy {
                    (animatedPositions[it.id] ?: it.position.toFloat()).roundToInt().coerceIn(0, 30)
                }
                grouped.forEach { (_, playersOnTile) ->
                    playersOnTile.forEachIndexed { stackIndex, player ->
                        val position = (animatedPositions[player.id] ?: player.position.toFloat()).coerceIn(0f, 30f)
                        val low = position.toInt()
                        val high = (low + 1).coerceAtMost(30)
                        val fraction = position - low
                        val a = trackCenters[low]
                        val b = trackCenters[high]
                        val base = Offset(a.x + (b.x - a.x) * fraction, a.y + (b.y - a.y) * fraction)
                        val spread = if (playersOnTile.size > 1) cellH * 0.16f else 0f
                        val angle = stackIndex * 1.7f
                        val center = Offset(base.x + cos(angle) * spread, base.y + sin(angle) * spread)

                        val runner = player.activeRunner!!
                        val accent = parseHexColor(runner.color)
                        val frameSize = cellH * 0.58f
                        val frameLeft = center.x - frameSize / 2f
                        val frameTop = center.y - frameSize / 2f

                        // Moldura colorida e recorte interno: reduz o peão e evita
                        // que a ilustração invada visualmente as casas vizinhas.
                        drawRoundRect(
                            Color(0xFF111820),
                            topLeft = Offset(frameLeft - 2f, frameTop - 2f),
                            size = Size(frameSize + 4f, frameSize + 4f),
                            cornerRadius = CornerRadius(frameSize * 0.2f)
                        )
                        val image = portraits[runner.id]
                        if (image != null) {
                            drawImage(
                                image,
                                dstOffset = IntOffset((frameLeft + frameSize * 0.09f).roundToInt(), (frameTop + frameSize * 0.09f).roundToInt()),
                                dstSize = IntSize((frameSize * 0.82f).roundToInt(), (frameSize * 0.82f).roundToInt())
                            )
                        } else {
                            drawCircle(Color.White, frameSize * 0.35f, center)
                        }
                        drawRoundRect(
                            accent, topLeft = Offset(frameLeft, frameTop),
                            size = Size(frameSize, frameSize),
                            cornerRadius = CornerRadius(frameSize * 0.2f), style = Stroke(3f)
                        )
                        if (player.id == publicState.currentTurnPlayerId) {
                            drawRoundRect(
                                Color(0xFFFFD54F), topLeft = Offset(frameLeft - 4f, frameTop - 4f),
                                size = Size(frameSize + 8f, frameSize + 8f),
                                cornerRadius = CornerRadius(frameSize * 0.24f), style = Stroke(3f)
                            )
                        }
                    }
                }

                if (displayedDie in 1..6) {
                    val dieSize = minOf(size.width, size.height) * 0.20f
                    val dieCenter = Offset(size.width * 0.49f, size.height * 0.52f)
                    rotate(if (isDieRolling) dieRotation else 0f, pivot = dieCenter) {
                        drawAnimatedDie(dieCenter, dieSize, displayedDie, isDieRolling)
                    }
                }
            }

            if (playerState.isMyTurn && animationEvent == null) {
                Card(
                    Modifier.align(Alignment.Center).widthIn(max = 245.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE172126)),
                    border = androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFFFD54F)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("SUA VEZ!", color = Color(0xFFFFD54F), fontWeight = FontWeight.Black)
                        when {
                            playerState.pendingRoll != null -> {
                                Text("Resultado: ${playerState.pendingRoll}  •  ${playerState.rerollsLeft} rerrolagens", color = Color.White)
                                Button(onClick = { onPromptChoice("ACCEPT_ROLL") }, modifier = Modifier.fillMaxWidth()) { Text("MANTER RESULTADO") }
                                if (playerState.rerollsLeft > 0) {
                                    OutlinedButton(
                                        onClick = { onRollDice(true, playerState.pendingDoubleRocket, false) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("RERROLAR") }
                                }
                            }
                            playerState.pendingPrompt != null -> {
                                Text(playerState.pendingPrompt!!.title, color = Color.White, fontSize = 12.sp)
                                playerState.pendingPrompt!!.choices.forEach { choice ->
                                    Button(onClick = { onPromptChoice(choice.id) }, modifier = Modifier.fillMaxWidth()) {
                                        Text(choice.label, fontSize = 11.sp)
                                    }
                                }
                            }
                            else -> {
                                if ((playerState.effectiveRunnerId ?: playerState.activeRunner?.id) == "rocket_scientist") {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(doubleRocket, { doubleRocket = it })
                                        Text("Dobrar movimento", color = Color.White, fontSize = 11.sp)
                                    }
                                }
                                Button(
                                    onClick = { onRollDice(false, doubleRocket, false); doubleRocket = false },
                                    modifier = Modifier.fillMaxWidth().height(46.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC928))
                                ) {
                                    Text("🎲 ROLAR DADO", color = Color(0xFF202020), fontWeight = FontWeight.Black)
                                }
                                if ((playerState.effectiveRunnerId ?: playerState.activeRunner?.id) == "legs") {
                                    OutlinedButton(onClick = { onRollDice(false, false, true) }, modifier = Modifier.fillMaxWidth()) {
                                        Text("TROTE • MOVER 5")
                                    }
                                }
                            }
                        }
                    }
                }
            }

        }

        Card(
            Modifier.width(178.dp).fillMaxHeight(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF171D20)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.fillMaxSize().padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("MILD MILE", color = Color(0xFFFFD54F), fontWeight = FontWeight.Black, fontSize = 14.sp)
                Text("Corrida ${publicState.raceNumber}/${publicState.maxRaces}", color = Color.LightGray, fontSize = 10.sp)
                Divider(color = Color.DarkGray)
                Text("JOGADORES", color = Color(0xFF8ED7F5), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                publicState.players.forEach { p ->
                    Text(p.activeRunner?.name ?: p.name, color = Color.White, fontSize = 10.sp, maxLines = 1)
                    val pos = (animatedPositions[p.id] ?: p.position.toFloat()).roundToInt()
                    Text(if (p.eliminated) "Eliminado" else "Casa $pos • ${p.points} pts", color = Color.LightGray, fontSize = 9.sp)
                }
                Divider(color = Color.DarkGray)
                Text("EVENTOS", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                publicState.logs.take(14).forEach {
                    Text(it, color = Color(0xFFE2E2E2), fontSize = 9.sp, lineHeight = 10.sp, maxLines = 3)
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAnimatedDie(
    center: Offset,
    size: Float,
    value: Int,
    rolling: Boolean
) {
    val half = size / 2f
    val topLeft = Offset(center.x - half, center.y - half)
    drawRoundRect(Color.Black.copy(alpha = 0.45f), Offset(topLeft.x + 6f, topLeft.y + 8f), Size(size, size), CornerRadius(size * 0.2f))
    drawRoundRect(if (rolling) Color(0xFFFEF3C7) else Color.White, topLeft, Size(size, size), CornerRadius(size * 0.2f))
    drawRoundRect(Color(0xFFF59E0B), topLeft, Size(size, size), CornerRadius(size * 0.2f), style = Stroke(4f))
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
        drawCircle(if (value == 1 || value == 6) Color(0xFFDC2626) else Color(0xFF0F172A), pip, Offset(center.x + it.x, center.y + it.y))
    }
}
