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
    onCreateHost: (String, String, String) -> Unit,
    onConnectViaNetwork: (String, String, String) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onOpenUpdates: () -> Unit
) {
    val context = LocalContext.current
    var playerName by remember { mutableStateOf("") }
    var hostSsid by remember { mutableStateOf("DIRECT-MA-${randomCode(4)}") }
    var hostPassphrase by remember { mutableStateOf(randomCode(12)) }
    var clientSsid by remember { mutableStateOf("") }
    var clientPassphrase by remember { mutableStateOf("") }

    val hostSsidValid = Regex("^DIRECT-[A-Za-z0-9]{2}[A-Za-z0-9_-]{0,23}$").matches(hostSsid.trim())
    val hostPassValid = hostPassphrase.length in 8..63 && hostPassphrase.all { it.code in 33..126 }
    val nameValid = playerName.trim().isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Text("MAGICAL ATHLETE", color = Color(0xFFF59E0B), fontSize = 26.sp, fontWeight = FontWeight.Black)
        Text("Modo P2P • Wi-Fi Direct (Sem PC e sem TV)", color = Color(0xFF94A3B8), fontSize = 13.sp)

        OutlinedButton(
            onClick = onOpenUpdates,
            border = BorderStroke(1.5.dp, Color(0xFF4ADE80)),
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("ATUALIZAR APLICATIVO", color = Color(0xFF4ADE80), fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Status Wi-Fi Direct", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(p2pState.statusMessage, color = Color(0xFFE2E8F0), fontSize = 13.sp)
                if (networkStatus.isNotBlank()) Text(networkStatus, color = Color(0xFF7DD3FC), fontSize = 12.sp)
                if (!connectionError.isNullOrBlank()) Text(connectionError, color = Color(0xFFFCA5A5), fontSize = 12.sp)
            }
        }

        OutlinedButton(
            onClick = onCopyDiagnostics,
            border = BorderStroke(1.dp, Color(0xFFA78BFA)),
            modifier = Modifier.fillMaxWidth().height(42.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("COPIAR RELATÓRIO DE DIAGNÓSTICO", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CRIAR SALA • CONFIGURAÇÃO DO HOST", color = Color(0xFFF59E0B), fontWeight = FontWeight.Black, fontSize = 14.sp)
                Text(
                    "Defina um nome curto para a rede e uma senha. O SSID precisa começar com DIRECT-XY, conforme a regra do Wi-Fi Direct.",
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
                    Text("CRIAR SALA (ESTE CELULAR É O HOST)", color = Color(0xFF0F172A), fontWeight = FontWeight.Black, fontSize = 13.sp)
                }
                if (!hostPassValid) {
                    Text("A senha deve conter de 8 a 63 caracteres ASCII imprimíveis.", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }
            }
        }

        Text("ENTRAR NA SALA", color = Color(0xFF4ADE80), fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
                            Toast.makeText(context, "Dados da sala preenchidos pelo QR Code.", Toast.LENGTH_SHORT).show()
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
        Text("Se o leitor não estiver disponível ou o QR não funcionar, preencha os dados abaixo.", color = Color(0xFF94A3B8), fontSize = 12.sp)
        OutlinedTextField(
            value = clientSsid,
            onValueChange = { clientSsid = it },
            label = { Text("Rede / SSID informado pelo Host") },
            placeholder = { Text("DIRECT-MA-...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = clientPassphrase,
            onValueChange = { clientPassphrase = it },
            label = { Text("Senha da rede do Host") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            onClick = { onConnectViaNetwork(clientSsid.trim(), clientPassphrase, playerName.trim()) },
            enabled = nameValid && clientSsid.trim().isNotEmpty() && clientPassphrase.isNotEmpty(),
            border = BorderStroke(1.dp, Color(0xFF4ADE80)),
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("SOLICITAR CONEXÃO À REDE DO HOST", color = Color(0xFF4ADE80), fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
    val qrBitmap = remember(networkName, groupPassphrase) {
        if (isHost && networkName.isNotBlank() && groupPassphrase.isNotBlank()) {
            createWifiQrBitmap(networkName, groupPassphrase)
        } else null
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Sala de Espera (${publicState.players.size}/5)", color = Color(0xFFF59E0B), fontSize = 22.sp, fontWeight = FontWeight.Black)

        if (isHost && networkName.isNotBlank()) {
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
                            modifier = Modifier.size(144.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("REDE DO HOST", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("SSID: $networkName", color = Color.White, fontSize = 12.sp)
                        Text("Senha: $groupPassphrase", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                        Text("Escaneie o QR no aparelho cliente ou digite os dados manualmente.", color = Color(0xFF94A3B8), fontSize = 10.sp)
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
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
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
        }

        if (isHost) {
            OutlinedButton(
                onClick = onBackToHome,
                border = BorderStroke(1.dp, Color(0xFFFCA5A5)),
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("VOLTAR À HOME • ENCERRAR SALA", color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold, fontSize = 12.sp)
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
        } else {
            Text("Aguardando o Host iniciar a partida...", color = Color(0xFF94A3B8), fontWeight = FontWeight.Medium, modifier = Modifier.padding(vertical = 12.dp))
        }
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
