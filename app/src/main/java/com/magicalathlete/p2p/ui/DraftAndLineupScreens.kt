package com.magicalathlete.p2p.ui

import androidx.compose.ui.tooling.preview.Preview
import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.RunnersPool
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.model.Runner

@Composable
fun DraftScreen(
    playerState: PrivatePlayerState,
    publicState: PublicGameState,
    onPickRunner: (String) -> Unit
) {
    val activePicker = publicState.players.find { it.id == publicState.currentDraftPlayerId }
    val context = LocalContext.current
    LaunchedEffect(playerState.isMyDraftTurn) {
        if (playerState.isMyDraftTurn) {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(180L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            }
        }
    }
    val otherPlayers = publicState.players.filter { it.id != playerState.playerId }
    val observedDraftPicks = remember { mutableStateOf<Map<String, Set<String>>?>(null) }
    val latestPickNotification = remember { mutableStateOf<Pair<String, Runner>?>(null) }
    val draftPickSignature = otherPlayers.associate { player ->
        player.id to player.draftedRunners.map { it.id }.toSet()
    }

    LaunchedEffect(draftPickSignature) {
        val previous = observedDraftPicks.value
        if (previous != null) {
            val newPick = otherPlayers.firstNotNullOfOrNull { player ->
                val addedRunner = player.draftedRunners.firstOrNull { runner ->
                    runner.id !in (previous[player.id] ?: emptySet())
                }
                addedRunner?.let { player.name to it }
            }
            if (newPick != null) latestPickNotification.value = newPick
        }
        observedDraftPicks.value = draftPickSignature
    }

    LaunchedEffect(latestPickNotification.value) {
        val notification = latestPickNotification.value ?: return@LaunchedEffect
        delay(5_000)
        if (latestPickNotification.value == notification) {
            latestPickNotification.value = null
        }
    }

    Box(Modifier.fillMaxSize().background(MagicalPalette.Ink)) {
      Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        MagicalText(
            text = "Draft • Rodada ${publicState.draftRound}/4",
            color = MagicalPalette.Yellow,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black
        )

        Surface(
            color = if (playerState.isMyDraftTurn) Color(0xFF14532D) else MagicalPalette.Panel,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            MagicalText(
                text = if (playerState.isMyDraftTurn)
                    "SUA VEZ! Escolha 1 corredor para sua equipe (${playerState.roster.size}/4)"
                else
                    "Aguardando ${activePicker?.name ?: "outro jogador"} escolher...",
                color = if (playerState.isMyDraftTurn) Color(0xFF86EFAC) else Color(0xFFCBD5E1),
                fontWeight = FontWeight.Bold,
                fontSize = 7.sp,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 240.dp),
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(publicState.draftPool, key = { it.id }) { runner ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    RunnerCardItem(
                        runner = runner,
                        actionLabel = if (playerState.isMyDraftTurn) "Recrutar" else null,
                        enabled = playerState.isMyDraftTurn,
                        onClick = { onPickRunner(runner.id) }
                    )
                }
            }
        }
      }

      latestPickNotification.value?.let { (playerName, runner) ->
          Surface(
              modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).widthIn(max = 190.dp),
              color = Color(0xEE172126),
              shape = RoundedCornerShape(10.dp),
              border = BorderStroke(1.dp, MagicalPalette.Yellow),
              shadowElevation = 6.dp
          ) {
              Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                  MagicalText("${playerName} escolheu", color = MagicalPalette.Yellow, fontSize = 8.sp, fontWeight = FontWeight.Black)
                  MagicalText("${runner.icon} ${runner.name}", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
              }
          }
      }
    }
}

@Composable
fun LineupSelectScreen(
    playerState: PrivatePlayerState,
    publicState: PublicGameState,
    onSelectRunner: (String) -> Unit
) {
    val alreadyChosen = playerState.activeRunner != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MagicalPalette.Ink)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        MagicalText(
            text = "Escalação Secreta • Corrida ${playerState.raceNumber}/${playerState.maxRaces}",
            color = Color(0xFFF59E0B),
            fontSize = 11.sp,
            fontWeight = FontWeight.Black
        )
        MagicalText(
            text = if (alreadyChosen)
                "Você escolheu ${playerState.activeRunner?.icon} ${playerState.activeRunner?.name}. Aguardando os demais..."
            else
                "Escolha 1 corredor disponível da sua equipe para correr agora:",
            color = Color(0xFFCBD5E1),
            fontSize = 6.sp,
            maxLines = 2
        )
        MagicalText(
            text = "${publicState.players.count { it.ready }}/${publicState.players.size} jogadores prontos",
            color = Color(0xFF94A3B8),
            fontSize = 6.sp,
            fontWeight = FontWeight.Medium
        )

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 240.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(playerState.roster, key = { it.id }) { runner ->
                val isUsed = playerState.usedRunnerIds.contains(runner.id)
                val isSelected = playerState.activeRunner?.id == runner.id
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    RunnerCardItem(
                        runner = runner,
                        actionLabel = when {
                            isSelected -> "Selecionado"
                            isUsed -> "Já correu"
                            alreadyChosen -> null
                            else -> "Escalar"
                        },
                        enabled = !isUsed && !alreadyChosen,
                        onClick = { onSelectRunner(runner.id) }
                    )
                }
            }
        }
    }
}

