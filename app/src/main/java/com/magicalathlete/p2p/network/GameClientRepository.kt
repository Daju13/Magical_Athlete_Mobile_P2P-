package com.magicalathlete.p2p.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.magicalathlete.p2p.model.BoardAnimationEvent
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.*
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

data class SocketConnectionState(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val isHost: Boolean = false,
    val error: String? = null
)

class GameClientRepository(@Suppress("UNUSED_PARAMETER") context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var okHttpClient = buildHttpClient(null)

    private fun buildHttpClient(socketFactory: SocketFactory?): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .apply { if (socketFactory != null) socketFactory(socketFactory) }
            .build()

    private var webSocket: WebSocket? = null
    private var retryCount = 0
    private var manualDisconnect = false
    private var connectionGeneration = 0
    private var lastAcceptedStateVersion = -1L
    private var lastAcceptedPrivateStateVersion = -1L

    private val _connectionState = MutableStateFlow(SocketConnectionState())
    val connectionState: StateFlow<SocketConnectionState> = _connectionState.asStateFlow()

    private val _publicState = MutableStateFlow(PublicGameState())
    val publicState: StateFlow<PublicGameState> = _publicState.asStateFlow()

    private val _playerState = MutableStateFlow(PrivatePlayerState())
    val playerState: StateFlow<PrivatePlayerState> = _playerState.asStateFlow()

    private val _activeBoardAnimation = MutableStateFlow<BoardAnimationEvent?>(null)
    val activeBoardAnimation: StateFlow<BoardAnimationEvent?> = _activeBoardAnimation.asStateFlow()

    fun connect(
        hostIp: String,
        port: Int,
        playerName: String,
        isHost: Boolean,
        socketFactory: SocketFactory? = null
    ) {
        manualDisconnect = false
        retryCount = 0
        connectionGeneration++
        lastAcceptedStateVersion = -1L
        lastAcceptedPrivateStateVersion = -1L
        okHttpClient = buildHttpClient(socketFactory)
        val generation = connectionGeneration
        webSocket?.cancel()
        _connectionState.update {
            it.copy(isConnected = false, isConnecting = true, isHost = isHost, error = "Conectando ao servidor P2P em " + hostIp + ":" + port + "...")
        }
        openSocketInternal(hostIp, port, playerName, isHost, generation)
    }

    private fun openSocketInternal(hostIp: String, port: Int, playerName: String, isHost: Boolean, generation: Int) {
        val url = "ws://$hostIp:$port"
        val request = Request.Builder().url(url).build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (generation != connectionGeneration || manualDisconnect) {
                    ws.cancel()
                    return
                }
                retryCount = 0
                _connectionState.update {
                    it.copy(isConnected = false, isConnecting = true, isHost = isHost, error = "Socket aberto; aguardando confirmação do registro no servidor...")
                }

                // Keep the message contract expected by EmbeddedGameServer.
                val joinMessage = buildJsonObject {
                    put("type", JsonPrimitive("REGISTER_PLAYER"))
                    put("name", JsonPrimitive(playerName))
                    put("isHost", JsonPrimitive(isHost))
                }
                val sent = ws.send(joinMessage.toString())
                if (!sent) {
                    _connectionState.update {
                        it.copy(isConnected = false, isConnecting = false, error = "O WebSocket abriu, mas não conseguiu enviar REGISTER_PLAYER.")
                    }
                    return
                }
                mainHandler.postDelayed({
                    if (generation == connectionGeneration && !manualDisconnect &&
                        _connectionState.value.isConnecting && _connectionState.value.isHost == isHost
                    ) {
                        _connectionState.update {
                            it.copy(
                                isConnected = false,
                                isConnecting = false,
                                error = "O servidor aceitou o WebSocket, mas não confirmou REGISTER_PLAYER em 8 segundos. Verifique se o Host está na mesma sala e se o servidor foi iniciado corretamente."
                            )
                        }
                    }
                }, 8000)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (generation != connectionGeneration || manualDisconnect) return
                handleIncomingJson(text)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (manualDisconnect || generation != connectionGeneration) return
                if (retryCount < 12) {
                    retryCount++
                    _connectionState.update {
                        it.copy(
                            isConnected = false,
                            isConnecting = true,
                            error = "Servidor P2P em " + hostIp + " não respondeu; nova tentativa " + retryCount + "/12. " + (t.message ?: "")
                        )
                    }
                    mainHandler.postDelayed({
                        if (!manualDisconnect && generation == connectionGeneration) {
                            openSocketInternal(hostIp, port, playerName, isHost, generation)
                        }
                    }, (700L + retryCount * 350L))
                } else {
                    _connectionState.update {
                        it.copy(
                            isConnected = false,
                            isConnecting = false,
                            error = (t.message ?: "Falha na conexão WebSocket") + (response?.let { " (HTTP " + it.code + ")" } ?: "")
                        )
                    }
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (generation != connectionGeneration) return
                _connectionState.update {
                    it.copy(isConnected = false, isConnecting = false, error = "Servidor encerrou a conexão (" + code + "): " + reason)
                }
            }
        })
    }

    private fun handleIncomingJson(raw: String) {
        runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val type = root["type"]?.jsonPrimitive?.content ?: return
            val data = root["data"]

            when (type) {
                "SERVER_ERROR" -> {
                    val message = data?.jsonObject?.get("message")?.jsonPrimitive?.content
                        ?: "O servidor recusou o registro do jogador."
                    _connectionState.update {
                        it.copy(isConnected = false, isConnecting = false, error = message)
                    }
                }
                "PUBLIC_STATE" -> {
                    val stateData = data ?: return
                    val pub = json.decodeFromJsonElement<PublicGameState>(stateData)
                    // Ignore stale snapshots if network delivery is delayed or reordered.
                    if (pub.stateVersion < lastAcceptedStateVersion) return
                    lastAcceptedStateVersion = pub.stateVersion
                    _publicState.value = pub
                    _connectionState.update {
                        it.copy(isConnected = true, isConnecting = false, error = null)
                    }
                }
                "PLAYER_STATE" -> {
                    val stateData = data ?: return
                    val priv = json.decodeFromJsonElement<PrivatePlayerState>(stateData)
                    if (priv.stateVersion < lastAcceptedPrivateStateVersion) return
                    lastAcceptedPrivateStateVersion = priv.stateVersion
                    _playerState.value = priv
                }
                "BOARD_ANIMATION" -> {
                    val animationData = data ?: return
                    val anim = json.decodeFromJsonElement<BoardAnimationEvent>(animationData)
                    _activeBoardAnimation.value = anim
                }
            }
        }.onFailure { error ->
            _connectionState.update {
                it.copy(
                    isConnected = false,
                    isConnecting = false,
                    error = "Falha ao interpretar resposta do servidor: " + (error.message ?: error::class.java.simpleName)
                )
            }
        }
    }

    fun sendMessage(jsonText: String) {
        webSocket?.send(jsonText)
    }

    fun clearAnimationAndAck() {
        val completed = _activeBoardAnimation.value ?: return
        _activeBoardAnimation.value = null
        // ACKs are tied to the exact event so a delayed duplicate cannot
        // release the next item in the server animation queue.
        val ackMessage = buildJsonObject {
            put("type", JsonPrimitive("ANIMATION_COMPLETE"))
            put("seqId", JsonPrimitive(completed.seqId))
        }
        sendMessage(ackMessage.toString())
    }

    fun disconnect() {
        manualDisconnect = true
        connectionGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        webSocket?.close(1000, "Desconectado pelo usuário")
        webSocket = null
        _connectionState.update {
            it.copy(isConnected = false, isConnecting = false, error = null)
        }
        _activeBoardAnimation.value = null
    }
}
