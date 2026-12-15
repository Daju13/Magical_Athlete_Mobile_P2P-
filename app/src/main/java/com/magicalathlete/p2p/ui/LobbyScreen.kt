package com.magicalathlete.p2p.ui

import android.net.wifi.p2p.WifiP2pDevice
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
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.network.WifiDirectUiState

@Composable
fun LobbyConnectScreen(
    p2pState: WifiDirectUiState,
    connectionError: String?,
    networkStatus: String,
    onCreateHost: (String) -> Unit,
    onDiscoverHosts: () -> Unit,
    onConnectToPeer: (WifiP2pDevice, String) -> Unit,
    onConnectViaNetwork: (String, String, String) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onOpenUpdates: () -> Unit
) {
    var playerName by remember { mutableStateOf("") }
    var hostSsid by remember { mutableStateOf("") }
    var hostPassphrase by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "MAGICAL ATHLETE",
            color = Color(0xFFF59E0B),
            fontSize = 26.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "Modo P2P • Wi-Fi Direct (Sem PC e sem TV)",
            color = Color(0xFF94A3B8),
            fontSize = 13.sp
        )

        OutlinedButton(
            onClick = onOpenUpdates,
            border = BorderStroke(1.5.dp, Color(0xFF4ADE80)),
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = "ATUALIZAR APLICATIVO",
                color = Color(0xFF4ADE80),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }

        OutlinedTextField(
            value = playerName,
            onValueChange = { playerName = it },
            label = { Text("Seu Nome / Apelido") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Status Wi-Fi Direct",
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Text(
                    text = p2pState.statusMessage,
                    color = Color(0xFFE2E8F0),
                    fontSize = 13.sp
                )
                if (networkStatus.isNotBlank()) {
                    Text(networkStatus, color = Color(0xFF7DD3FC), fontSize = 12.sp)
                }
                if (!connectionError.isNullOrBlank()) {
                    Text(
                        text = connectionError,
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp
                    )
                }
            }
        }

        OutlinedButton(
            onClick = onCopyDiagnostics,
            border = BorderStroke(1.dp, Color(0xFFA78BFA)),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = "COPIAR RELATÓRIO DE DIAGNÓSTICO",
                color = Color(0xFFA78BFA),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }

        val nameValid = playerName.trim().isNotEmpty()

        Button(
            onClick = { onCreateHost(playerName) },
            enabled = nameValid && p2pState.isSupported,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = "CRIAR SALA (ESTE CELULAR É O HOST)",
                color = Color(0xFF0F172A),
                fontWeight = FontWeight.Black,
                fontSize = 13.sp
            )
        }

        OutlinedButton(
            onClick = onDiscoverHosts,
            enabled = nameValid && p2pState.isSupported,
            border = BorderStroke(1.5.dp, Color(0xFF38BDF8)),
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = "PROCURAR SALAS PRÓXIMAS (CLIENTE)",
                color = Color(0xFF38BDF8),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }

        Text(
            text = "ENTRAR NA SALA PELO WI-FI DIRECT",
            color = Color(0xFF4ADE80),
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp
        )
        OutlinedTextField(
            value = hostSsid,
            onValueChange = { hostSsid = it },
            label = { Text("Rede / SSID informado pelo Host") },
            placeholder = { Text("DIRECT-...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = hostPassphrase,
            onValueChange = { hostPassphrase = it },
            label = { Text("Senha da rede do Host") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            onClick = { onConnectViaNetwork(hostSsid.trim(), hostPassphrase, playerName.trim()) },
            enabled = nameValid && hostSsid.trim().isNotEmpty() && hostPassphrase.isNotEmpty(),
            border = BorderStroke(1.dp, Color(0xFF4ADE80)),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = "SOLICITAR CONEXÃO À REDE DO HOST",
                color = Color(0xFF4ADE80),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }

        if (p2pState.peers.isNotEmpty()) {
            Text(
                text = "Aparelhos encontrados:",
                color = Color(0xFFCBD5E1),
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(p2pState.peers) { device ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = device.deviceName.ifBlank { "Dispositivo Android" },
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = device.deviceAddress,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = { onConnectToPeer(device, playerName) },
                                enabled = nameValid
                            ) {
                                Text("Conectar", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WaitingLobbyScreen(
    publicState: PublicGameState,
    isHost: Boolean,
    groupPassphrase: String,
    networkName: String,
    onStartGame: () -> Unit,
    onBackToHome: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Sala de Espera (${publicState.players.size}/5)",
            color = Color(0xFFF59E0B),
            fontSize = 22.sp,
            fontWeight = FontWeight.Black
        )

        if (isHost && networkName.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Grupo Wi-Fi Direct ativo:", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Rede: $networkName", color = Color.White, fontSize = 13.sp)
                    if (groupPassphrase.isNotBlank()) {
                        Text("Senha: $groupPassphrase", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(publicState.players) { player ->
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
                        Text(
                            text = player.name,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (player.isHost) "HOST" else "PRONTO",
                            color = if (player.isHost) Color(0xFFF59E0B) else Color(0xFF4ADE80),
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        if (isHost) {
            OutlinedButton(
                onClick = onBackToHome,
                border = BorderStroke(1.dp, Color(0xFFFCA5A5)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "VOLTAR À HOME • ENCERRAR SALA",
                    color = Color(0xFFFCA5A5),
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            Button(
                onClick = onStartGame,
                enabled = publicState.players.size >= 2,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (publicState.players.size >= 2)
                        "INICIAR CAMPEONATO (${publicState.players.size} JOGADORES)"
                    else
                        "AGUARDANDO PELOS MENOS 2 JOGADORES...",
                    color = Color(0xFF0F172A),
                    fontWeight = FontWeight.Black
                )
            }
        } else {
            Text(
                text = "Aguardando o Host iniciar a partida...",
                color = Color(0xFF94A3B8),
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
    }
}
