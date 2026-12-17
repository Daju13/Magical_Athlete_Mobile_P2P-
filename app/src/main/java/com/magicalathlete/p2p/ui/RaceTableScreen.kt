package com.magicalathlete.p2p.ui

import android.graphics.BitmapFactory
import android.content.pm.ActivityInfo
import android.app.Activity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicalathlete.p2p.audio.GameAudioManager
import com.magicalathlete.p2p.audio.GameSound
import com.magicalathlete.p2p.model.BoardAnimationEvent
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.RunnersPool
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
    onPromptChoice: (String) -> Unit,
    audioManager: GameAudioManager,
    demoMode: Boolean = false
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

    // Peões usam assets próprios com prefixo runner_. Se o arquivo ainda não existir,
    // mantém a ilustração atual como fallback para não deixar o tabuleiro sem imagem.
    val tokenPortraits = remember(publicState.players.map { it.activeRunner?.id }) {
        publicState.players.mapNotNull { p ->
            val id = p.activeRunner?.id ?: return@mapNotNull null
            val tokenImage = runCatching {
                context.assets.open("runners/runner_${id}.png")
                    .use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
            (tokenImage ?: portraits[id])?.let { id to it }
        }.toMap()
    }

    val animatedPositions = remember { mutableStateMapOf<String, Float>() }
    var displayedDie by remember { mutableIntStateOf(0) }
    var isDieRolling by remember { mutableStateOf(false) }
    var doubleRocket by remember { mutableStateOf(false) }
    var selectedRunnerPlayerId by remember { mutableStateOf<String?>(null) }
    var demoRollRequested by remember { mutableStateOf(false) }

    LaunchedEffect(publicState.players.map { it.id to it.position }, animationEvent?.seqId) {
        if (animationEvent == null) {
            publicState.players.forEach { animatedPositions[it.id] = it.position.toFloat() }
        }
    }

    LaunchedEffect(demoRollRequested) {
        if (demoRollRequested) {
            isDieRolling = true
            audioManager.play(GameSound.DICE_ROLL)
            repeat(14) {
                displayedDie = Random.nextInt(1, 7)
                delay(85)
            }
            isDieRolling = false
            audioManager.play(GameSound.DICE_RESULT)
            demoRollRequested = false
        }
    }

    LaunchedEffect(animationEvent?.seqId) {
        val event = animationEvent ?: return@LaunchedEffect
        event.fromPositions.forEach { (id, position) -> animatedPositions[id] = position.toFloat() }

        if (event.dieValue != null) {
            isDieRolling = true
            audioManager.play(GameSound.DICE_ROLL)
            repeat(14) {
                displayedDie = Random.nextInt(1, 7)
                delay(85)
            }
            displayedDie = event.dieValue
            isDieRolling = false
            audioManager.play(GameSound.DICE_RESULT)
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
                    audioManager.play(GameSound.RUNNER_STEP)
                    delay(185)
                }
            }
        }
        event.toPositions.forEach { (id, target) ->
            animatedPositions[id] = target.toFloat()
            val start = event.fromPositions[id] ?: target
            if (target >= 30 && start < 30) audioManager.play(GameSound.RUNNER_FINISH)
        }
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
            Canvas(
                Modifier.fillMaxSize().pointerInput(publicState.players, animatedPositions.toMap()) {
                    detectTapGestures { tap ->
                        val tapped = publicState.players.filter { it.activeRunner != null && !it.eliminated }
                            .minByOrNull { player ->
                                val pos = (animatedPositions[player.id] ?: player.position.toFloat()).coerceIn(0f, 30f)
                                val center = demoTrackPosition(size.width.toFloat(), size.height.toFloat(), pos)
                                val dx = tap.x - center.x
                                val dy = tap.y - center.y
                                dx * dx + dy * dy
                            }
                        if (tapped != null) {
                            val pos = (animatedPositions[tapped.id] ?: tapped.position.toFloat()).coerceIn(0f, 30f)
                            val center = demoTrackPosition(size.width.toFloat(), size.height.toFloat(), pos)
                            val dx = tap.x - center.x
                            val dy = tap.y - center.y
                            if (dx * dx + dy * dy < (minOf(size.width, size.height) * 0.14f).let { it * it }) {
                                selectedRunnerPlayerId = tapped.id
                            }
                        }
                    }
                }
            ) {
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

                val native = drawContext.canvas.nativeCanvas

                // Percurso conforme o desenho de referência:
                // START separado, 12 casas no topo, 2 na direita,
                // 15 na base e a casa 30 na lateral esquerda.
                val trackCenters = mutableListOf<Offset>()
                val boardLeft = size.width * 0.025f
                val boardRight = size.width * 0.975f
                val boardTop = size.height * 0.075f
                val boardBottom = size.height * 0.925f
                val boardW = boardRight - boardLeft
                val boardH = boardBottom - boardTop
                val bandH = boardH * 0.28f
                val startW = boardW * 0.20f
                val gap = boardW * 0.008f
                val topStart = boardLeft + startW + gap
                val topW = boardRight - topStart
                val topCellW = topW / 12f
                val sideCellH = (boardH - bandH * 2f) / 2f
                val bottomCellW = boardW / 15f

                drawRoundRect(Color.Black, Offset(boardLeft, boardTop), Size(boardW, boardH), CornerRadius(34f))
                drawRoundRect(Color.White, Offset(boardLeft + 3f, boardTop + 3f), Size(boardW - 6f, boardH - 6f), CornerRadius(31f), style = Stroke(5f))
                drawRoundRect(Color(0xFF101010), Offset(boardLeft + 9f, boardTop + 9f), Size(boardW - 18f, boardH - 18f), CornerRadius(27f), style = Stroke(3f))

                val tileColors = listOf(
                    Color(0xFF6650E8), Color(0xFFFFB923), Color(0xFF4D9E3F),
                    Color(0xFF399DEB), Color(0xFFF0440B), Color(0xFFE85AD5),
                    Color(0xFF4D9E3F), Color(0xFF4D9E3F), Color(0xFF399DEB),
                    Color(0xFFF0440B), Color(0xFFA83BD0), Color(0xFFFFB923)
                )
                val tileStroke = Color(0xFF080808)
                val tilePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textAlign = android.graphics.Paint.Align.CENTER
                    typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
                }

                // START, fora da contagem das 30 casas.
                drawRoundRect(Color(0xFF399DEB), Offset(boardLeft + 8f, boardTop + 8f), Size(startW - 12f, bandH - 16f), CornerRadius(18f))
                drawRoundRect(Color.White, Offset(boardLeft + 8f, boardTop + 8f), Size(startW - 12f, bandH - 16f), CornerRadius(18f), style = Stroke(3f))
                native.drawText("START", boardLeft + startW * 0.50f, boardTop + bandH * 0.64f,
                    android.graphics.Paint().apply {
                        color = android.graphics.Color.rgb(238, 63, 10)
                        textSize = bandH * 0.48f
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD_ITALIC)
                        setShadowLayer(1.5f, 1f, 1f, android.graphics.Color.BLACK)
                    })

                // Posição zero começa no START; posição 1 é a primeira casa colorida.
                trackCenters.add(Offset(boardLeft + startW * 0.50f, boardTop + bandH * 0.50f))
                for (i in 0 until 12) {
                    val leftX = topStart + i * topCellW
                    val rect = androidx.compose.ui.geometry.Offset(leftX + 2f, boardTop + 8f)
                    val tileSize = Size(topCellW - 4f, bandH - 16f)
                    drawRect(tileColors[i], rect, tileSize)
                    drawRect(tileStroke, rect, tileSize, style = Stroke(3f))
                    trackCenters.add(Offset(leftX + topCellW / 2f, boardTop + bandH / 2f))
                }

                // Duas casas na lateral direita.
                for (i in 0 until 2) {
                    val y = boardTop + bandH + i * sideCellH
                    val rect = Offset(boardRight - topCellW + 2f, y + 2f)
                    val tileSize = Size(topCellW - 4f, sideCellH - 4f)
                    drawRect(if (i == 0) Color(0xFF6650E8) else Color(0xFF399DEB), rect, tileSize)
                    drawRect(tileStroke, rect, tileSize, style = Stroke(3f))
                    trackCenters.add(Offset(boardRight - topCellW / 2f, y + sideCellH / 2f))
                }

                // Quinze casas na base, da direita para a esquerda.
                for (i in 0 until 15) {
                    val x = boardRight - (i + 1) * bottomCellW
                    val rect = Offset(x + 2f, boardBottom - bandH + 8f)
                    val tileSize = Size(bottomCellW - 4f, bandH - 16f)
                    drawRect(tileColors[(i + 3) % tileColors.size], rect, tileSize)
                    drawRect(tileStroke, rect, tileSize, style = Stroke(3f))
                    trackCenters.add(Offset(x + bottomCellW / 2f, boardBottom - bandH / 2f))
                }

                // Casa 30: cápsula azul na lateral esquerda.
                val leftCell = androidx.compose.ui.geometry.Rect(
                    boardLeft + 8f, boardTop + bandH + 5f,
                    boardLeft + topCellW - 8f, boardBottom - bandH - 5f
                )
                drawRoundRect(Color(0xFF65C8ED), Offset(leftCell.left, leftCell.top),
                    Size(leftCell.width, leftCell.height), CornerRadius(leftCell.width / 2f))
                drawRoundRect(Color.White, Offset(leftCell.left, leftCell.top),
                    Size(leftCell.width, leftCell.height), CornerRadius(leftCell.width / 2f), style = Stroke(3f))
                trackCenters.add(Offset((leftCell.left + leftCell.right) / 2f, (leftCell.top + leftCell.bottom) / 2f))

                val cellW = bottomCellW
                val cellH = bandH
                // Numeração impressa a cada cinco casas; START não entra na contagem.
                listOf(5, 10, 15, 20, 25, 30).forEach { position ->
                    val center = trackCenters[position]
                    native.drawText(position.toString(), center.x, center.y + bandH * 0.10f,
                        android.graphics.Paint().apply {
                            color = android.graphics.Color.WHITE
                            textSize = minOf(bottomCellW, bandH) * 0.25f
                            textAlign = android.graphics.Paint.Align.CENTER
                            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
                            setShadowLayer(2f, 1f, 1f, android.graphics.Color.BLACK)
                        })
                }

                // Área central permanece preta e livre, como no desenho enviado.
                val centerRect = android.graphics.RectF(
                    boardLeft + boardW * 0.22f, boardTop + bandH + 8f,
                    boardRight - boardW * 0.02f, boardBottom - bandH - 8f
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
                        val frameSize = minOf(topCellW, bottomCellW)
                        val image = tokenPortraits[runner.id]

                        // Desenha o PNG sem moldura e preserva a proporção original.
                        // O bitmap já contém o canal alfa, portanto o tabuleiro aparece
                        // naturalmente através das áreas transparentes.
                        if (image != null) {
                            val scale = minOf(
                                frameSize / image.width.toFloat(),
                                frameSize / image.height.toFloat()
                            )
                            val imageWidth = (image.width * scale).roundToInt()
                            val imageHeight = (image.height * scale).roundToInt()
                            // As casas 1 a 13 percorrem o topo/direita:
                            // os corredores devem olhar para a direita. A partir
                            // da casa 14, no trecho inferior, passam a olhar à esquerda.
                            val facingRight = position < 14f
                            withTransform({
                                scale(
                                    scaleX = if (facingRight) -1f else 1f,
                                    scaleY = 1f,
                                    pivot = center
                                )
                            }) {
                                drawImage(
                                    image,
                                    dstOffset = IntOffset(
                                        (center.x - imageWidth / 2f).roundToInt(),
                                        (center.y - imageHeight / 2f).roundToInt()
                                    ),
                                    dstSize = IntSize(imageWidth, imageHeight)
                                )
                            }
                        } else {
                            drawCircle(Color.White, frameSize * 0.28f, center)
                            drawContext.canvas.nativeCanvas.drawText(
                                runner.icon,
                                center.x,
                                center.y + frameSize * 0.12f,
                                android.graphics.Paint().apply {
                                    textSize = frameSize * 0.45f
                                    textAlign = android.graphics.Paint.Align.CENTER
                                }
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
                    Row(
                        Modifier.fillMaxWidth().clickable { selectedRunnerPlayerId = p.id }.padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val runnerImage = portraits[p.activeRunner?.id]
                        if (runnerImage != null) {
                            androidx.compose.foundation.Image(
                                bitmap = runnerImage,
                                contentDescription = p.activeRunner?.name,
                                modifier = Modifier.size(30.dp)
                            )
                        } else Text(p.activeRunner?.icon ?: "🏃", fontSize = 20.sp)
                        Column(Modifier.weight(1f)) {
                            Text("${p.name} (${p.activeRunner?.name ?: "Sem corredor"})",
                                color = Color.White, fontSize = 9.sp, maxLines = 2)
                            val pos = (animatedPositions[p.id] ?: p.position.toFloat()).roundToInt()
                            Text(if (p.eliminated) "Eliminado" else "Casa $pos • ${p.points} pts",
                                color = Color.LightGray, fontSize = 8.sp)
                        }
                    }
                }
                Divider(color = Color.DarkGray)
                if (demoMode) {
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { if (!isDieRolling) demoRollRequested = true },
                        enabled = !isDieRolling, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC928))) {
                        Text("🎲 TESTAR DADO", color = Color(0xFF202020), fontWeight = FontWeight.Black, fontSize = 10.sp)
                    }
                }
                Text("EVENTOS", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                publicState.logs.take(14).forEach { entry ->
                    Text(formatRaceLog(entry, publicState), color = Color(0xFFE2E2E2),
                        fontSize = 9.sp, lineHeight = 10.sp, maxLines = 3)
                }
            }
        }
    }

    val selectedPlayer = publicState.players.firstOrNull { it.id == selectedRunnerPlayerId }
    if (selectedPlayer != null) {
        Dialog(onDismissRequest = { selectedRunnerPlayerId = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Card(
                Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF111820)),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CORREDORES", color = Color(0xFFFFD54F), fontWeight = FontWeight.Black)
                        TextButton(onClick = { selectedRunnerPlayerId = null }) { Text("FECHAR") }
                    }
                    androidx.compose.foundation.lazy.LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(publicState.players.size) { index ->
                            val racer = publicState.players[index]
                            val runner = racer.activeRunner
                            Card(colors = CardDefaults.cardColors(containerColor = Color.White),
                                border = androidx.compose.foundation.BorderStroke(2.dp,
                                    runner?.let { parseHexColor(it.color) } ?: Color.Gray)) {
                                Row(Modifier.fillMaxWidth().padding(9.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    val image = runner?.let { portraits[it.id] }
                                    if (image != null) {
                                        androidx.compose.foundation.Image(image, runner.name,
                                            Modifier.size(76.dp))
                                    } else Text(runner?.icon ?: "🏃", fontSize = 38.sp)
                                    Column(Modifier.weight(1f)) {
                                        Text("${racer.name} (${runner?.name ?: "Sem corredor"})",
                                            color = Color.Black, fontWeight = FontWeight.Black)
                                        Text(runner?.powerTitle ?: "Habilidade indisponível",
                                            color = runner?.let { parseHexColor(it.color) } ?: Color.DarkGray,
                                            fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        Text(runner?.ability ?: "Este jogador ainda não selecionou um corredor.",
                                            color = Color(0xFF222222), fontSize = 11.sp, lineHeight = 14.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun demoTrackPosition(width: Float, height: Float, position: Float): Offset {
    val left = width * 0.025f
    val right = width * 0.975f
    val top = height * 0.075f
    val bottom = height * 0.925f
    val boardW = right - left
    val boardH = bottom - top
    val bandH = boardH * 0.28f
    val startW = boardW * 0.20f
    val topStart = left + startW + boardW * 0.008f
    val topCellW = (right - topStart) / 12f
    val sideH = (boardH - bandH * 2f) / 2f
    val bottomCellW = boardW / 15f
    val centers = mutableListOf(Offset(left + startW * 0.5f, top + bandH * 0.5f))
    for (i in 0 until 12) centers.add(Offset(topStart + i * topCellW + topCellW / 2f, top + bandH / 2f))
    for (i in 0 until 2) centers.add(Offset(right - topCellW / 2f, top + bandH + i * sideH + sideH / 2f))
    for (i in 0 until 15) {
        val x = right - (i + 1) * bottomCellW
        centers.add(Offset(x + bottomCellW / 2f, bottom - bandH / 2f))
    }
    val leftCellTop = top + bandH + 5f
    val leftCellBottom = bottom - bandH - 5f
    centers.add(Offset(left + topCellW / 2f, (leftCellTop + leftCellBottom) / 2f))
    val low = position.toInt().coerceIn(0, 30)
    val high = (low + 1).coerceAtMost(30)
    val fraction = position - low
    val a = centers[low]
    val b = centers[high]
    return Offset(a.x + (b.x - a.x) * fraction, a.y + (b.y - a.y) * fraction)
}

private fun formatRaceLog(entry: String, state: PublicGameState): String {
    var formatted = entry
    state.players.forEach { player ->
        val runnerName = player.activeRunner?.name ?: return@forEach
        val label = "${player.name} (${runnerName})"
        formatted = formatted.replace("${player.name} (${runnerName})", label)
        if (!formatted.contains(label)) {
            formatted = formatted.replace(player.name, label)
        }
    }
    return formatted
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


@Composable
fun BoardDemoPreview(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { GameAudioManager(context) }
    DisposableEffect(Unit) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            audioManager.release()
        }
    }
    val sampleRunners = remember {
        RunnersPool.ALL.filter { it.id in listOf("gunk", "hare", "rocket_scientist", "alchemist") }
    }
    val samplePlayers = remember(sampleRunners) {
        sampleRunners.mapIndexed { index, runner ->
            PublicPlayerInfo(
                id = "demo-player-$index",
                name = listOf("Jogador 1", "Jogador 2", "Jogador 3", "Jogador 4")[index],
                position = listOf(4, 10, 17, 23)[index],
                activeRunner = runner
            )
        }
    }
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF202629))) {
            RaceTableScreen(
                playerState = PrivatePlayerState(),
                publicState = PublicGameState(phase = "RACING", players = samplePlayers,
                    logs = listOf("Demonstração: toque em um corredor para consultar sua habilidade.")),
                animationEvent = null,
                onAnimationFinished = {},
                onRollDice = { _, _, _ -> },
                onPromptChoice = {},
                audioManager = audioManager,
                demoMode = true
            )
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Text("FECHAR", color = Color.White, fontWeight = FontWeight.Black)
            }
        }
    }
}
