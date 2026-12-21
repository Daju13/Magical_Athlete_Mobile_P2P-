package com.magicalathlete.p2p.ui

import androidx.compose.ui.tooling.preview.Preview
import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.RunnersPool
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState

@Composable
fun RacingControlScreen(
    playerState: PrivatePlayerState,
    publicState: PublicGameState,
    onRollDice: (isReroll: Boolean, doubleRocket: Boolean, jogLegs: Boolean) -> Unit,
    onPromptChoice: (String) -> Unit,
    onOpenBoard: () -> Unit
) {
    var doubleRocket by remember { mutableStateOf(false) }
    val activeTurnPlayer = publicState.players.find { it.id == publicState.currentTurnPlayerId }
    val effId = playerState.effectiveRunnerId ?: playerState.activeRunner?.id

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MagicalPalette.Ink)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            color = if (playerState.isMyTurn) Color(0xFF14532D) else MagicalPalette.Panel,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    MagicalText(
                        text = if (playerState.isMyTurn) "SEU TURNO DE CORRER!"
                        else "Turno de ${activeTurnPlayer?.name ?: "..."}",
                        color = if (playerState.isMyTurn) Color(0xFF86EFAC) else Color(0xFFF8FAFC),
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                    MagicalText(
                        text = "Sua posição: Casa ${playerState.position}/${publicState.trackLength}",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
                Button(
                    onClick = onOpenBoard,
                    colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Blue)
                ) {
                    MagicalText("Ver Pista", color = MagicalPalette.Ink, fontWeight = FontWeight.Black)
                }
            }
        }

        playerState.activeRunner?.let { runner ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                RunnerCardItem(
                    runner = runner,
                    actionLabel = null,
                    enabled = false,
                    onClick = {}
                )
            }
        }

        val prompt = playerState.pendingPrompt
        val pendingRoll = playerState.pendingRoll
        if (playerState.isMyTurn && pendingRoll != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF164E63)),
                border = BorderStroke(1.5.dp, Color(0xFF38BDF8)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MagicalText(
                        text = "🎲 Resultado atual: $pendingRoll",
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                        fontSize = 20.sp
                    )
                    MagicalText(
                        text = "${playerState.rerollsLeft} rerrolagem(ns) restante(s). Você pode manter o resultado ou tentar novamente.",
                        color = Color(0xFFBAE6FD),
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = { onPromptChoice("ACCEPT_ROLL") },
                        colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Green),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MagicalText("✓ MANTER RESULTADO", color = Color(0xFF052E16), fontWeight = FontWeight.Black)
                    }
                    if (playerState.rerollsLeft > 0) {
                        OutlinedButton(
                            onClick = { onRollDice(true, playerState.pendingDoubleRocket, false) },
                            border = BorderStroke(1.5.dp, Color(0xFF38BDF8)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            MagicalText("🔄 Rerrolar (${playerState.rerollsLeft} restante)", color = Color(0xFFBAE6FD))
                        }
                    }
                }
            }
        } else if (prompt != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF312E81)),
                border = BorderStroke(1.5.dp, Color(0xFFA5B4FC)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MagicalText(
                        text = prompt.title,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    prompt.choices.forEach { choice ->
                        Button(
                            onClick = { onPromptChoice(choice.id) },
                            colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Yellow),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            MagicalText(
                                text = choice.label,
                                color = Color(0xFF0F172A),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        } else if (playerState.isMyTurn) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (effId == "rocket_scientist") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = doubleRocket, onCheckedChange = { doubleRocket = it })
                        MagicalText("🚀 CABUM! Dobrar dado (você cai após mover)", color = Color(0xFFFDA4AF), fontSize = 13.sp)
                    }
                }

                Button(
                    onClick = {
                        onRollDice(false, doubleRocket, false)
                        doubleRocket = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    MagicalText(
                        text = "🎲 ROLAR DADO",
                        color = Color(0xFF0F172A),
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                }

                if (effId == "legs") {
                    OutlinedButton(
                        onClick = { onRollDice(false, false, true) },
                        border = BorderStroke(1.5.dp, Color(0xFFFDBA74)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        MagicalText("🦵 TROTE (Mover 5 casas sem rolar)", color = Color(0xFFFDBA74), fontWeight = FontWeight.Bold)
                    }
                }

            }
        }

        MagicalText("Eventos da Corrida:", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(publicState.logs.take(3)) { logLine ->
                MagicalText(
                    text = logLine,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun PodiumScreen(
    publicState: PublicGameState,
    isHost: Boolean,
    onNextRace: () -> Unit,
    onResetLobby: () -> Unit
) {
    val sortedStandings = publicState.players.sortedByDescending { it.points }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MagicalPalette.Ink)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MagicalText(
            text = if (publicState.phase == "GAME_OVER") "🏆 PÓDIO FINAL DO CAMPEONATO"
            else "🏁 RESULTADO DA CORRIDA ${publicState.raceNumber}/${publicState.maxRaces}",
            color = Color(0xFFF59E0B),
            fontSize = 20.sp,
            fontWeight = FontWeight.Black
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(sortedStandings) { p ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            MagicalText(p.name, color = MagicalPalette.White, fontWeight = FontWeight.Black, fontSize = 16.sp)
                            MagicalText(
                                text = "${p.activeRunner?.icon ?: ""} ${p.activeRunner?.name ?: ""} • ${
                                    when (p.finishedRank) {
                                        1 -> "🥇 1º Lugar"
                                        2 -> "🥈 2º Lugar"
                                        else -> "Casa ${p.position}"
                                    }
                                }",
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp
                            )
                        }
                        MagicalText(
                            text = "${p.points} pts",
                            color = Color(0xFF38BDF8),
                            fontWeight = FontWeight.Black,
                            fontSize = 18.sp
                        )
                    }
                }
            }
        }

        if (isHost) {
            if (publicState.phase == "FINISHED") {
                Button(
                    onClick = onNextRace,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    MagicalText(
                        text = if (publicState.raceNumber >= publicState.maxRaces)
                            "VER CAMPEÃO FINAL"
                        else
                            "PRÓXIMA CORRIDA (${publicState.raceNumber + 1}/${publicState.maxRaces})",
                        color = Color(0xFF0F172A),
                        fontWeight = FontWeight.Black
                    )
                }
            } else {
                Button(
                    onClick = onResetLobby,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    MagicalText("VOLTAR PARA A SALA", color = Color(0xFF0F172A), fontWeight = FontWeight.Black)
                }
            }
        }
    }
}

