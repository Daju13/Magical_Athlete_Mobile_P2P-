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

data class SocketConnectionState(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val isHost: Boolean = false,
    val error: String? = null
)

class GameClientRepository(@Suppress("UNUSED_PARAMETER") context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private var webSocket: WebSocket? = null
    private var retryCount = 0
    private var manualDisconnect = false

    private val _connectionState = MutableStateFlow(SocketConnectionState())
    val connectionState: StateFlow<SocketConnectionState> = _connectionState.asStateFlow()

    private val _publicState = MutableStateFlow(PublicGameState())
    val publicState: StateFlow<PublicGameState> = _publicState.asStateFlow()

    private val _playerState = MutableStateFlow(PrivatePlayerState())
    val playerState: StateFlow<PrivatePlayerState> = _playerState.asStateFlow()

    private val _activeBoardAnimation = MutableStateFlow<BoardAnimationEvent?>(null)
    val activeBoardAnimation: StateFlow<BoardAnimationEvent?> = _activeBoardAnimation.asStateFlow()

    fun connect(hostIp: String, port: Int, playerName: String, isHost: Boolean) {
        manualDisconnect = false
        retryCount = 0
        _connectionState.update {
            it.copy(isConnected = false, isConnecting = true, isHost = isHost, error = null)
        }
        openSocketInternal(hostIp, port, playerName, isHost)
    }

    private fun openSocketInternal(hostIp: String, port: Int, playerName: String, isHost: Boolean) {
        webSocket?.cancel()
        val url = "ws://$hostIp:$port"
        val request = Request.Builder().url(url).build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                retryCount = 0
                _connectionState.update {
                    it.copy(isConnected = true, isConnecting = false, isHost = isHost, error = null)
                }

                // Keep the message contract expected by EmbeddedGameServer.
                val joinMessage = buildJsonObject {
                    put("type", JsonPrimitive("REGISTER_PLAYER"))
                    put("name", JsonPrimitive(playerName))
                    put("isHost", JsonPrimitive(isHost))
                }
                ws.send(joinMessage.toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleIncomingJson(text)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (manualDisconnect) return
                if (retryCount < 6) {
                    retryCount++
                    _connectionState.update {
                        it.copy(
                            isConnected = false,
                            isConnecting = true,
                            error = "Estabelecendo rota P2P ($hostIp)... tentativa $retryCount/6"
                        )
                    }
                    mainHandler.postDelayed({
                        if (!manualDisconnect) openSocketInternal(hostIp, port, playerName, isHost)
                    }, 900)
                } else {
                    _connectionState.update {
                        it.copy(
                            isConnected = false,
                            isConnecting = false,
                            error = t.message ?: "Falha na conexão WebSocket"
                        )
                    }
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                _connectionState.update {
                    it.copy(isConnected = false, isConnecting = false)
                }
            }
        })
    }

    private fun handleIncomingJson(raw: String) {
        runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val type = root["type"]?.jsonPrimitive?.content ?: return
            val data = root["data"] ?: return

            when (type) {
                "PUBLIC_STATE" -> {
                    val pub = json.decodeFromJsonElement<PublicGameState>(data)
                    _publicState.value = pub
                }
                "PLAYER_STATE" -> {
                    val priv = json.decodeFromJsonElement<PrivatePlayerState>(data)
                    _playerState.value = priv
                }
                "BOARD_ANIMATION" -> {
                    val anim = json.decodeFromJsonElement<BoardAnimationEvent>(data)
                    _activeBoardAnimation.value = anim
                }
            }
        }
    }

    fun sendMessage(jsonText: String) {
        webSocket?.send(jsonText)
    }

    fun clearAnimationAndAck() {
        _activeBoardAnimation.value = null
        // Keep the acknowledgement type expected by EmbeddedGameServer.
        val ackMessage = buildJsonObject {
            put("type", JsonPrimitive("ANIMATION_COMPLETE"))
        }
        sendMessage(ackMessage.toString())
    }

    fun disconnect() {
        manualDisconnect = true
        mainHandler.removeCallbacksAndMessages(null)
        webSocket?.close(1000, "Desconectado pelo usuário")
        webSocket = null
        _connectionState.update {
            it.copy(isConnected = false, isConnecting = false, error = null)
        }
        _activeBoardAnimation.value = null
    }
}
