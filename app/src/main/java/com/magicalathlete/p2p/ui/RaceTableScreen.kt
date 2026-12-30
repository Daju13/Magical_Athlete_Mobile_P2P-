package com.magicalathlete.p2p.ui

import androidx.compose.ui.tooling.preview.Preview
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
import com.magicalathlete.p2p.ar.ArRaceSession
import com.magicalathlete.p2p.model.BoardAnimationEvent
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.Runner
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
    demoMode: Boolean = false,
    arMode: Boolean = false,
    externalAnimatedPositions: Map<String, Float>? = null,
    isHost: Boolean = false
) {
    val context = LocalContext.current
    val arDiceSnapshot by ArRaceSession.snapshot.collectAsState()
    // Cronograma padrão: Mild Mile nas corridas ímpares e Wild Wilds nas pares.
    val isWildTrack = publicState.raceNumber % 2 == 0
    val boardAsset = if (isWildTrack) "board_wildwilds.png" else "board_mildmile.png"
    val boardImage = remember(boardAsset) {
        runCatching {
            context.assets.open(boardAsset).use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }

    // Keep each race's selected runner identity and decoded sprites stable.
    // Server snapshots can briefly omit activeRunner while turn state is reconciles;
    // clearing the image map on that transient snapshot caused visible sprite flicker.
    val stableRunnersByPlayer = remember(publicState.raceNumber) {
        mutableStateMapOf<String, Runner>()
    }
    val portraits = remember(publicState.raceNumber) {
        mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>()
    }
    val tokenPortraits = remember(publicState.raceNumber) {
        mutableStateMapOf<String, androidx.compose.ui.graphics.ImageBitmap>()
    }
    SideEffect {
        publicState.players.forEach { player ->
            val runner = player.activeRunner ?: return@forEach
            stableRunnersByPlayer[player.id] = runner
            if (runner.id !in portraits) {
                runCatching {
                    context.assets.open("runners/${runner.id}.png").use {
                        BitmapFactory.decodeStream(it)?.asImageBitmap()
                    }
                }.getOrNull()?.let { portraits[runner.id] = it }
            }
            if (runner.id !in tokenPortraits) {
                val token = runCatching {
                    context.assets.open("runners/runner_${runner.id}.png").use {
                        BitmapFactory.decodeStream(it)?.asImageBitmap()
                    }
                }.getOrNull() ?: portraits[runner.id]
                if (token != null) tokenPortraits[runner.id] = token
            }
        }
    }

    val animatedPositions = remember { mutableStateMapOf<String, Float>() }
    // The server withholds its new PUBLIC_STATE until every client ACKs the
    // completed animation. Keep the locally animated targets until that newer
    // authoritative snapshot catches up, instead of briefly restoring old
    // positions when animationEvent is cleared locally for the ACK.
    var pendingAuthoritativePositions by remember(publicState.raceNumber) {
        mutableStateOf<Map<String, Int>?>(null)
    }
    // Seed authoritative animation origins during composition commit, before the
    // first frame can draw the stale snapshot positions for this new event.
    var seededAnimationSeq by remember { mutableStateOf<Long?>(null) }
    SideEffect {
        if (arMode) {
            val external = externalAnimatedPositions.orEmpty()
            if (animatedPositions.toMap() != external) {
                animatedPositions.clear()
                external.forEach { (id, position) ->
                    animatedPositions[id] = position
                }
            }
        } else {
            val event = animationEvent
            if (event == null) {
                seededAnimationSeq = null
            } else if (seededAnimationSeq != event.seqId) {
                event.fromPositions.forEach { (id, position) ->
                    animatedPositions[id] = position.toFloat()
                }
                seededAnimationSeq = event.seqId
            }
            // Publish the exact positions interpolated by the authoritative 2D screen.
            ArRaceSession.publish(
                publicState,
                animatedPositions.toMap(),
                playerState,
                animationEvent,
                isHost
            )
        }
    }
    var displayedDie by remember { mutableIntStateOf(0) }
    var isDieRolling by remember { mutableStateOf(false) }
    var doubleRocket by remember { mutableStateOf(false) }
    var selectedRunnerPlayerId by remember { mutableStateOf<String?>(null) }
    var demoRollRequested by remember { mutableStateOf(false) }

    if (!arMode) {
        LaunchedEffect(
            publicState.players.map { it.id to it.position },
            animationEvent?.seqId,
            publicState.isAnimating,
            pendingAuthoritativePositions
        ) {
            if (animationEvent == null && !publicState.isAnimating) {
                val pendingTargets = pendingAuthoritativePositions
                if (hasAuthoritativePositionsCaughtUp(pendingTargets, publicState.players)) {
                    publicState.players.forEach { animatedPositions[it.id] = it.position.toFloat() }
                    pendingAuthoritativePositions = null
                }
            }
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

    if (!arMode) {
        LaunchedEffect(animationEvent?.seqId) {
            val event = animationEvent ?: return@LaunchedEffect
            // Latch the final destinations as soon as the event is received, not
            // only after its animation finishes. The event can disappear locally
            // while the server still exposes the previous PUBLIC_STATE snapshot.
            // Keeping this guard active across the whole animation/ACK window
            // prevents the 2D runners from snapping back to their old spaces.
            val expectedFinalPositions = event.toPositions.ifEmpty {
                event.movements.sortedBy { it.sequence }
                    .associate { it.playerId to it.toSpace }
            }
            if (expectedFinalPositions.isNotEmpty()) {
                pendingAuthoritativePositions = expectedFinalPositions
            }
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
    
            if (event.movements.isNotEmpty()) {
                // Replay authoritative transitions in order; chained powers remain visible.
                event.movements.sortedBy { it.sequence }.forEach { movement ->
                    val current = animatedPositions[movement.playerId]
                        ?: movement.fromSpace.toFloat()
                    if (current.roundToInt() != movement.fromSpace) {
                        animatedPositions[movement.playerId] = movement.fromSpace.toFloat()
                    }
                    val isWarp = movement.cause.startsWith("WARP_") ||
                        movement.cause.startsWith("FORCED_")
                    if (isWarp) {
                        // Warp/forced repositioning is instantaneous: never animate
                        // intermediate spaces or play runner footsteps.
                        audioManager.play(GameSound.WARP)
                        animatedPositions[movement.playerId] = movement.toSpace.toFloat()
                        delay(90)
                    } else {
                        val distance = movement.toSpace - movement.fromSpace
                        val direction = if (distance >= 0) 1 else -1
                        for (step in 1..kotlin.math.abs(distance)) {
                            animatedPositions[movement.playerId] =
                                (movement.fromSpace + direction * step).toFloat()
                            audioManager.play(GameSound.RUNNER_STEP)
                            delay(185)
                        }
                    }
                }
            } else {
                // Compatibility with events produced by versions without movement stacks.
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
            }
            event.toPositions.forEach { (id, target) ->
                animatedPositions[id] = target.toFloat()
                val start = event.fromPositions[id] ?: target
                if (target >= 30 && start < 30) audioManager.play(GameSound.RUNNER_FINISH)
            }
            // Preserve the final positions after the local animation ends. The
            // server's authoritative snapshot is sent only after it receives all
            // animation ACKs, so the current publicState can still be one turn old.
            // The expected destinations were latched before animation began.
            // Do not replace them here: the authoritative snapshot may still be stale.
            delay(650)
            displayedDie = 0
            onAnimationFinished()
        }
    }

    // AR consumes the same authoritative die result but animates only its own
    // visual presentation. Movement and ACK remain exclusively in the 2D screen.
    LaunchedEffect(arMode, animationEvent?.seqId) {
        if (arMode) {
            val event = animationEvent
            if (event?.dieValue == null) {
                displayedDie = 0
                isDieRolling = false
            } else {
                isDieRolling = true
                repeat(14) {
                    displayedDie = Random.nextInt(1, 7)
                    delay(85)
                }
                displayedDie = event.dieValue
                isDieRolling = false
            }
        }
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
        Modifier.fillMaxSize().background(if (arMode) Color.Transparent else MagicalPalette.Ink).padding(7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (!arMode) {
                Canvas(
                    Modifier.fillMaxSize().pointerInput(publicState.players, animatedPositions.toMap()) {
                        detectTapGestures { tap ->
                            val tapped = publicState.players
                                .filter { stableRunnersByPlayer[it.id] != null && !it.eliminated }
                                .minByOrNull { player ->
                                    val pos = (animatedPositions[player.id] ?: player.position.toFloat())
                                        .coerceIn(0f, 30f)
                                    val center = demoTrackPosition(size.width.toFloat(), size.height.toFloat(), pos)
                                    val dx = tap.x - center.x
                                    val dy = tap.y - center.y
                                    dx * dx + dy * dy
                                }
                            if (tapped != null) {
                                val pos = (animatedPositions[tapped.id] ?: tapped.position.toFloat())
                                    .coerceIn(0f, 30f)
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
                    val boardScale = minOf(size.width / 2048f, size.height / 626f)
                    val boardWidth = 2048f * boardScale
                    val boardHeight = 626f * boardScale
                    val originX = (size.width - boardWidth) / 2f
                    val originY = (size.height - boardHeight) / 2f
                    drawRect(MagicalPalette.Panel)
                    boardImage?.let { image ->
                        drawImage(
                            image = image,
                            dstOffset = IntOffset(originX.roundToInt(), originY.roundToInt()),
                            dstSize = IntSize(boardWidth.roundToInt(), boardHeight.roundToInt())
                        )
                    }
    
                    val trackCenters = boardTrackCenters(size.width, size.height)
                    val activePlayers = publicState.players.filter { it.activeRunner != null && !it.eliminated }
                    val grouped = activePlayers.groupBy {
                        (animatedPositions[it.id] ?: it.position.toFloat()).roundToInt().coerceIn(0, 30)
                    }
                    grouped.forEach { (_, playersOnTile) ->
                        playersOnTile.forEachIndexed { stackIndex, player ->
                            val position = (animatedPositions[player.id] ?: player.position.toFloat())
                                .coerceIn(0f, 30f)
                            val low = position.toInt()
                            val high = (low + 1).coerceAtMost(30)
                            val fraction = position - low
                            val a = trackCenters[low]
                            val b = trackCenters[high]
                            val base = Offset(
                                a.x + (b.x - a.x) * fraction,
                                a.y + (b.y - a.y) * fraction
                            )
                            val spread = if (playersOnTile.size > 1) 17f * boardScale else 0f
                            val angle = stackIndex * 1.7f
                            val center = Offset(
                                base.x + cos(angle) * spread,
                                base.y + sin(angle) * spread
                            )
                            val runner = stableRunnersByPlayer[player.id] ?: player.activeRunner ?: return@forEachIndexed
                            val image = tokenPortraits[runner.id]
                            val frameSize = 162.36f * boardScale
                            if (image != null) {
                                val imageScale = minOf(
                                    frameSize / image.width.toFloat(),
                                    frameSize / image.height.toFloat()
                                )
                                val imageWidth = (image.width * imageScale).roundToInt()
                                val imageHeight = (image.height * imageScale).roundToInt()
                                // Mantém a orientação aprovada: direita até a casa 13,
                                // esquerda a partir da casa 14.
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
                                drawCircle(Color.White, frameSize * 0.30f, center)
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
                        val dieCenter = Offset(originX + 1024f * boardScale, originY + 313f * boardScale)
                        val dieSize = minOf(boardWidth, boardHeight) * 0.20f
                        rotate(if (isDieRolling) dieRotation else 0f, pivot = dieCenter) {
                            drawAnimatedDie(dieCenter, dieSize, displayedDie, isDieRolling)
                        }
                    }
                }
            }

            // The 2D die is part of its board Canvas. In AR that board Canvas
            // is intentionally absent, so draw the synchronized die in screen space
            // over the camera/GLB viewport instead.
            if (arMode && displayedDie in 1..6) {
                Canvas(Modifier.fillMaxSize()) {
                    val dieCenter = Offset(size.width * 0.5f, size.height * 0.5f)
                    val dieSize = minOf(size.width, size.height) * 0.22f
                    rotate(if (isDieRolling) dieRotation else 0f, pivot = dieCenter) {
                        drawAnimatedDie(dieCenter, dieSize, displayedDie, isDieRolling)
                    }
                }
            }

            if (
                animationEvent != null &&
                animationEvent.resolutionStage in setOf(
                    "POWER_REACTION",
                    "LANDING_EFFECT",
                    "TURN_FINALIZATION"
                ) &&
                animationEvent.headline.isNotBlank()
            ) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(8.dp)
                        .widthIn(max = 420.dp),
                    color = Color(0xEE172126),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD54F))
                ) {
                    MagicalText(
                        animationEvent.headline,
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            if (
                (playerState.isMyTurn || playerState.pendingPrompt != null) &&
                animationEvent == null &&
                (!publicState.isAnimating || playerState.pendingPrompt != null)
            ) {
                // Shared anchor for 2D and AR: keep turn controls at the lower-right
                // corner of the playable board viewport in both presentation modes.
                Card(
                    Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp).widthIn(max = 245.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE172126)),
                    border = androidx.compose.foundation.BorderStroke(2.dp, MagicalPalette.Yellow),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        MagicalText("SUA VEZ!", color = Color(0xFFFFD54F), fontWeight = FontWeight.Black)
                        when {
                            playerState.pendingRoll != null -> {
                                MagicalText("Resultado: ${playerState.pendingRoll}  •  ${playerState.rerollsLeft} rerrolagens", color = Color.White)
                                Button(onClick = { onPromptChoice("ACCEPT_ROLL") }, modifier = Modifier.fillMaxWidth()) { MagicalText("MANTER RESULTADO") }
                                if (playerState.rerollsLeft > 0) {
                                    OutlinedButton(
                                        onClick = {
                                            if (arMode && arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL)
                                                ArRaceSession.requestPhysicalDiceScan(true, playerState.pendingDoubleRocket)
                                            else onRollDice(true, playerState.pendingDoubleRocket, false)
                                        },
                                        enabled = !arMode || !arDiceSnapshot.physicalDiceScanRequested,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { MagicalText(if (arMode && arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL) "LER NOVO DADO" else "RERROLAR") }
                                }
                            }
                            playerState.pendingPrompt != null -> {
                                MagicalText(playerState.pendingPrompt!!.title, color = Color.White, fontSize = 12.sp)
                                playerState.pendingPrompt!!.choices.forEach { choice ->
                                    Button(onClick = { onPromptChoice(choice.id) }, modifier = Modifier.fillMaxWidth()) {
                                        MagicalText(choice.label, fontSize = 11.sp)
                                    }
                                }
                            }
                            else -> {
                                if (arMode) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Button(
                                            onClick = { ArRaceSession.setDiceInputMode(com.magicalathlete.p2p.ar.DiceInputMode.DIGITAL) },
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(containerColor = if (arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.DIGITAL) Color(0xFF38BDF8) else Color(0xFF334155)),
                                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)
                                        ) { MagicalText("DIGITAL", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                        Button(
                                            onClick = { ArRaceSession.setDiceInputMode(com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL) },
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(containerColor = if (arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL) Color(0xFF16A34A) else Color(0xFF334155)),
                                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)
                                        ) { MagicalText("FÍSICO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                    if (arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL) {
                                        MagicalText(arDiceSnapshot.physicalDiceStatus, color = Color(0xFFBAE6FD), fontSize = 10.sp, maxLines = 3)
                                    }
                                }
                                if ((playerState.effectiveRunnerId ?: playerState.activeRunner?.id) == "rocket_scientist") {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(doubleRocket, { doubleRocket = it })
                                        MagicalText("Dobrar movimento", color = Color.White, fontSize = 11.sp)
                                    }
                                }
                                Button(
                                    onClick = {
                                        if (arMode && arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL) {
                                            ArRaceSession.requestPhysicalDiceScan(false, doubleRocket)
                                        } else onRollDice(false, doubleRocket, false)
                                        doubleRocket = false
                                    },
                                    modifier = Modifier.fillMaxWidth().height(46.dp),
                                    enabled = !arMode || !arDiceSnapshot.physicalDiceScanRequested,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC928))
                                ) {
                                    MagicalText(
                                        if (arMode && arDiceSnapshot.diceInputMode == com.magicalathlete.p2p.ar.DiceInputMode.PHYSICAL) "📷 LER DADO PARADO" else "🎲 ROLAR DADO",
                                        color = Color(0xFF202020), fontWeight = FontWeight.Black
                                    )
                                }
                                if ((playerState.effectiveRunnerId ?: playerState.activeRunner?.id) == "legs") {
                                    OutlinedButton(onClick = { onRollDice(false, false, true) }, modifier = Modifier.fillMaxWidth()) {
                                        MagicalText("TROTE • MOVER 5")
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
            colors = CardDefaults.cardColors(containerColor = MagicalPalette.Panel),
            border = androidx.compose.foundation.BorderStroke(3.dp, Color.Black),
            shape = RoundedCornerShape(15.dp)
        ) {
            Column(Modifier.fillMaxSize().padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                MagicalText(if (isWildTrack) "WILD WILDS" else "MILD MILE", color = Color(0xFFFFD54F), fontWeight = FontWeight.Black, fontSize = 14.sp)
                MagicalText("Corrida ${publicState.raceNumber}/${publicState.maxRaces}", color = Color.LightGray, fontSize = 10.sp)
                Divider(color = Color.DarkGray)
                MagicalText("JOGADORES", color = MagicalPalette.Blue, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                publicState.players.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { selectedRunnerPlayerId = p.id }.padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val runnerImage = (stableRunnersByPlayer[p.id] ?: p.activeRunner)?.let { portraits[it.id] }
                        if (runnerImage != null) {
                            androidx.compose.foundation.Image(
                                bitmap = runnerImage,
                                contentDescription = p.activeRunner?.name,
                                modifier = Modifier.size(30.dp)
                            )
                        } else MagicalText((stableRunnersByPlayer[p.id] ?: p.activeRunner)?.icon ?: "🏃", fontSize = 20.sp)
                        Column(Modifier.weight(1f)) {
                            MagicalText("${p.name} (${(stableRunnersByPlayer[p.id] ?: p.activeRunner)?.name ?: "Sem corredor"})",
                                color = Color.White, fontSize = 9.sp, maxLines = 2)
                            val pos = (animatedPositions[p.id] ?: p.position.toFloat()).roundToInt()
                            MagicalText(if (p.eliminated) "Eliminado" else "Casa $pos • ${p.points} pts",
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
                        MagicalText("🎲 TESTAR DADO", color = Color(0xFF202020), fontWeight = FontWeight.Black, fontSize = 10.sp)
                    }
                }
                MagicalText("EVENTOS", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                // O painel é compacto: exibe somente os três eventos mais recentes.
                // O servidor armazena os eventos do mais novo para o mais antigo.
                publicState.logs.take(3)
                    .filterNot { entry ->
                        val diceResultEntry = entry.contains("rolou ") && entry.contains("🎲")
                        diceResultEntry && animationEvent?.dieValue != null &&
                            (isDieRolling || displayedDie != animationEvent.dieValue)
                    }
                    .take(3)
                    .forEach { entry ->
                        Surface(color = MagicalPalette.Paper, shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.Black),
                            modifier = Modifier.fillMaxWidth()) {
                            MagicalText(entry, color = MagicalPalette.Ink,
                                fontSize = 9.sp, lineHeight = 10.sp, maxLines = 3,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
                        }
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
                        MagicalText("CORREDORES", color = Color(0xFFFFD54F), fontWeight = FontWeight.Black)
                        TextButton(onClick = { selectedRunnerPlayerId = null }) { MagicalText("FECHAR") }
                    }
                    androidx.compose.foundation.lazy.LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(publicState.players.size) { index ->
                            val racer = publicState.players[index]
                            val runner = stableRunnersByPlayer[racer.id] ?: racer.activeRunner
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                MagicalText(
                                    racer.name,
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 12.sp
                                )
                                if (runner != null) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        RunnerCardItem(
                                            runner = runner,
                                            actionLabel = null,
                                            enabled = false,
                                            onClick = {},
                                            modifier = Modifier.width(240.dp)
                                        )
                                    }
                                } else {
                                    Surface(
                                        color = MagicalPalette.Panel,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        MagicalText(
                                            "Este jogador ainda não selecionou um corredor.",
                                            color = Color.White,
                                            modifier = Modifier.padding(12.dp)
                                        )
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

private fun boardTrackCenters(width: Float, height: Float): List<Offset> {
    // Coordenadas-base do percurso original, convertidas para a arte 2048 x 626.
    val scale = minOf(width / 2048f, height / 626f)
    val originX = (width - 2048f * scale) / 2f
    val originY = (height - 626f * scale) / 2f
    val xFactor = 2048f / 1852f
    val yFactor = 626f / 566f
    fun point(x: Float, y: Float) =
        Offset(originX + x * xFactor * scale, originY + y * yFactor * scale)
    return buildList(31) {
        add(point(205f, 102f)) // 0: START
        for (i in 0 until 12) add(point(456.5f + i * 117.55f, 102.5f)) // 1..12
        add(point(1749.5f, 222f)) // 13
        add(point(1749.5f, 344f)) // 14
        for (i in 0 until 15) add(point(1749.5f - i * 117.5f, 464f)) // 15..29
        add(point(104.5f, 303f)) // 30: chegada/pódio
    }
}

private fun demoTrackPosition(width: Float, height: Float, position: Float): Offset {
    val centers = boardTrackCenters(width, height)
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
    drawRoundRect(Color.Black, topLeft, Size(size, size), CornerRadius(size * 0.2f), style = Stroke(6f))
    drawRoundRect(MagicalPalette.Yellow, Offset(topLeft.x + 3f, topLeft.y + 3f),
        Size(size - 6f, size - 6f), CornerRadius(size * 0.18f), style = Stroke(3f))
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
                MagicalText("FECHAR", color = Color.White, fontWeight = FontWeight.Black)
            }
        }
    }
}

@Preview(name = "Tabuleiro - Corrida", showBackground = true, widthDp = 900, heightDp = 500)
@Composable
private fun RaceTableScreenPreview() {
    val context = LocalContext.current
    val audioManager = remember { GameAudioManager(context) }
    DisposableEffect(audioManager) { onDispose { audioManager.release() } }
    val runners = PreviewDataFactory.runners.take(4)
    val positions = listOf(3, 9, 16, 24)
    val players = PreviewDataFactory.players(4, positions = positions, points = listOf(20, 15, 10, 5))
    MagicalAthleteP2PTheme {
        RaceTableScreen(
            playerState = PrivatePlayerState(playerId = "preview-player-0", name = "Jogador 1", activeRunner = runners.first(), isMyTurn = true, position = 3),
            publicState = PublicGameState(
                phase = "RACING",
                raceNumber = 1,
                maxRaces = 4,
                currentTurnPlayerId = "preview-player-0",
                players = players,
                logs = listOf("Jogador 1 está pronto para rolar o dado.", "Jogador 2 avançou para a casa 9.", "A corrida está em andamento.")
            ),
            animationEvent = null,
            onAnimationFinished = {},
            onRollDice = { _, _, _ -> },
            onPromptChoice = {},
            audioManager = audioManager,
            demoMode = true
        )
    }
}