@Preview(name = "Corrida - Controles do jogador", showBackground = true, widthDp = 400, heightDp = 850)
@Composable
private fun RacingControlScreenPreview() {
    val runners = RunnersPool.ALL.take(4)
    val positions = listOf(5, 11, 17, 23)
    val players = runners.mapIndexed { index, runner ->
        PublicPlayerInfo(
            id = "preview-player-$index",
            name = "Jogador ${index + 1}",
            points = (4 - index) * 5,
            position = positions[index],
            activeRunner = runner,
            isHost = index == 0
        )
    }
    MagicalAthleteP2PTheme {
        RacingControlScreen(
            playerState = PrivatePlayerState(
                playerId = "preview-player-0",
                name = "Jogador 1",
                activeRunner = runners.first(),
                effectiveRunnerId = runners.first().id,
                position = 5,
                isMyTurn = true,
                rerollsLeft = 1
            ),
            publicState = PublicGameState(
                phase = "RACING",
                raceNumber = 2,
                maxRaces = 4,
                currentTurnPlayerId = "preview-player-0",
                players = players,
                logs = listOf("Jogador 1 iniciou seu turno.", "Jogador 2 avançou 3 casas.", "A disputa segue equilibrada.")
            ),
            onRollDice = { _, _, _ -> },
            onPromptChoice = {},
            onOpenBoard = {}
        )
    }
}

@Preview(name = "Corrida - Pódio final", showBackground = true, widthDp = 400, heightDp = 850)
@Composable
private fun PodiumScreenPreview() {
    val runners = RunnersPool.ALL.take(4)
    val points = listOf(42, 31, 24, 16)
    val players = runners.mapIndexed { index, runner ->
        PublicPlayerInfo(
            id = "preview-player-$index",
            name = "Jogador ${index + 1}",
            points = points[index],
            position = 30 - index,
            activeRunner = runner,
            finishedRank = index + 1,
            isHost = index == 0
        )
    }
    MagicalAthleteP2PTheme {
        PodiumScreen(
            publicState = PublicGameState(phase = "GAME_OVER", raceNumber = 4, maxRaces = 4, players = players, raceFinishers = players),
            isHost = true,
            onNextRace = {},
            onResetLobby = {}
        )
    }
}
