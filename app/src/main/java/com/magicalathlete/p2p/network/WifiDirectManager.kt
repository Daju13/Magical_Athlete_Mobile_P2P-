package com.magicalathlete.p2p.network

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class WifiDirectUiState(
    val isSupported: Boolean = true,
    val isDiscovering: Boolean = false,
    val isConnected: Boolean = false,
    val isGroupOwner: Boolean = false,
    val groupOwnerIp: String = "",
    val networkName: String = "",
    val passphrase: String = "",
    val pendingPlayerName: String = "",
    val peers: List<WifiP2pDevice> = emptyList(),
    val statusMessage: String = "Pronto para criar ou buscar sala via Wi-Fi Direct"
)

class WifiDirectManager(private val context: Context) {

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null

    private val _p2pState = MutableStateFlow(WifiDirectUiState(isSupported = manager != null))
    val p2pState: StateFlow<WifiDirectUiState> = _p2pState.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    if (!enabled) {
                        _p2pState.update {
                            it.copy(statusMessage = "Ative o Wi-Fi do celular para usar o Wi-Fi Direct")
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    requestPeers()
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    manager?.requestConnectionInfo(channel) { info: WifiP2pInfo? ->
                        if (info != null && info.groupFormed) {
                            val ownerIp = info.groupOwnerAddress?.hostAddress ?: "192.168.49.1"
                            _p2pState.update {
                                it.copy(
                                    isConnected = true,
                                    isGroupOwner = info.isGroupOwner,
                                    groupOwnerIp = ownerIp,
                                    statusMessage = if (info.isGroupOwner)
                                        "Sala Host ativa ($ownerIp)"
                                    else
                                        "Conectado ao Host ($ownerIp)"
                                )
                            }
                            requestGroupDetails()
                        } else {
                            _p2pState.update {
                                it.copy(isConnected = false, groupOwnerIp = "")
                            }
                        }
                    }
                }
            }
        }
    }

    fun register() {
        val mgr = manager ?: return
        channel = mgr.initialize(context, context.mainLooper, null)
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }

    fun unregister() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    @SuppressLint("MissingPermission")
    fun createHostGroup(playerName: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        _p2pState.update {
            it.copy(
                pendingPlayerName = playerName.trim(),
                statusMessage = "Criando grupo Wi-Fi Direct..."
            )
        }
        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = startGroupInternal(mgr, ch)
            override fun onFailure(reason: Int) = startGroupInternal(mgr, ch)
        })
    }

    @SuppressLint("MissingPermission")
    private fun startGroupInternal(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _p2pState.update {
                    it.copy(
                        isConnected = true,
                        isGroupOwner = true,
                        groupOwnerIp = "192.168.49.1",
                        statusMessage = "Grupo Host criado! Aguardando jogadores..."
                    )
                }
                requestGroupDetails()
            }

            override fun onFailure(reason: Int) {
                _p2pState.update {
                    it.copy(statusMessage = "Falha ao criar grupo P2P (código $reason). Verifique se o Wi-Fi está ligado.")
                }
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        _p2pState.update { it.copy(isDiscovering = true, statusMessage = "Buscando aparelhos próximos...") }
        mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                requestPeers()
            }

            override fun onFailure(reason: Int) {
                _p2pState.update {
                    it.copy(isDiscovering = false, statusMessage = "Erro ao buscar salas (código $reason)")
                }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.requestPeers(ch) { peerList ->
            val devices = peerList?.deviceList?.toList().orEmpty()
            _p2pState.update {
                it.copy(
                    peers = devices,
                    statusMessage = if (devices.isEmpty()) "Nenhuma sala encontrada ainda..."
                    else "${devices.size} aparelho(s) encontrado(s)"
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(device: WifiP2pDevice, playerName: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        _p2pState.update {
            it.copy(
                pendingPlayerName = playerName.trim(),
                statusMessage = "Conectando a ${device.deviceName}..."
            )
        }
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            wps.setup = WpsInfo.PBC
            groupOwnerIntent = 0 // Garante que o cliente não assuma como Group Owner
        }
        mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _p2pState.update { it.copy(statusMessage = "Solicitação enviada para ${device.deviceName}...") }
            }

            override fun onFailure(reason: Int) {
                _p2pState.update { it.copy(statusMessage = "Falha ao conectar (código $reason)") }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupDetails() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.requestGroupInfo(ch) { group ->
            if (group != null) {
                _p2pState.update {
                    it.copy(
                        networkName = group.networkName ?: "",
                        passphrase = group.passphrase ?: ""
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun closeGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.removeGroup(ch, null)
    }
}