@Composable
fun RunnerCardItem(
    runner: Runner,
    actionLabel: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.width(240.dp)
) {
    val accent = parseHexColor(runner.color)
    val context = LocalContext.current
    val portrait = remember(runner.id) {
        runCatching {
            context.assets.open("runners/${runner.id}.png")
                .use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
        }.getOrNull()
    }

    // Moldura multicamadas inspirada diretamente nas cartas físicas do jogo.
    Box(
        modifier = modifier
            .aspectRatio(0.716f)
            .background(Color.Black, RoundedCornerShape(22.dp))
            .padding(3.dp)
            .background(Color(0xFFFF6BCB), RoundedCornerShape(20.dp))
            .padding(3.dp)
            .background(Color(0xFFFFB52E), RoundedCornerShape(18.dp))
            .padding(3.dp)
            .background(Color(0xFF62D5E8), RoundedCornerShape(16.dp))
            .padding(3.dp)
            .background(Color.Black, RoundedCornerShape(13.dp))
            .padding(4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFFF7A18), RoundedCornerShape(10.dp))
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.59f)
                    .background(accent, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (portrait != null) {
                    Image(
                        bitmap = portrait,
                        contentDescription = runner.name,
                        modifier = Modifier.fillMaxSize().padding(top = 25.dp, start = 5.dp, end = 5.dp, bottom = 3.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    MagicalText(runner.icon, fontSize = 54.sp)
                }
                Surface(
                    color = Color(0xCC65C8E8),
                    shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                ) {
                    MagicalText(
                        runner.name,
                        color = Color.Black,
                        fontWeight = FontWeight.Black,
                        fontSize = 15.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                    )
                }
            }

            Surface(
                color = Color.White,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
                modifier = Modifier.fillMaxWidth().weight(0.41f)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MagicalText(
                        runner.powerTitle.uppercase(),
                        color = accent,
                        fontWeight = FontWeight.Black,
                        fontSize = 9.sp,
                        maxLines = 1
                    )
                    MagicalText(
                        runner.ability,
                        color = Color(0xFF171717),
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        minLines = 3,
                        maxLines = 4
                    )
                    if (actionLabel != null) {
                        Button(
                            onClick = onClick,
                            enabled = enabled,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF65C8E8)),
                            modifier = Modifier.fillMaxWidth().height(27.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                        ) {
                            MagicalText(
                                actionLabel.uppercase(),
                                color = Color.Black,
                                fontWeight = FontWeight.Black,
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(name = "Draft - Seleção de corredores", showBackground = true, widthDp = 400, heightDp = 850)
@Composable
private fun DraftScreenPreview() {
    val runners = PreviewDataFactory.runners
    MagicalAthleteP2PTheme {
        DraftScreen(
            playerState = PrivatePlayerState(playerId = "preview-player-1", name = "Jogador 1", isMyDraftTurn = true, roster = runners.take(3)),
            publicState = PublicGameState(phase = "DRAFT", draftRound = 2, currentDraftPlayerId = "preview-player-1", draftPool = runners, players = PreviewDataFactory.players()),
            onPickRunner = {}
        )
    }
}

@Preview(name = "Lineup - Escalação secreta", showBackground = true, widthDp = 400, heightDp = 850)
@Composable
private fun LineupSelectScreenPreview() {
    val runners = PreviewDataFactory.runners
    MagicalAthleteP2PTheme {
        LineupSelectScreen(
            playerState = PrivatePlayerState(playerId = "preview-player-1", name = "Jogador 1", phase = "LINEUP", raceNumber = 2, maxRaces = 4, roster = runners, usedRunnerIds = listOf(runners[0].id)),
            publicState = PublicGameState(phase = "LINEUP", raceNumber = 2, players = PreviewDataFactory.players()),
            onSelectRunner = {}
        )
    }
}
