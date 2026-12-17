package com.magicalathlete.p2p.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Protocol
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val RELEASE_API = "https://api.github.com/repos/Daju13/Magical_Athlete_Mobile_P2P-/releases/latest"
private const val APK_MIME = "application/vnd.android.package-archive"
private const val MAX_APK_SIZE_BYTES = 100L * 1024L * 1024L
private val updateHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        // Avoid the HTTP/2 receive path implicated by the updater crash log.
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()
}

@Composable
fun AppUpdateButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Verificar atualizações") }
    var busy by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    fun installDownloadedApk(file: File) {
        if (!file.exists()) {
            downloadedApk = null
            status = "APK não encontrado. Verifique novamente."
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            status = "Autorize a instalação de apps desta fonte e toque novamente."
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        status = "Instalador Android aberto."
    }

    OutlinedButton(
        onClick = {
            val existing = downloadedApk
            if (existing != null) {
                installDownloadedApk(existing)
                return@OutlinedButton
            }
            if (busy) return@OutlinedButton
            busy = true
            status = "Consultando GitHub Releases..."
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val request = Request.Builder()
                            .url(RELEASE_API)
                            .header("Accept", "application/vnd.github+json")
                            .header("X-GitHub-Api-Version", "2022-11-28")
                            .header("User-Agent", "MagicalAthlete-Android-Updater")
                            .build()
                        updateHttpClient.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) error("GitHub respondeu HTTP ${response.code}.")
                            val json = JSONObject(response.body?.string() ?: error("Resposta vazia do GitHub."))
                            if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                                error("A Release mais recente não é uma versão estável.")
                            }
                            val tag = json.optString("tag_name")
                            val buildNumber = Regex("^build-(\\d+)$").matchEntire(tag)
                                ?.groupValues?.get(1)?.toLongOrNull()
                                ?: error("Tag de Release inválida: $tag")
                            val expectedVersionCode = buildNumber + 1L
                            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                            @Suppress("DEPRECATION")
                            val legacyVersionCode = packageInfo.versionCode.toLong()
                            val installedVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                packageInfo.longVersionCode
                            } else {
                                legacyVersionCode
                            }
                            if (expectedVersionCode <= installedVersionCode) {
                                return@withContext UpdateResult.NoUpdate(
                                    "Você já está na versão mais recente (Build $buildNumber)."
                                )
                            }
                            val assets = json.optJSONArray("assets") ?: error("A Release não possui APK.")
                            var apkAsset: JSONObject? = null
                            for (index in 0 until assets.length()) {
                                val asset = assets.getJSONObject(index)
                                if (asset.optString("name") == "app-release.apk") {
                                    apkAsset = asset
                                    break
                                }
                            }
                            val asset = apkAsset ?: error("O APK Release assinado não foi encontrado. Esta versão pode ainda não ter um pacote estável.")
                            val downloadUrl = asset.optString("browser_download_url")
                            if (!downloadUrl.startsWith("https://")) error("URL de download insegura.")
                            val digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }
                                ?.removePrefix("sha256:")
                            val downloadRequest = Request.Builder()
                                .url(downloadUrl)
                                .header("Accept", "application/octet-stream")
                                .header("User-Agent", "MagicalAthlete-Android-Updater")
                                .build()
                            val updateDir = File(context.cacheDir, "updates")
                            if (!updateDir.exists() && !updateDir.mkdirs()) {
                                error("Não foi possível preparar o armazenamento temporário da atualização.")
                            }
                            val apkFile = File(updateDir, "magical-athlete-update.apk")
                            val actualDigest = try {
                                updateHttpClient.newCall(downloadRequest).execute().use { download ->
                                    if (!download.isSuccessful) {
                                        error("Falha ao baixar APK: HTTP ${download.code}.")
                                    }
                                    val body = download.body ?: error("Download do APK vazio.")
                                    val declaredLength = body.contentLength()
                                    if (declaredLength > MAX_APK_SIZE_BYTES) {
                                        error("APK excede o limite de 100 MB.")
                                    }
                                    val sha256 = MessageDigest.getInstance("SHA-256")
                                    var downloadedBytes = 0L
                                    body.byteStream().use { input ->
                                        apkFile.outputStream().buffered().use { output ->
                                            val buffer = ByteArray(8 * 1024)
                                            while (true) {
                                                val count = input.read(buffer)
                                                if (count < 0) break
                                                downloadedBytes += count
                                                if (downloadedBytes > MAX_APK_SIZE_BYTES) {
                                                    error("Download interrompido: APK excede o limite de 100 MB.")
                                                }
                                                output.write(buffer, 0, count)
                                                sha256.update(buffer, 0, count)
                                            }
                                        }
                                    }
                                    if (declaredLength >= 0L && downloadedBytes != declaredLength) {
                                        error("Download incompleto: tamanho recebido diferente do informado pelo servidor.")
                                    }
                                    sha256.digest().joinToString("") { "%02x".format(it) }
                                }
                            } catch (error: Exception) {
                                apkFile.delete()
                                throw error
                            }
                            if (digest != null && !actualDigest.equals(digest, ignoreCase = true)) {
                                apkFile.delete()
                                error("A validação SHA-256 falhou. O APK foi descartado.")
                            }
                            if (!apkFile.isFile || apkFile.length() == 0L) {
                                apkFile.delete()
                                error("Download do APK vazio ou incompleto.")
                            }
                            UpdateResult.Downloaded(apkFile, buildNumber, digest != null)
                        }
                    }
                    when (result) {
                        is UpdateResult.NoUpdate -> status = result.message
                        is UpdateResult.Downloaded -> {
                            downloadedApk = result.file
                            status = if (result.hashVerified) {
                                "Build ${result.buildNumber} baixada e validada. Toque para instalar."
                            } else {
                                "Build ${result.buildNumber} baixada. Hash SHA-256 não publicado; toque para instalar."
                            }
                            installDownloadedApk(result.file)
                        }
                    }
                } catch (error: Exception) {
                    status = error.message ?: "Não foi possível verificar atualizações."
                } finally {
                    busy = false
                }
            }
        },
        enabled = !busy,
        border = BorderStroke(1.5.dp, Color(0xFF4ADE80)),
        modifier = Modifier.fillMaxWidth().height(44.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF4ADE80))
    ) {
        Text(
            if (busy) "VERIFICANDO / BAIXANDO..." else "ATUALIZAR APLICATIVO",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp
        )
    }
    if (status != "Verificar atualizações") {
        androidx.compose.material3.Text(
            text = status,
            color = Color(0xFFCBD5E1),
            fontSize = 11.sp
        )
    }
}

private sealed class UpdateResult {
    data class NoUpdate(val message: String) : UpdateResult()
    data class Downloaded(val file: File, val buildNumber: Long, val hashVerified: Boolean) : UpdateResult()
}
