package com.magicalathlete.p2p.network

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    val statusMessage: String = "Ative Wi-Fi e Localização (GPS) antes de criar ou buscar sala"
)

class WifiDirectManager(private val context: Context) {

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var connectionAttemptId = 0
    @Volatile private var connectionEventVersion = 0
    private var connectionTimeout: Runnable? = null
    private val diagnosticLock = Any()
    private val diagnosticLines = ArrayDeque<String>()
    private val diagnosticStartedAt = System.currentTimeMillis()

    private fun logDiagnostic(event: String) {
        val elapsed = System.currentTimeMillis() - diagnosticStartedAt
        val line = "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())} +${elapsed}ms $event"
        synchronized(diagnosticLock) {
            diagnosticLines.addLast(line)
            while (diagnosticLines.size > 300) diagnosticLines.removeFirst()
        }
        Log.i("MagicalP2P-DIAG", line)
    }

    fun logTransportDiagnostic(event: String) = logDiagnostic("WIFI_NETWORK: $event")

    fun getDiagnosticReport(): String {
        val header = buildString {
            appendLine("MAGICAL ATHLETE - RELATÓRIO WI-FI DIRECT")
            appendLine("Fabricante: ${Build.MANUFACTURER}")
            appendLine("Modelo: ${Build.MODEL}")
            appendLine("Android SDK: ${Build.VERSION.SDK_INT}")
            appendLine("Canal P2P inicializado: ${channel != null}")
            appendLine("Gerado em: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
            appendLine("--- EVENTOS ---")
        }
        return header + synchronized(diagnosticLock) { diagnosticLines.joinToString("\n") }
    }

    // Android may disconnect the app's P2P framework channel. Keep a listener
    // and reinitialize it instead of continuing to use a stale Channel object.
    private val channelListener = object : WifiP2pManager.ChannelListener {
        override fun onChannelDisconnected() {
            logDiagnostic("CHANNEL_DISCONNECTED callback recebido")
            mainHandler.post {
                connectionAttemptId++
                connectionTimeout?.let(mainHandler::removeCallbacks)
                connectionTimeout = null
                channel = null
                _p2pState.update {
                    it.copy(
                        isConnected = false,
                        isGroupOwner = false,
                        groupOwnerIp = "",
                        statusMessage = "O canal interno do Wi-Fi Direct foi desconectado pelo Android. Restabelecendo o serviço..."
                    )
                }
                channel = manager?.initialize(context, context.mainLooper, this)
                if (channel == null) {
                    _p2pState.update {
                        it.copy(statusMessage = "Não foi possível restabelecer o canal interno do Wi-Fi Direct. Feche e abra o aplicativo.")
                    }
                } else {
                    _p2pState.update {
                        it.copy(statusMessage = "Canal Wi-Fi Direct restabelecido. Inicie uma nova busca de aparelhos.")
                    }
                }
            }
        }
    }

    private val _p2pState = MutableStateFlow(WifiDirectUiState(isSupported = manager != null))
    val p2pState: StateFlow<WifiDirectUiState> = _p2pState.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    logDiagnostic("BROADCAST WIFI_P2P_STATE_CHANGED state=$state (enabled=${WifiP2pManager.WIFI_P2P_STATE_ENABLED})")
                    if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        _p2pState.update {
                            it.copy(statusMessage = "Ative o Wi-Fi do celular para usar o Wi-Fi Direct")
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    logDiagnostic("BROADCAST WIFI_P2P_PEERS_CHANGED")
                    requestPeers()
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val networkInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO, android.net.NetworkInfo::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO) as? android.net.NetworkInfo
                    }
                    connectionEventVersion++
                    val eventVersion = connectionEventVersion
                    logDiagnostic("BROADCAST WIFI_P2P_CONNECTION_CHANGED eventVersion=$eventVersion; networkState=${networkInfo?.state}; isConnected=${networkInfo?.isConnected}; detailedState=${networkInfo?.detailedState}")
                    if (networkInfo?.state == android.net.NetworkInfo.State.DISCONNECTED) {
                        _p2pState.update {
                            it.copy(
                                isConnected = false,
                                isGroupOwner = false,
                                groupOwnerIp = "",
                                statusMessage = "Wi-Fi Direct desconectado pelo Android."
                            )
                        }
                    }
                    checkConnectionInfo(eventVersion)
                    requestGroupDetails()
                }
                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    val localDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE, WifiP2pDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE) as? WifiP2pDevice
                    }
                    logDiagnostic("BROADCAST WIFI_P2P_THIS_DEVICE_CHANGED name=${localDevice?.deviceName}; address=${localDevice?.deviceAddress}; status=${localDevice?.status} (${deviceStatusLabel(localDevice?.status)})")
                }
            }
        }
    }

    fun register() {
        val mgr = manager ?: return
        logDiagnostic("register(): inicializando canal P2P; SDK=${Build.VERSION.SDK_INT}; fabricante=${Build.MANUFACTURER}; modelo=${Build.MODEL}")
        channel = mgr.initialize(context, context.mainLooper, channelListener)
        logDiagnostic("register(): initialize retornou channel=${channel != null}")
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
        checkConnectionInfo()
    }

    fun unregister() {
        runCatching { context.unregisterReceiver(receiver) }
    }

    private fun checkPrerequisites(): String? {
        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiMgr?.isWifiEnabled == false) {
            return "O Wi-Fi está desligado. Ligue o Wi-Fi nos dois celulares."
        }
        val locMgr = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val locEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locMgr?.isLocationEnabled == true
        } else {
            true
        }
        if (!locEnabled) {
            return "A Localização (GPS) está desligada! O Android exige GPS ligado para Wi-Fi Direct."
        }
        return null
    }

    private fun deviceStatusLabel(status: Int?): String = when (status) {
        WifiP2pDevice.AVAILABLE -> "AVAILABLE"
        WifiP2pDevice.INVITED -> "INVITED"
        WifiP2pDevice.CONNECTED -> "CONNECTED"
        WifiP2pDevice.FAILED -> "FAILED"
        WifiP2pDevice.UNAVAILABLE -> "UNAVAILABLE"
        else -> "UNKNOWN"
    }

    @SuppressLint("MissingPermission")
    private fun checkConnectionInfo(expectedEventVersion: Int = connectionEventVersion) {
        val mgr = manager ?: return
        val ch = channel ?: return
        logDiagnostic("REQUEST requestConnectionInfo()")
        try {
            mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                if (expectedEventVersion != connectionEventVersion) {
                    logDiagnostic("CALLBACK requestConnectionInfo ignorado por obsolescência; callbackVersion=$expectedEventVersion; currentVersion=$connectionEventVersion")
                    return@requestConnectionInfo
                }
                logDiagnostic("CALLBACK requestConnectionInfo eventVersion=$expectedEventVersion; infoNull=${info == null}; groupFormed=${info?.groupFormed}; isGroupOwner=${info?.isGroupOwner}; groupOwnerAddress=${info?.groupOwnerAddress?.hostAddress}")
                if (info != null && info.groupFormed) {
                val ownerIp = info.groupOwnerAddress?.hostAddress.orEmpty()
                if (ownerIp.isBlank()) {
                    _p2pState.update {
                        it.copy(
                            isConnected = false,
                            isGroupOwner = info.isGroupOwner,
                            groupOwnerIp = "",
                            statusMessage = "O Android informou que o grupo foi formado, mas não forneceu o IP do Host. Aguardando atualização da rede..."
                        )
                    }
                    return@requestConnectionInfo
                }
                connectionTimeout?.let(mainHandler::removeCallbacks)
                connectionTimeout = null
                _p2pState.update {
                    it.copy(
                        isConnected = true,
                        isGroupOwner = info.isGroupOwner,
                        groupOwnerIp = ownerIp,
                        statusMessage = if (info.isGroupOwner)
                            "Grupo Wi-Fi Direct confirmado. Este aparelho é o Host ($ownerIp). Iniciando servidor..."
                        else
                            "Grupo Wi-Fi Direct confirmado. Host em $ownerIp. Abrindo conexão..."
                    )
                }
                requestGroupDetails()
            } else {
                _p2pState.update {
                    it.copy(
                        isConnected = false,
                        isGroupOwner = false,
                        groupOwnerIp = "",
                        networkName = "",
                        passphrase = "",
                        statusMessage = if (it.pendingPlayerName.isNotBlank() && it.statusMessage.contains("conect", ignoreCase = true))
                            it.statusMessage
                        else
                            "Ainda não há grupo Wi-Fi Direct formado."
                    )
                }
            }
            }
        } catch (error: Exception) {
            logDiagnostic("EXCEPTION requestConnectionInfo: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun createHostGroup(playerName: String, requestedSsid: String, requestedPassphrase: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        checkPrerequisites()?.let { err ->
            _p2pState.update { it.copy(statusMessage = err) }
            return
        }

        val cleanSsid = requestedSsid.trim()
        val validSsid = Regex("^DIRECT-[A-Za-z0-9]{2}[A-Za-z0-9_-]{0,23}$").matches(cleanSsid)
        val validPassphrase = requestedPassphrase.length in 8..63 &&
            requestedPassphrase.all { it.code in 33..126 }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && (!validSsid || !validPassphrase)) {
            _p2pState.update {
                it.copy(statusMessage = "SSID inválido. Use DIRECT-XY seguido de até 23 caracteres (máximo 32 no total) e senha ASCII de 8 a 63 caracteres.")
            }
            return
        }

        _p2pState.update {
            it.copy(
                pendingPlayerName = playerName.trim(),
                statusMessage = "Limpando sessões antigas e criando grupo Host..."
            )
        }
        mgr.stopPeerDiscovery(ch, null)
        mgr.cancelConnect(ch, null)
        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                mainHandler.postDelayed({
                    startGroupInternal(mgr, ch, cleanSsid, requestedPassphrase)
                }, 400)
            }
            override fun onFailure(reason: Int) {
                mainHandler.postDelayed({
                    startGroupInternal(mgr, ch, cleanSsid, requestedPassphrase)
                }, 400)
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun startGroupInternal(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        requestedSsid: String,
        requestedPassphrase: String
    ) {
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _p2pState.update {
                    it.copy(
                        isConnected = false,
                        isGroupOwner = false,
                        groupOwnerIp = "",
                        networkName = "",
                        passphrase = "",
                        statusMessage = "Solicitação de grupo aceita. Aguardando o Android confirmar a conexão Wi-Fi Direct..."
                    )
                }
                mainHandler.postDelayed({ checkConnectionInfo() }, 700)
            }

            override fun onFailure(reason: Int) {
                val msg = if (reason == WifiP2pManager.BUSY) {
                    "Wi-Fi Direct ocupado (código 2). Desligue e ligue o Wi-Fi deste aparelho e tente novamente."
                } else {
                    "Falha ao criar grupo P2P (código $reason). Verifique Wi-Fi e Localização (GPS)."
                }
                logDiagnostic("createGroup falhou: reason=$reason; ssid=$requestedSsid")
                _p2pState.update { it.copy(statusMessage = msg) }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val config = WifiP2pConfig.Builder()
                    .setNetworkName(requestedSsid)
                    .setPassphrase(requestedPassphrase)
                    .build()
                logDiagnostic("createGroup customizado solicitado; ssid=$requestedSsid")
                mgr.createGroup(ch, config, listener)
            } else {
                logDiagnostic("SDK < 29; criando grupo com SSID/senha gerados pelo Android")
                mgr.createGroup(ch, listener)
            }
        } catch (error: Exception) {
            logDiagnostic("EXCEPTION createGroup: ${error.javaClass.simpleName}: ${error.message}")
            _p2pState.update {
                it.copy(statusMessage = "Falha ao configurar a rede do Host: ${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        checkPrerequisites()?.let { err ->
            _p2pState.update { it.copy(statusMessage = err) }
            return
        }

        _p2pState.update { it.copy(isDiscovering = true, statusMessage = "Reiniciando busca de salas próximas...") }
        mgr.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = startDiscoveryInternal(mgr, ch)
            override fun onFailure(reason: Int) = startDiscoveryInternal(mgr, ch)
        })
    }

    @SuppressLint("MissingPermission")
    private fun startDiscoveryInternal(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _p2pState.update { it.copy(statusMessage = "Buscando aparelhos... (deixe a tela do Host aberta)") }
                requestPeers()
            }

            override fun onFailure(reason: Int) {
                val msg = if (reason == WifiP2pManager.BUSY) {
                    "Sistema ocupado (código 2): já existe uma busca ativa ou o Wi-Fi Direct travou. Aguarde 3s ou reinicie o Wi-Fi."
                } else {
                    "Erro ao buscar salas (código $reason). Ligue o GPS/Localização."
                }
                _p2pState.update { it.copy(isDiscovering = false, statusMessage = msg) }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        logDiagnostic("REQUEST requestPeers()")
        try {
            mgr.requestPeers(ch) { peerList ->
            val devices = peerList?.deviceList?.toList().orEmpty()
            logDiagnostic("CALLBACK requestPeers count=${devices.size}; peers=${devices.joinToString(separator = " || ") { d -> "name=${d.deviceName},address=${d.deviceAddress},status=${d.status}(${deviceStatusLabel(d.status)})" }}")
            _p2pState.update {
                it.copy(
                    peers = devices,
                    statusMessage = if (devices.isEmpty())
                        "Nenhuma sala encontrada ainda... Verifique se o GPS está ligado."
                    else
                        "${devices.size} aparelho(s) encontrado(s). Toque em Conectar."
                )
            }
        }
        } catch (error: Exception) {
            logDiagnostic("EXCEPTION requestPeers: ${error.javaClass.simpleName}: ${error.message}")
        }
    }


    @SuppressLint("MissingPermission")
    fun connectToPeer(device: WifiP2pDevice, playerName: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        checkPrerequisites()?.let { err ->
            _p2pState.update { it.copy(statusMessage = err) }
            return
        }

        connectionAttemptId++
        val attemptId = connectionAttemptId
        val startedAt = System.currentTimeMillis()
        logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " start; peerName=" + device.deviceName + "; peerStatus=" + device.status + "; channelValid=" + (channel != null))
        connectionTimeout?.let(mainHandler::removeCallbacks)
        connectionTimeout = null
        _p2pState.update {
            it.copy(
                pendingPlayerName = playerName.trim(),
                isConnected = false,
                isGroupOwner = false,
                groupOwnerIp = "",
                networkName = "",
                passphrase = "",
                isDiscovering = false,
                statusMessage = "Preparando conexão Wi-Fi Direct com " + device.deviceName + "..."
            )
        }

        fun failIfCurrent(message: String) {
            if (attemptId != connectionAttemptId) return
            connectionTimeout?.let(mainHandler::removeCallbacks)
            connectionTimeout = null
            _p2pState.update {
                it.copy(
                    pendingPlayerName = "",
                    isConnected = false,
                    isGroupOwner = false,
                    groupOwnerIp = "",
                    statusMessage = message
                )
            }
            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " encerrada: " + message)
        }

        fun beginConnect() {
            if (attemptId != connectionAttemptId) return
            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " etapa=connect; elapsed=" + (System.currentTimeMillis() - startedAt) + "ms")
            _p2pState.update {
                it.copy(statusMessage = "Solicitando conexão Wi-Fi Direct com " + device.deviceName + "...")
            }
            val config = WifiP2pConfig().apply {
                deviceAddress = device.deviceAddress
                wps.setup = WpsInfo.PBC
                groupOwnerIntent = 0
            }
            try {
                logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " chamando connect(); address=" + config.deviceAddress + "; wps=PBC; groupOwnerIntent=0")
                mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " connect onSuccess; elapsed=" + (System.currentTimeMillis() - startedAt) + "ms")
                        if (attemptId != connectionAttemptId) return
                        _p2pState.update {
                            it.copy(statusMessage = "Solicitação aceita pelo Android. Aguardando formação do grupo com " + device.deviceName + "...")
                        }
                        connectionTimeout?.let(mainHandler::removeCallbacks)
                        val timeout = Runnable {
                            if (attemptId != connectionAttemptId || _p2pState.value.isConnected) return@Runnable
                            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " timeout; consultando estado P2P")
                            checkConnectionInfo()
                            mainHandler.postDelayed({
                                if (attemptId == connectionAttemptId && !_p2pState.value.isConnected) {
                                    failIfCurrent("O Android não confirmou a conexão com " + device.deviceName + ". Mantenha o Host aberto e tente novamente.")
                                }
                            }, 1800)
                        }
                        connectionTimeout = timeout
                        mainHandler.postDelayed(timeout, 25000)
                    }

                    override fun onFailure(reason: Int) {
                        logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " connect onFailure reason=" + reason + "; elapsed=" + (System.currentTimeMillis() - startedAt) + "ms")
                        if (attemptId != connectionAttemptId) return
                        val detail = when (reason) {
                            WifiP2pManager.BUSY -> "O serviço Wi-Fi Direct está ocupado (BUSY). Aguarde alguns segundos antes de tentar novamente."
                            WifiP2pManager.ERROR -> "O Android retornou ERROR ao iniciar a conexão. Nenhuma limpeza forçada será executada."
                            WifiP2pManager.P2P_UNSUPPORTED -> "Este aparelho não oferece suporte a Wi-Fi Direct."
                            else -> "O Android recusou a solicitação (código " + reason + ")."
                        }
                        failIfCurrent("Não foi possível iniciar a conexão com " + device.deviceName + ". " + detail)
                    }
                })
            } catch (error: SecurityException) {
                logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " SecurityException em connect: " + error.javaClass.simpleName + ": " + error.message)
                failIfCurrent("Permissão necessária para Wi-Fi Direct não concedida: " + (error.message ?: "sem detalhes"))
            } catch (error: Exception) {
                logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " exception em connect: " + error.javaClass.simpleName + ": " + error.message)
                failIfCurrent("Falha ao solicitar Wi-Fi Direct: " + (error.message ?: error.javaClass.simpleName))
            }
        }

        fun inspectExistingSession() {
            if (attemptId != connectionAttemptId) return
            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " consultando sessão local antes de conectar")
            try {
                mgr.requestConnectionInfo(ch) { info ->
                    if (attemptId != connectionAttemptId) return@requestConnectionInfo
                    logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " preflight connectionInfo groupFormed=" + info?.groupFormed + "; isGroupOwner=" + info?.isGroupOwner)
                    mgr.requestGroupInfo(ch) { group ->
                        if (attemptId != connectionAttemptId) return@requestGroupInfo
                        val hasGroup = info?.groupFormed == true || group != null
                        logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " preflight groupInfo exists=" + (group != null) + "; networkName=" + group?.networkName + "; clients=" + (group?.clientList?.size ?: 0))
                        if (!hasGroup) {
                            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " sem grupo local; conectando sem cancelConnect/removeGroup")
                            beginConnect()
                            return@requestGroupInfo
                        }

                        _p2pState.update { it.copy(statusMessage = "Encerrando grupo Wi-Fi Direct anterior...") }
                        logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " grupo anterior detectado; chamando apenas removeGroup()")
                        try {
                            mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " removeGroup onSuccess")
                                    if (attemptId == connectionAttemptId) mainHandler.postDelayed({ beginConnect() }, 700)
                                }

                                override fun onFailure(reason: Int) {
                                    logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " removeGroup onFailure reason=" + reason)
                                    if (attemptId != connectionAttemptId) return
                                    if (reason == WifiP2pManager.BUSY) {
                                        failIfCurrent("O Wi-Fi Direct continua ocupado ao encerrar a sessão anterior (BUSY). Aguarde e tente novamente.")
                                    } else {
                                        mainHandler.postDelayed({
                                            if (attemptId != connectionAttemptId) return@postDelayed
                                            mgr.requestConnectionInfo(ch) { latestInfo ->
                                                if (attemptId != connectionAttemptId) return@requestConnectionInfo
                                                mgr.requestGroupInfo(ch) { latestGroup ->
                                                    if (attemptId != connectionAttemptId) return@requestGroupInfo
                                                    val stillHasGroup = latestInfo?.groupFormed == true || latestGroup != null
                                                    logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " pós-removeGroup stillHasGroup=" + stillHasGroup)
                                                    if (stillHasGroup) {
                                                        failIfCurrent("O Android não liberou o grupo P2P anterior (código " + reason + "). Nenhuma nova conexão foi iniciada.")
                                                    } else {
                                                        beginConnect()
                                                    }
                                                }
                                            }
                                        }, 500)
                                    }
                                }
                            })
                        } catch (error: Exception) {
                            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " exception removeGroup: " + error.javaClass.simpleName + ": " + error.message)
                            failIfCurrent("Falha ao encerrar a sessão P2P anterior: " + (error.message ?: error.javaClass.simpleName))
                        }
                    }
                }
            } catch (error: Exception) {
                logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " exception preflight: " + error.javaClass.simpleName + ": " + error.message)
                failIfCurrent("Não foi possível consultar o estado atual do Wi-Fi Direct: " + (error.message ?: error.javaClass.simpleName))
            }
        }

        val preparationTimeout = Runnable {
            if (attemptId == connectionAttemptId && !_p2pState.value.isConnected) {
                failIfCurrent("O Android demorou para preparar o Wi-Fi Direct. Desative e reative o Wi-Fi e tente novamente.")
            }
        }
        connectionTimeout = preparationTimeout
        mainHandler.postDelayed(preparationTimeout, 15000)

        try {
            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " stopPeerDiscovery() chamado")
            mgr.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " stopPeerDiscovery onSuccess")
                    inspectExistingSession()
                }
                override fun onFailure(reason: Int) {
                    logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " stopPeerDiscovery onFailure reason=" + reason + "; consultando estado")
                    inspectExistingSession()
                }
            })
        } catch (error: Exception) {
            logDiagnostic("CONNECT_ATTEMPT #" + attemptId + " exception stopPeerDiscovery: " + error.javaClass.simpleName + ": " + error.message)
            inspectExistingSession()
        }
    }

    @SuppressLint("MissingPermission")
    fun leaveGroup() {
        val mgr = manager
        val ch = channel
        connectionAttemptId++
        connectionTimeout?.let(mainHandler::removeCallbacks)
        connectionTimeout = null
        logDiagnostic("leaveGroup(): usuário solicitou retorno à tela inicial; encerrando sessão P2P")
        _p2pState.update {
            it.copy(
                isDiscovering = false,
                isConnected = false,
                isGroupOwner = false,
                groupOwnerIp = "",
                networkName = "",
                passphrase = "",
                pendingPlayerName = "",
                peers = emptyList(),
                statusMessage = "Sala encerrada. Você voltou à tela inicial."
            )
        }
        if (mgr != null && ch != null) {
            runCatching {
                mgr.stopPeerDiscovery(ch, null)
                mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        logDiagnostic("leaveGroup(): removeGroup onSuccess")
                    }
                    override fun onFailure(reason: Int) {
                        logDiagnostic("leaveGroup(): removeGroup onFailure reason=$reason")
                    }
                })
            }.onFailure {
                logDiagnostic("leaveGroup(): exception ${it.javaClass.simpleName}: ${it.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupDetails() {
        val mgr = manager ?: return
        val ch = channel ?: return
        logDiagnostic("REQUEST requestGroupInfo()")
        try {
            mgr.requestGroupInfo(ch) { group ->
            logDiagnostic("CALLBACK requestGroupInfo groupNull=${group == null}; networkName=${group?.networkName}; isGroupOwner=${group?.isGroupOwner}; owner=${group?.owner?.deviceName}/${group?.owner?.deviceAddress}; clients=${group?.clientList?.joinToString { d -> "${d.deviceName}/${d.deviceAddress}/${deviceStatusLabel(d.status)}" }}")
            if (group != null) {
                _p2pState.update {
                    it.copy(
                        networkName = group.networkName ?: "",
                        passphrase = group.passphrase ?: ""
                    )
                }
            }
        }
        } catch (error: Exception) {
            logDiagnostic("EXCEPTION requestGroupInfo: ${error.javaClass.simpleName}: ${error.message}")
        }
    }
}