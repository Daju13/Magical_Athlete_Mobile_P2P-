package com.magicalathlete.p2p.ui

import androidx.compose.ui.tooling.preview.Preview
import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.RunnersPool
import android.graphics.Bitmap
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.compose.foundation.background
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
import com.magicalathlete.p2p.ar.ArTableActivity
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.network.WifiDirectUiState
import org.json.JSONObject
import java.security.SecureRandom

private const val WIFI_QR_TYPE = "magical-athlete-wifi"
private const val AR_TABLE_QR_PAYLOAD = "MAGICAL-ATHLETE-AR-TABLE:V1"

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
    var playIntroVideo by remember { mutableStateOf(IntroVideoPreferences.isEnabled(context)) }
    var selectedMode by remember { mutableStateOf("TRADICIONAL") }
    var showArQr by remember { mutableStateOf(false) }

    val hostSsidValid = Regex("^DIRECT-[A-Za-z0-9]{2}[A-Za-z0-9_-]{0,23}$").matches(hostSsid.trim())
    val hostPassValid = hostPassphrase.length in 8..63 && hostPassphrase.all { it.code in 33..126 }
    val nameValid = playerName.trim().isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MagicalPalette.Ink)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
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
            MagicalText(
                "Magical Athlete",
                color = MagicalPalette.Yellow,
                fontSize = 23.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    MagicalText(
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
                        text = { MagicalText("Mostrar tabuleiro e dado (prévia)") },
                        onClick = {
                            menuExpanded = false
                            showBoardPreview = true
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            MagicalText(
                                if (playIntroVideo) "Desativar vídeo de abertura"
                                else "Ativar vídeo de abertura"
                            )
                        },
                        onClick = {
                            playIntroVideo = !playIntroVideo
                            IntroVideoPreferences.setEnabled(context, playIntroVideo)
                            menuExpanded = false
                            Toast.makeText(
                                context,
                                if (playIntroVideo) "Vídeo de abertura ativado."
                                else "Vídeo de abertura desativado.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    DropdownMenuItem(
                        text = { MagicalText("Configurações de áudio") },
                        onClick = {
                            menuExpanded = false
                            showAudioSettings = true
                        }
                    )
                    DropdownMenuItem(
                        text = { MagicalText("Atualizar aplicativo") },
                        onClick = {
                            menuExpanded = false
                            showUpdater = true
                        }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { selectedMode = "TRADICIONAL" },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedMode == "TRADICIONAL") MagicalPalette.Yellow else MagicalPalette.Panel
                )
            ) {
                MagicalText(
                    "TRADICIONAL",
                    color = if (selectedMode == "TRADICIONAL") MagicalPalette.Ink else Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp
                )
            }
            Button(
                onClick = { selectedMode = "AR" },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selectedMode == "AR") MagicalPalette.Green else MagicalPalette.Panel
                )
            ) {
                MagicalText(
                    "MODO AR • TESTE",
                    color = if (selectedMode == "AR") MagicalPalette.Ink else Color.White,
                    fontWeight = FontWeight.Black,
                    fontSize = 12.sp
                )
            }
        }

        if (selectedMode == "AR") {
            Card(
                colors = CardDefaults.cardColors(containerColor = MagicalPalette.Paper),
                border = BorderStroke(3.dp, Color.Black),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MagicalText(
                        "DEMONSTRAÇÃO AR • TABULEIRO 3D",
                        color = MagicalPalette.Purple,
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp
                    )
                    MagicalText(
                        "Este teste usa um QR Code para identificar a mesa e o ARCore para reconhecer uma superfície horizontal. Depois, toque na mesa para posicionar um tabuleiro 3D estático.",
                        color = MagicalPalette.Ink,
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = { showArQr = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Yellow)
                    ) {
                        MagicalText(
                            "EXIBIR QR CODE DA MESA",
                            color = MagicalPalette.Ink,
                            fontWeight = FontWeight.Black
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            GmsBarcodeScanning.getClient(context).startScan()
                                .addOnSuccessListener { barcode ->
                                    if (barcode.rawValue?.trim() == AR_TABLE_QR_PAYLOAD) {
                                        context.startActivity(Intent(context, ArTableActivity::class.java))
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "QR Code não reconhecido. Use o QR Code desta demonstração.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                                .addOnFailureListener {
                                    Toast.makeText(
                                        context,
                                        "Não foi possível abrir o leitor de QR Code.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MagicalText(
                            "ESCANEAR QR CODE E ABRIR AR",
                            color = MagicalPalette.Green,
                            fontWeight = FontWeight.Black
                        )
                    }
                    MagicalText(
                        "Imprima o QR com 15 cm de largura e coloque-o sobre a mesa. Depois, escaneie-o neste aparelho. A demonstração exige um dispositivo compatível com ARCore.",
                        color = Color(0xFF374151),
                        fontSize = 11.sp
                    )
                }
            }
        } else {
        OutlinedTextField(
            value = playerName,
            onValueChange = { playerName = it },
            label = { MagicalText("Nome / apelido") },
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
            border = BorderStroke(3.dp, Color.Black),
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            MagicalText("ESCANEAR QR CODE DO HOST", color = MagicalPalette.Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }

        OutlinedTextField(
            value = clientSsid,
            onValueChange = { clientSsid = it },
            label = { MagicalText("SSID da rede") },
            placeholder = { MagicalText("DIRECT-MA-...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = clientPassphrase,
            onValueChange = { clientPassphrase = it },
            label = { MagicalText("Senha da rede") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = { onConnectViaNetwork(clientSsid.trim(), clientPassphrase, playerName.trim()) },
            enabled = nameValid && clientSsid.trim().isNotEmpty() && clientPassphrase.length in 8..63,
            colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Blue),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            MagicalText("SOLICITAR CONEXÃO AO HOST", color = MagicalPalette.Ink, fontWeight = FontWeight.Black, fontSize = 13.sp)
        }

        /*Card(
            colors = CardDefaults.cardColors(containerColor = MagicalPalette.Panel),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MagicalText("STATUS DA CONEXÃO", color = MagicalPalette.Blue, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                MagicalText(p2pState.statusMessage, color = Color(0xFFE2E8F0), fontSize = 13.sp)
                if (networkStatus.isNotBlank()) MagicalText(networkStatus, color = Color(0xFF7DD3FC), fontSize = 12.sp)
                if (!connectionError.isNullOrBlank()) MagicalText(connectionError, color = Color(0xFFFCA5A5), fontSize = 12.sp)
            }
        }*/

        Card(
            colors = CardDefaults.cardColors(containerColor = MagicalPalette.Paper),
            border = BorderStroke(3.dp, Color.Black),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MagicalText("CRIAR SALA • HOST", color = MagicalPalette.Purple, fontWeight = FontWeight.Black, fontSize = 14.sp)
                MagicalText(
                    "Use esta opção para criar uma sala neste celular. Os outros jogadores entram pelo QR Code ou pelos dados da rede.",
                    color = Color(0xFF252525),
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = hostSsid,
                    onValueChange = { hostSsid = it },
                    label = { MagicalText("SSID da sala") },
                    supportingText = { MagicalText(if (hostSsidValid) "${hostSsid.length}/32 caracteres" else "Formato inválido. Exemplo: DIRECT-MA-JOGO") },
                    isError = !hostSsidValid,
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MagicalPalette.Ink,
                        unfocusedTextColor = MagicalPalette.Ink,
                        cursorColor = MagicalPalette.Purple,
                        focusedBorderColor = MagicalPalette.Purple,
                        unfocusedBorderColor = Color(0xFF777777),
                        focusedLabelColor = MagicalPalette.Purple,
                        unfocusedLabelColor = Color(0xFF555555),
                        focusedSupportingTextColor = MagicalPalette.Purple,
                        unfocusedSupportingTextColor = Color(0xFF555555)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hostPassphrase,
                    onValueChange = { hostPassphrase = it },
                    label = { MagicalText("Senha da rede (8 a 63 caracteres)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MagicalPalette.Ink,
                        unfocusedTextColor = MagicalPalette.Ink,
                        cursorColor = MagicalPalette.Purple,
                        focusedBorderColor = MagicalPalette.Purple,
                        unfocusedBorderColor = Color(0xFF777777),
                        focusedLabelColor = MagicalPalette.Purple,
                        unfocusedLabelColor = Color(0xFF555555)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onCreateHost(playerName.trim(), hostSsid.trim(), hostPassphrase) },
                    enabled = nameValid && p2pState.isSupported && hostSsidValid && hostPassValid,
                    colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Yellow),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    MagicalText("CRIAR SALA NESTE CELULAR", color = MagicalPalette.Ink, fontWeight = FontWeight.Black, fontSize = 13.sp)
                }
                if (!hostPassValid) {
                    MagicalText("A senha deve conter de 8 a 63 caracteres ASCII imprimíveis.", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }
            }
        }
        }
    }

    if (showArQr) {
        val arQrBitmap = remember { createArTableQrBitmap() }
        AlertDialog(
            onDismissRequest = { showArQr = false },
            title = { MagicalText("QR Code da mesa AR") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (arQrBitmap != null) {
                        Image(
                            bitmap = arQrBitmap.asImageBitmap(),
                            contentDescription = "QR Code de identificação da mesa AR",
                            modifier = Modifier.size(220.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    MagicalText(
                        "Use outro celular para exibir este código ou imprima a imagem. Depois, escaneie-o neste aparelho.",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showArQr = false }) {
                    MagicalText("FECHAR")
                }
            },
            containerColor = MagicalPalette.Panel,
            titleContentColor = Color.White,
            textContentColor = Color(0xFFCBD5E1)
        )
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
            title = { MagicalText("Atualizar aplicativo") },
            text = { Column { AppUpdateButton() } },
            confirmButton = {
                TextButton(onClick = { showUpdater = false }) { MagicalText("FECHAR") }
            },
            containerColor = MagicalPalette.Panel,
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
        title = { MagicalText("Configurações de áudio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MagicalText("Efeitos sonoros", modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = {
                        enabled = it
                        audioManager.setEnabled(it)
                    })
                }
                MagicalText("Volume do dado: ${(diceVolume * 100).toInt()}%")
                Slider(value = diceVolume, onValueChange = {
                    diceVolume = it
                    audioManager.setDiceVolume(it)
                })
                MagicalText("Volume da movimentação: ${(movementVolume * 100).toInt()}%")
                Slider(value = movementVolume, onValueChange = {
                    movementVolume = it
                    audioManager.setMovementVolume(it)
                })
                MagicalText("Os sons atuais são efeitos provisórios originais.", color = Color(0xFF94A3B8), fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { MagicalText("FECHAR") } },
        containerColor = MagicalPalette.Panel,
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
    val players = publicState.players.take(5)

    Column(
        modifier = Modifier.fillMaxSize().background(MagicalPalette.Ink).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MagicalText("MAGICAL ATHLETE", color = MagicalPalette.Yellow, fontSize = 21.sp,
                    fontWeight = FontWeight.Black)
                Surface(color = MagicalPalette.Paper, shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(3.dp, Color.Black)) {
                    MagicalText("SALA DE ESPERA", color = MagicalPalette.Ink, fontSize = 19.sp,
                        fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp))
                }
            }
            TextButton(onClick = { showAudioSettings = true }) {
                MagicalText("♪ ÁUDIO", color = MagicalPalette.Blue, fontWeight = FontWeight.Black)
            }
        }

        Surface(color = MagicalPalette.Paper, shape = RoundedCornerShape(16.dp),
            border = BorderStroke(3.dp, Color.Black), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                MagicalText("${players.size} DE 5 COMPETIDORES", color = MagicalPalette.Ink,
                    fontWeight = FontWeight.Black, fontSize = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    repeat(5) { index ->
                        Surface(modifier = Modifier.size(22.dp), shape = RoundedCornerShape(50),
                            color = if (index < players.size) MagicalPalette.Yellow else Color.White,
                            border = BorderStroke(2.dp, Color.Black)) {}
                    }
                }
            }
        }

        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                repeat(5) { index ->
                    val player = players.getOrNull(index)
                    val accent = when (index % 4) {
                        0 -> MagicalPalette.Yellow
                        1 -> MagicalPalette.Blue
                        2 -> MagicalPalette.Green
                        else -> MagicalPalette.Pink
                    }
                    Card(modifier = Modifier.weight(1f).fillMaxHeight(),
                        colors = CardDefaults.cardColors(containerColor = MagicalPalette.Paper),
                        border = BorderStroke(3.dp, Color.Black), shape = RoundedCornerShape(17.dp)) {
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(color = accent, modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp)) {
                                MagicalText(when {
                                    player == null -> "VAGA ${index + 1}"
                                    player.isHost -> "HOST"
                                    else -> "JOGADOR ${index + 1}"
                                }, color = Color.Black, fontWeight = FontWeight.Black,
                                    fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                            Spacer(Modifier.weight(1f))
                            if (player != null) {
                                Surface(color = Color.White, shape = RoundedCornerShape(50),
                                    border = BorderStroke(3.dp, Color.Black), modifier = Modifier.size(56.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        MagicalText("${player.name.firstOrNull()?.uppercaseChar() ?: '?'}",
                                            color = MagicalPalette.Purple, fontSize = 27.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                                MagicalText(player.name, color = MagicalPalette.Ink, fontWeight = FontWeight.Black,
                                    fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    maxLines = 2, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                                MagicalText(if (player.isHost) "CRIADOR DA SALA" else "CONECTADO",
                                    color = MagicalPalette.Green, fontSize = 9.sp, fontWeight = FontWeight.Black)
                            } else {
                                MagicalText("+", color = Color(0xFF718096), fontSize = 42.sp, fontWeight = FontWeight.Black)
                                MagicalText("AGUARDANDO\nJOGADOR...", color = Color(0xFF475569),
                                    fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (isHost && networkName.isNotBlank()) {
                Card(modifier = Modifier.width(205.dp).fillMaxHeight(),
                    colors = CardDefaults.cardColors(containerColor = MagicalPalette.Paper),
                    border = BorderStroke(3.dp, Color.Black), shape = RoundedCornerShape(17.dp)) {
                    Column(Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceEvenly) {
                        MagicalText("CONVITE PARA A CORRIDA", color = MagicalPalette.Ink,
                            fontSize = 12.sp, fontWeight = FontWeight.Black,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        if (qrBitmap != null) Image(bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR Code com SSID e senha da sala",
                            modifier = Modifier.size(112.dp), contentScale = ContentScale.Fit)
                        MagicalText("REDE DA SALA", color = MagicalPalette.Purple, fontWeight = FontWeight.Black, fontSize = 11.sp)
                        MagicalText(networkName, color = MagicalPalette.Ink, fontSize = 10.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                        MagicalText("Senha: $groupPassphrase", color = MagicalPalette.Ink, fontSize = 10.sp)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBackToHome, border = BorderStroke(3.dp, Color.Black),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = MagicalPalette.Paper),
                modifier = Modifier.weight(0.9f).height(48.dp), shape = RoundedCornerShape(15.dp)) {
                MagicalText("VOLTAR À HOME", color = MagicalPalette.Ink, fontWeight = FontWeight.Black, fontSize = 12.sp)
            }
            Button(onClick = onStartGame, enabled = players.size >= 2,
                colors = ButtonDefaults.buttonColors(containerColor = MagicalPalette.Yellow),
                modifier = Modifier.weight(2.1f).height(52.dp), shape = RoundedCornerShape(17.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp)) {
                MagicalText(if (players.size >= 2) "⚑  INICIAR CAMPEONATO" else "AGUARDANDO 2 JOGADORES...",
                    color = MagicalPalette.Ink, fontWeight = FontWeight.Black, fontSize = 18.sp)
            }
            if (!isHost) MagicalText("Aguardando o Host iniciar...", color = MagicalPalette.Paper,
                fontSize = 11.sp, modifier = Modifier.weight(1f))
        }
    }

    if (showAudioSettings) AudioSettingsDialog(audioManager, onDismiss = { showAudioSettings = false })
}

private fun createArTableQrBitmap(): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        AR_TABLE_QR_PAYLOAD,
        BarcodeFormat.QR_CODE,
        560,
        560,
        mapOf(EncodeHintType.MARGIN to 2)
    )
    Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
            }
        }
    }
}.getOrNull()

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

@Preview(name = "Lobby - Criar ou entrar", showBackground = true, widthDp = 400, heightDp = 850)
@Composable
private fun LobbyConnectScreenPreview() {
    val context = LocalContext.current
    val audioManager = remember { GameAudioManager(context) }
    DisposableEffect(audioManager) { onDispose { audioManager.release() } }
    MagicalAthleteP2PTheme {
        LobbyConnectScreen(
            p2pState = WifiDirectUiState(isSupported = true, statusMessage = "Prévia do estado Wi-Fi Direct"),
            connectionError = null,
            networkStatus = "Aguardando conexão",
            audioManager = audioManager,
            onCreateHost = { _, _, _ -> },
            onConnectViaNetwork = { _, _, _ -> }
        )
    }
}

@Preview(name = "Lobby - Sala de espera", showBackground = true, widthDp = 900, heightDp = 500)
@Composable
private fun WaitingLobbyScreenPreview() {
    val context = LocalContext.current
    val audioManager = remember { GameAudioManager(context) }
    DisposableEffect(audioManager) { onDispose { audioManager.release() } }
    val players = PreviewDataFactory.players(4)
    MagicalAthleteP2PTheme {
        WaitingLobbyScreen(
            publicState = PublicGameState(phase = "LOBBY", players = players),
            isHost = true,
            groupPassphrase = "MApreview2026",
            networkName = "DIRECT-MA-DEMO",
            audioManager = audioManager,
            onStartGame = {},
            onBackToHome = {}
        )
    }
}
