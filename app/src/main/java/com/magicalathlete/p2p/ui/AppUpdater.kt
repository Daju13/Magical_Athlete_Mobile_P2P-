package com.magicalathlete.p2p.ui

import androidx.compose.ui.tooling.preview.Preview
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val RELEASE_API =
    "https://api.github.com/repos/Daju13/Magical_Athlete_Mobile_P2P-/releases/latest"
private const val APK_MIME = "application/vnd.android.package-archive"
// The current signed Release is about 228 MiB; allow headroom while keeping a hard upper bound.
private const val MAX_APK_SIZE_BYTES = 350L * 1024L * 1024L
private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024

private val updateHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.MINUTES)
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()
}

private data class DownloadResult(
    val sha256: String
)

@Preview(name = "Atualizador - Verificar versão", showBackground = true, widthDp = 360)
@Composable
fun AppUpdateButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Verificar atualizações") }
    var busy by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadedBytes by remember { mutableStateOf(0L) }
    var totalBytes by remember { mutableStateOf(0L) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var updateJob by remember { mutableStateOf<Job?>(null) }

    fun installDownloadedApk(file: File) {
        if (!file.isFile || file.length() == 0L) {
            downloadedApk = null
            status = "APK não encontrado ou inválido. Verifique novamente."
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
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            )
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
            downloadProgress = null
            downloadedBytes = 0L
            totalBytes = 0L
            status = "Consultando GitHub Releases..."

            updateJob = scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val metadataRequest = Request.Builder()
                            .url(RELEASE_API)
                            .header("Accept", "application/vnd.github+json")
                            .header("X-GitHub-Api-Version", "2022-11-28")
                            .header("User-Agent", "MagicalAthlete-Android-Updater")
                            .build()

                        val releaseJson = updateHttpClient.newCall(metadataRequest)
                            .execute().use { response ->
                                if (!response.isSuccessful) {
                                    throw IOException("GitHub respondeu HTTP ${response.code}.")
                                }
                                JSONObject(
                                    response.body?.string()
                                        ?: throw IOException("Resposta vazia do GitHub.")
                                )
                            }

                        if (releaseJson.optBoolean("draft", false) ||
                            releaseJson.optBoolean("prerelease", false)
                        ) {
                            throw IOException("A Release mais recente não é uma versão estável.")
                        }

                        val tag = releaseJson.optString("tag_name")
                        val buildNumber = Regex("^build-(\\d+)$")
                            .matchEntire(tag)
                            ?.groupValues
                            ?.get(1)
                            ?.toLongOrNull()
                            ?: throw IOException("Tag de Release inválida: $tag")

                        val expectedVersionCode = buildNumber + 1L
                        val packageInfo = context.packageManager.getPackageInfo(
                            context.packageName,
                            0
                        )
                        @Suppress("DEPRECATION")
                        val legacyVersionCode = packageInfo.versionCode.toLong()
                        val installedVersionCode =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                packageInfo.longVersionCode
                            } else {
                                legacyVersionCode
                            }

                        if (expectedVersionCode <= installedVersionCode) {
                            return@withContext UpdateResult.NoUpdate(
                                "Você já está na versão mais recente (Build $buildNumber)."
                            )
                        }

                        val assets = releaseJson.optJSONArray("assets")
                            ?: throw IOException("A Release não possui APK.")
                        var apkAsset: JSONObject? = null
                        for (index in 0 until assets.length()) {
                            val asset = assets.getJSONObject(index)
                            if (asset.optString("name") == "app-release.apk") {
                                apkAsset = asset
                                break
                            }
                        }

                        val asset = apkAsset
                            ?: throw IOException(
                                "O APK Release assinado não foi encontrado. Esta versão pode ainda não ter um pacote estável."
                            )
                        val downloadUrl = asset.optString("browser_download_url")
                        if (!downloadUrl.startsWith("https://")) {
                            throw IOException("URL de download insegura.")
                        }

                        val expectedSize = asset.optLong("size", -1L)
                        if (expectedSize <= 0L) {
                            throw IOException("O GitHub não informou o tamanho do APK.")
                        }
                        if (expectedSize > MAX_APK_SIZE_BYTES) {
                            throw IOException(
                                "APK excede o limite permitido de ${MAX_APK_SIZE_BYTES / (1024L * 1024L)} MB."
                            )
                        }

                        val expectedDigest = asset.optString("digest")
                            .takeIf { it.startsWith("sha256:") }
                            ?.removePrefix("sha256:")

                        val downloadRequest = Request.Builder()
                            .url(downloadUrl)
                            .header("Accept", "application/octet-stream")
                            .header("User-Agent", "MagicalAthlete-Android-Updater")
                            .build()

                        val updateDir = File(context.cacheDir, "updates")
                        if (!updateDir.exists() && !updateDir.mkdirs()) {
                            throw IOException(
                                "Não foi possível preparar o armazenamento temporário da atualização."
                            )
                        }

                        val partialFile = File(updateDir, "magical-athlete-update.apk.part")
                        val apkFile = File(updateDir, "magical-athlete-update.apk")
                        partialFile.delete()
                        apkFile.delete()

                        val downloadResult = try {
                            downloadApk(
                                request = downloadRequest,
                                destination = partialFile,
                                expectedSize = expectedSize,
                                expectedDigest = expectedDigest,
                                onProgress = { received, total ->
                                    downloadedBytes = received
                                    totalBytes = total
                                    downloadProgress = if (total > 0L) {
                                        (received.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        null
                                    }
                                }
                            )
                        } catch (error: Exception) {
                            partialFile.delete()
                            throw error
                        }

                        if (expectedDigest != null &&
                            !downloadResult.sha256.equals(expectedDigest, ignoreCase = true)
                        ) {
                            partialFile.delete()
                            throw IOException("A validação SHA-256 falhou. O APK foi descartado.")
                        }

                        if (partialFile.length() != expectedSize) {
                            partialFile.delete()
                            throw IOException("O APK baixado não corresponde ao tamanho publicado pelo GitHub.")
                        }

                        if (!partialFile.renameTo(apkFile)) {
                            partialFile.delete()
                            throw IOException("Não foi possível finalizar o arquivo APK.")
                        }

                        UpdateResult.Downloaded(
                            file = apkFile,
                            buildNumber = buildNumber,
                            hashVerified = expectedDigest != null
                        )
                    }

                    when (result) {
                        is UpdateResult.NoUpdate -> {
                            status = result.message
                            downloadProgress = null
                        }
                        is UpdateResult.Downloaded -> {
                            downloadedApk = result.file
                            downloadProgress = 1f
                            status = if (result.hashVerified) {
                                "Build ${result.buildNumber} baixada e validada. Toque para instalar."
                            } else {
                                "Build ${result.buildNumber} baixada. Hash SHA-256 não publicado; toque para instalar."
                            }
                            installDownloadedApk(result.file)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    status = "Download cancelado."
                    downloadedApk = null
                    throw cancelled
                } catch (error: Exception) {
                    status = error.message ?: "Não foi possível verificar atualizações."
                    downloadProgress = null
                } finally {
                    busy = false
                    updateJob = null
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

    if (busy && downloadProgress != null) {
        LinearProgressIndicator(
            progress = downloadProgress ?: 0f,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
        )
        Text(
            text = "${((downloadProgress ?: 0f) * 100).toInt()}% • " +
                "${downloadedBytes / (1024L * 1024L)} / " +
                "${totalBytes / (1024L * 1024L)} MB",
            color = Color(0xFFCBD5E1),
            fontSize = 11.sp
        )
    } else if (busy) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
        )
    }

    if (busy) {
        androidx.compose.material3.TextButton(
            onClick = { updateJob?.cancel() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("CANCELAR DOWNLOAD", color = Color(0xFFFCA5A5), fontSize = 11.sp)
        }
    }

    if (status != "Verificar atualizações") {
        Text(
            text = status,
            color = Color(0xFFCBD5E1),
            fontSize = 11.sp
        )
    }
}

private suspend fun downloadApk(
    request: Request,
    destination: File,
    expectedSize: Long,
    expectedDigest: String?,
    onProgress: (received: Long, total: Long) -> Unit
): DownloadResult = suspendCancellableCoroutine { continuation ->
    val call = updateHttpClient.newCall(request)

    continuation.invokeOnCancellation {
        call.cancel()
        destination.delete()
    }

    call.enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) {
            if (continuation.isActive) {
                continuation.resumeWithException(error)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                response.use { download ->
                    if (!download.isSuccessful) {
                        throw IOException("Falha ao baixar APK: HTTP ${download.code}.")
                    }

                    val body = download.body
                        ?: throw IOException("Download do APK vazio.")
                    val contentLength = body.contentLength()
                    if (contentLength > MAX_APK_SIZE_BYTES) {
                        throw IOException("APK excede o limite permitido.")
                    }
                    if (contentLength >= 0L && contentLength != expectedSize) {
                        throw IOException("O tamanho informado pelo servidor não corresponde à Release.")
                    }

                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L

                    body.byteStream().use { input ->
                        destination.outputStream().buffered().use { output ->
                            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                            while (true) {
                                if (call.isCanceled() || !continuation.isActive) {
                                    throw CancellationException("Download cancelado.")
                                }

                                val count = input.read(buffer)
                                if (count < 0) break

                                received += count
                                if (received > MAX_APK_SIZE_BYTES || received > expectedSize) {
                                    throw IOException("Download excedeu o tamanho esperado; arquivo descartado.")
                                }

                                output.write(buffer, 0, count)
                                digest.update(buffer, 0, count)

                                if (received == count.toLong() ||
                                    received % (1024L * 512L) < count
                                ) {
                                    onProgress(received, expectedSize)
                                }
                            }
                        }
                    }

                    if (received != expectedSize) {
                        throw IOException("Download incompleto: tamanho recebido diferente do publicado pelo GitHub.")
                    }

                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (expectedDigest != null && !hash.equals(expectedDigest, ignoreCase = true)) {
                        throw IOException("A validação SHA-256 falhou. O APK foi descartado.")
                    }

                    if (continuation.isActive) {
                        continuation.resume(DownloadResult(hash))
                    }
                }
            } catch (error: Exception) {
                destination.delete()
                if (continuation.isActive) {
                    continuation.resumeWithException(error)
                }
            }
        }
    })
}

private sealed class UpdateResult {
    data class NoUpdate(val message: String) : UpdateResult()
    data class Downloaded(
        val file: File,
        val buildNumber: Long,
        val hashVerified: Boolean
    ) : UpdateResult()
}
