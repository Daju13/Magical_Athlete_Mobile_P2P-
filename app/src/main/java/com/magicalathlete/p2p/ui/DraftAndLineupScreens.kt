package com.magicalathlete.p2p.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Draft • Rodada ${publicState.draftRound}/4",
            color = Color(0xFFF59E0B),
            fontSize = 20.sp,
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
                modifier = Modifier.padding(12.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
            fontSize = 13.sp
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (portrait != null) {
                Image(bitmap = portrait, contentDescription = runner.name, modifier = Modifier.size(64.dp), contentScale = ContentScale.Fit)
            } else {
                Text(text = runner.icon, fontSize = 28.sp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = runner.name,
                    color = accent,
                    fontWeight = FontWeight.Black,
                    fontSize = 16.sp
                )
                Text(
                    text = runner.powerTitle,
                    color = Color(0xFFF8FAFC),
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
                Text(
                    text = runner.ability,
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            if (actionLabel != null) {
                Button(
                    onClick = onClick,
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = actionLabel,
                        color = Color(0xFF0F172A),
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
