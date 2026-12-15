package com.magicalathlete.p2p.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WifiNetworkConnectionState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val statusMessage: String = "Informe o SSID e a senha exibidos na sala do Host."
)

/**
 * Solicita uma conexão Wi-Fi local por SSID/senha e mantém a Network obtida.
 * Os sockets do jogo devem usar Network.socketFactory para não depender da rota padrão.
 */
class WifiNetworkConnector(
    context: Context,
    private val onDiagnostic: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _state = MutableStateFlow(WifiNetworkConnectionState())
    val state: StateFlow<WifiNetworkConnectionState> = _state.asStateFlow()

    @Volatile private var activeNetwork: Network? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var generation = 0

    fun connect(
        ssid: String,
        passphrase: String,
        onConnected: (Network, String) -> Unit
    ) {
        disconnect()
        val attempt = ++generation
        val cleanSsid = ssid.trim()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _state.value = WifiNetworkConnectionState(statusMessage = "Este método exige Android 10 (API 29) ou superior.")
            return
        }
        if (cleanSsid.isBlank() || passphrase.length !in 8..63) {
            _state.value = WifiNetworkConnectionState(statusMessage = "Informe o SSID e uma senha WPA2 válida (8 a 63 caracteres).")
            return
        }

        val specifier = try {
            WifiNetworkSpecifier.Builder()
                .setSsid(cleanSsid)
                .setWpa2Passphrase(passphrase)
                .build()
        } catch (error: Exception) {
            _state.value = WifiNetworkConnectionState(
                statusMessage = "Não foi possível preparar a rede: ${error.message ?: error.javaClass.simpleName}"
            )
            return
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        _state.value = WifiNetworkConnectionState(
            isConnecting = true,
            statusMessage = "Solicitando entrada em ${cleanSsid}. Aceite a confirmação de rede do Android."
        )

        var connectionDelivered = false
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (attempt != generation) return
                activeNetwork = network
                Log.i(TAG, "onAvailable network=$network ssid=$cleanSsid")
                onDiagnostic("onAvailable ssid=$cleanSsid network=$network")
                val gateway = gatewayOf(connectivityManager.getLinkProperties(network))
                if (gateway == null) {
                    _state.value = WifiNetworkConnectionState(
                        isConnecting = true,
                        statusMessage = "Rede conectada; aguardando a rota local do Host..."
                    )
                    return
                }
                _state.value = WifiNetworkConnectionState(
                    isConnected = true,
                    statusMessage = "Rede Wi-Fi Direct conectada. Host localizado em $gateway."
                )
                if (!connectionDelivered) {
                    connectionDelivered = true
                    onConnected(network, gateway)
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (attempt != generation || network != activeNetwork) return
                val gateway = gatewayOf(linkProperties) ?: return
                Log.i(TAG, "onLinkPropertiesChanged gateway=$gateway routes=${linkProperties.routes}")
                onDiagnostic("onLinkPropertiesChanged gateway=$gateway routes=${linkProperties.routes}")
                _state.value = WifiNetworkConnectionState(
                    isConnected = true,
                    statusMessage = "Rede Wi-Fi Direct conectada. Host localizado em $gateway."
                )
                if (!connectionDelivered) {
                    connectionDelivered = true
                    onConnected(network, gateway)
                }
            }

            override fun onUnavailable() {
                if (attempt != generation) return
                Log.w(TAG, "onUnavailable ssid=$cleanSsid")
                onDiagnostic("onUnavailable ssid=$cleanSsid")
                activeNetwork = null
                _state.value = WifiNetworkConnectionState(
                    statusMessage = "O Android não conseguiu entrar na rede. Confira SSID, senha, distância e se o Host continua ativo."
                )
            }

            override fun onLost(network: Network) {
                if (attempt != generation || network != activeNetwork) return
                Log.w(TAG, "onLost network=$network")
                onDiagnostic("onLost network=$network")
                activeNetwork = null
                _state.value = WifiNetworkConnectionState(
                    statusMessage = "A conexão Wi-Fi Direct foi perdida."
                )
            }
        }
        callback = networkCallback
        try {
            connectivityManager.requestNetwork(request, networkCallback, 60_000)
        } catch (error: Exception) {
            callback = null
            onDiagnostic("requestNetwork exception: ${error.javaClass.simpleName}: ${error.message}")
            _state.value = WifiNetworkConnectionState(
                statusMessage = "Falha ao solicitar a rede: ${error.message ?: error.javaClass.simpleName}"
            )
        }
    }

    fun disconnect() {
        generation++
        callback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
        callback = null
        activeNetwork = null
        _state.value = WifiNetworkConnectionState()
    }

    private fun gatewayOf(properties: LinkProperties?): String? {
        val gateway = properties?.routes
            ?.mapNotNull { it.gateway }
            ?.firstOrNull { it is Inet4Address && !it.isAnyLocalAddress }
        // Wi-Fi Direct normalmente usa 192.168.49.1 como Group Owner. Só usa
        // esse padrão quando o Android não publica um gateway em LinkProperties.
        return gateway?.hostAddress ?: "192.168.49.1"
    }

    companion object {
        private const val TAG = "MagicalWiFiNetwork"
    }
}
