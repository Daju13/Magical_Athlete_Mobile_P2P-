package com.magicalathlete.p2p.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Draft • Rodada ${publicState.draftRound}/4",
            color = Color(0xFFF59E0B),
            fontSize = 15.sp,
            fontWeight = FontWeight.Black
        )

        Surface(
            color = if (playerState.isMyDraftTurn) Color(0xFF14532D) else Color(0xFF1E293B),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = if (playerState.isMyDraftTurn)
                    "SUA VEZ! Escolha 1 corredor para sua equipe (${playerState.roster.size}/4)"
                else
                    "Aguardando ${activePicker?.name ?: "outro jogador"} escolher...",
                color = if (playerState.isMyDraftTurn) Color(0xFF86EFAC) else Color(0xFFCBD5E1),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)
            )
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(publicState.draftPool, key = { it.id }) { runner ->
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Escalação Secreta • Corrida ${playerState.raceNumber}/${playerState.maxRaces}",
            color = Color(0xFFF59E0B),
            fontSize = 20.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = if (alreadyChosen)
                "Você escolheu ${playerState.activeRunner?.icon} ${playerState.activeRunner?.name}. Aguardando os demais..."
            else
                "Escolha 1 corredor disponível da sua equipe para correr agora:",
            color = Color(0xFFCBD5E1),
            fontSize = 11.sp
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(playerState.roster, key = { it.id }) { runner ->
                val isUsed = playerState.usedRunnerIds.contains(runner.id)
                val isSelected = playerState.activeRunner?.id == runner.id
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            publicState.players.forEach { p ->
                Surface(
                    color = if (p.ready) Color(0xFF14532D) else Color(0xFF1E293B),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "${if (p.ready) "✅" else "⏳"} ${p.name}",
                        color = Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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
    onClick: () -> Unit
) {
    val accent = parseHexColor(runner.color)
    val context = LocalContext.current
    val portrait = remember(runner.id) {
        runCatching { context.assets.open("runners/${runner.id}.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF101820)),
        border = BorderStroke(3.dp, accent),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(5.dp)) {
            Box(
                Modifier.fillMaxWidth().height(148.dp)
                    .background(accent.copy(alpha = 0.18f), RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (portrait != null) {
                    Image(bitmap = portrait, contentDescription = runner.name,
                        modifier = Modifier.fillMaxSize().padding(7.dp), contentScale = ContentScale.Fit)
                } else Text(runner.icon, fontSize = 54.sp)
            }
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(bottomStart = 15.dp, bottomEnd = 15.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(runner.name, color = Color.Black, fontWeight = FontWeight.Black, fontSize = 18.sp)
                    Text(runner.powerTitle, color = accent, fontWeight = FontWeight.Black, fontSize = 11.sp)
                    Text(runner.ability, color = Color(0xFF202020), fontSize = 11.sp, lineHeight = 14.sp,
                        minLines = 3)
                    if (actionLabel != null) {
                        Button(
                            onClick = onClick,
                            enabled = enabled,
                            colors = ButtonDefaults.buttonColors(containerColor = accent),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 7.dp)
                        ) {
                            Text(actionLabel.uppercase(), color = Color(0xFF101010),
                                fontWeight = FontWeight.Black, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
