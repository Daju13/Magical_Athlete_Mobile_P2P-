package com.magicalathlete.p2p.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.magicalathlete.p2p.audio.GameAudioManager
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.network.WifiDirectUiState
import org.json.JSONObject
import java.security.SecureRandom

private const val WIFI_QR_TYPE = "magical-athlete-wifi"

@Composable
fun LobbyConnectScreen(
    p2pState: WifiDirectUiState,
    connectionError: String?,
    networkStatus: String,
    audioManager: GameAudioManager,
    onCreateHost: (String, String, String) -> Unit,
    onConnectViaNetwork: (String, String, String) -> Unit
) {
    val context = LocalContext.current
    var playerName by remember { mutableStateOf("Jogador") }
    var hostSsid by remember { mutableStateOf("DIRECT-MA-${randomCode(4)}") }
    var hostPassphrase by remember { mutableStateOf(randomCode(12)) }
    var clientSsid by remember { mutableStateOf("") }
    var clientPassphrase by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    var showUpdater by remember { mutableStateOf(false) }
    var showBoardPreview by remember { mutableStateOf(false) }
    var showAudioSettings by remember { mutableStateOf(false) }

    val hostSsidValid = Regex("^DIRECT-[A-Za-z0-9]{2}[A-Za-z0-9_-]{0,23}$").matches(hostSsid.trim())
    val hostPassValid = hostPassphrase.length in 8..63 && hostPassphrase.all { it.code in 33..126 }
    val nameValid = playerName.trim().isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { viewContext: android.content.Context ->
                    android.widget.ImageView(viewContext).apply {
                        setImageResource(com.magicalathlete.p2p.R.mipmap.ic_launcher)
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        contentDescription = "Ícone do Magical Athlete"
                    }
                },
                modifier = Modifier.size(42.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "Magical Athlete",
                color = Color(0xFFF59E0B),
                fontSize = 23.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Text(
                        text = "⋮",
                        color = Color(0xFFCBD5E1),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Mostrar tabuleiro e dado (prévia)") },
                        onClick = {
                            menuExpanded = false
                            showBoardPreview = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Configurações de áudio") },
                        onClick = {
                            menuExpanded = false
                            showAudioSettings = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Atualizar aplicativo") },
                        onClick = {
                            menuExpanded = false
                            showUpdater = true
                        }
                    )
                }
            }
        }

        OutlinedTextField(
            value = playerName,
            onValueChange = { playerName = it },
            label = { Text("Nome / apelido") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedButton(
            onClick = {
                GmsBarcodeScanning.getClient(context).startScan()
                    .addOnSuccessListener { barcode ->
                        val raw = barcode.rawValue.orEmpty()
                        val data = runCatching { JSONObject(raw) }.getOrNull()
                        val valid = data != null &&
                            data.optString("type") == WIFI_QR_TYPE &&
                            data.optInt("version", 0) == 1 &&
                            data.optString("ssid").isNotBlank() &&
                            data.optString("password").length in 8..63
                        if (valid && data != null) {
                            clientSsid = data.optString("ssid")
                            clientPassphrase = data.optString("password")
                            Toast.makeText(context, "Dados do Host preenchidos pelo QR Code.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "QR Code inválido. Digite SSID e senha manualmente.", Toast.LENGTH_LONG).show()
                        }
                    }
                    .addOnFailureListener {
                        Toast.makeText(context, "Não foi possível abrir o leitor. Use o preenchimento manual.", Toast.LENGTH_LONG).show()
                    }
            },
            border = BorderStroke(1.dp, Color(0xFF4ADE80)),
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("ESCANEAR QR CODE DO HOST", color = Color(0xFF4ADE80), fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }

        OutlinedTextField(
            value = clientSsid,
            onValueChange = { clientSsid = it },
            label = { Text("SSID da rede") },
            placeholder = { Text("DIRECT-MA-...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = clientPassphrase,
            onValueChange = { clientPassphrase = it },
            label = { Text("Senha da rede") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = { onConnectViaNetwork(clientSsid.trim(), clientPassphrase, playerName.trim()) },
            enabled = nameValid && clientSsid.trim().isNotEmpty() && clientPassphrase.length in 8..63,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("SOLICITAR CONEXÃO AO HOST", color = Color(0xFF0F172A), fontWeight = FontWeight.Black, fontSize = 13.sp)
        }

        /*Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("STATUS DA CONEXÃO", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(p2pState.statusMessage, color = Color(0xFFE2E8F0), fontSize = 13.sp)
                if (networkStatus.isNotBlank()) Text(networkStatus, color = Color(0xFF7DD3FC), fontSize = 12.sp)
                if (!connectionError.isNullOrBlank()) Text(connectionError, color = Color(0xFFFCA5A5), fontSize = 12.sp)
            }
        }*/

        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CRIAR SALA • HOST", color = Color(0xFFF59E0B), fontWeight = FontWeight.Black, fontSize = 14.sp)
                Text(
                    "Use esta opção para criar uma sala neste celular. Os outros jogadores entram pelo QR Code ou pelos dados da rede.",
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = hostSsid,
                    onValueChange = { hostSsid = it },
                    label = { Text("SSID da sala") },
                    supportingText = { Text(if (hostSsidValid) "${hostSsid.length}/32 caracteres" else "Formato inválido. Exemplo: DIRECT-MA-JOGO") },
                    isError = !hostSsidValid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hostPassphrase,
                    onValueChange = { hostPassphrase = it },
                    label = { Text("Senha da rede (8 a 63 caracteres)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onCreateHost(playerName.trim(), hostSsid.trim(), hostPassphrase) },
                    enabled = nameValid && p2pState.isSupported && hostSsidValid && hostPassValid,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("CRIAR SALA NESTE CELULAR", color = Color(0xFF0F172A), fontWeight = FontWeight.Black, fontSize = 13.sp)
                }
                if (!hostPassValid) {
                    Text("A senha deve conter de 8 a 63 caracteres ASCII imprimíveis.", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }
            }
        }
    }

    if (showBoardPreview) {
        BoardDemoPreview(onDismiss = { showBoardPreview = false })
    }

    if (showAudioSettings) {
        AudioSettingsDialog(audioManager, onDismiss = { showAudioSettings = false })
    }

    if (showUpdater) {
        AlertDialog(
            onDismissRequest = { showUpdater = false },
            title = { Text("Atualizar aplicativo") },
            text = { Column { AppUpdateButton() } },
            confirmButton = {
                TextButton(onClick = { showUpdater = false }) { Text("FECHAR") }
            },
            containerColor = Color(0xFF1E293B),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFCBD5E1)
        )
    }
}


@Composable
private fun AudioSettingsDialog(audioManager: GameAudioManager, onDismiss: () -> Unit) {
    var enabled by remember { mutableStateOf(audioManager.isEnabled()) }
    var diceVolume by remember { mutableFloatStateOf(audioManager.getDiceVolume()) }
    var movementVolume by remember { mutableFloatStateOf(audioManager.getMovementVolume()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configurações de áudio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Efeitos sonoros", modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = {
                        enabled = it
                        audioManager.setEnabled(it)
                    })
                }
                Text("Volume do dado: ${(diceVolume * 100).toInt()}%")
                Slider(value = diceVolume, onValueChange = {
                    diceVolume = it
                    audioManager.setDiceVolume(it)
                })
                Text("Volume da movimentação: ${(movementVolume * 100).toInt()}%")
                Slider(value = movementVolume, onValueChange = {
                    movementVolume = it
                    audioManager.setMovementVolume(it)
                })
                Text("Os sons atuais são efeitos provisórios originais.", color = Color(0xFF94A3B8), fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("FECHAR") } },
        containerColor = Color(0xFF1E293B),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFCBD5E1)
    )
}

@Composable
fun WaitingLobbyScreen(
    publicState: PublicGameState,
    isHost: Boolean,
    groupPassphrase: String,
    networkName: String,
    audioManager: GameAudioManager,
    onStartGame: () -> Unit,
    onBackToHome: () -> Unit
) {
    var showAudioSettings by remember { mutableStateOf(false) }
    val qrBitmap = remember(networkName, groupPassphrase) {
        if (isHost && networkName.isNotBlank() && groupPassphrase.isNotBlank()) {
            createWifiQrBitmap(networkName, groupPassphrase)
        } else null
    }

    // Use one LazyColumn for the entire screen. Nesting it inside verticalScroll
    // gives the lazy list infinite height constraints and crashes during measure.
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Sala de Espera (${publicState.players.size}/5)",
                    color = Color(0xFFF59E0B),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black
                )
                TextButton(onClick = { showAudioSettings = true }) {
                    Text("ÁUDIO", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                }
            }
        }

        if (isHost && networkName.isNotBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = "QR Code com SSID e senha da sala",
                                modifier = Modifier.size(112.dp),
                                contentScale = ContentScale.Fit
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("REDE DO HOST", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("SSID: $networkName", color = Color.White, fontSize = 12.sp)
                            Text("Senha: $groupPassphrase", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            Text(
                                "Escaneie o QR no aparelho cliente ou digite os dados manualmente.",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }

        items(publicState.players) { player ->
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(player.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        if (player.isHost) "HOST" else "PRONTO",
                        color = if (player.isHost) Color(0xFFF59E0B) else Color(0xFF4ADE80),
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                }
            }
        }

        item {
            if (isHost) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onBackToHome,
                        border = BorderStroke(1.dp, Color(0xFFFCA5A5)),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            "VOLTAR À HOME • ENCERRAR SALA",
                            color = Color(0xFFFCA5A5),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = onStartGame,
                        enabled = publicState.players.size >= 2,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            if (publicState.players.size >= 2) "INICIAR CAMPEONATO (${publicState.players.size} JOGADORES)"
                            else "AGUARDANDO PELOS MENOS 2 JOGADORES...",
                            color = Color(0xFF0F172A),
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            } else {
                Text(
                    "Aguardando o Host iniciar a partida...",
                    color = Color(0xFF94A3B8),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }

    if (showAudioSettings) {
        AudioSettingsDialog(audioManager, onDismiss = { showAudioSettings = false })
    }
}

private fun createWifiQrBitmap(ssid: String, passphrase: String): Bitmap? = runCatching {
    val payload = JSONObject()
        .put("type", WIFI_QR_TYPE)
        .put("version", 1)
        .put("ssid", ssid)
        .put("password", passphrase)
        .toString()
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 480, 480, hints)
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
            }
        }
    }
}.getOrNull()

private fun randomCode(length: Int): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    val random = SecureRandom()
    return buildString(length) {
        repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
    }
}
