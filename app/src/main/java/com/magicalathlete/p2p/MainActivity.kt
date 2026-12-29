package com.magicalathlete.p2p

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicalathlete.p2p.audio.GameAudioManager
import com.magicalathlete.p2p.ar.IndependentArPrototypeActivity
import com.magicalathlete.p2p.ar.ArRaceAction
import com.magicalathlete.p2p.ar.ArRaceSession
import com.magicalathlete.p2p.network.*
import com.magicalathlete.p2p.ui.*
import kotlinx.coroutines.flow.collect

class MainActivity : ComponentActivity() {
    private var raceImmersiveMode = false
    private var introImmersiveMode = false

    fun setIntroImmersiveMode(enabled: Boolean) {
        introImmersiveMode = enabled
        applySystemUiMode()
    }

    fun setRaceImmersiveMode(enabled: Boolean) {
        raceImmersiveMode = enabled
        applySystemUiMode()
    }

    private fun applySystemUiMode() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (raceImmersiveMode || introImmersiveMode) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemUiMode()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MagicalAthleteP2PTheme {
                IntroVideoGate {
                    AppRoot()
                }
            }
        }
    }
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val audioManager = remember { GameAudioManager(context) }
    DisposableEffect(audioManager) { onDispose { audioManager.release() } }
    val wifiDirect = remember { WifiDirectManager(context) }
    val repository = remember { GameClientRepository(context) }
    val wifiNetworkConnector = remember { WifiNetworkConnector(context) { event -> wifiDirect.logTransportDiagnostic(event) } }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        }.toTypedArray()
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    DisposableEffect(Unit) {
        permLauncher.launch(requiredPermissions)
        wifiDirect.register()
        onDispose {
            wifiDirect.unregister()
            repository.disconnect()
            wifiNetworkConnector.disconnect()
        }
    }

    val p2pState by wifiDirect.p2pState.collectAsState()
    val connState by repository.connectionState.collectAsState()
    val wifiNetworkState by wifiNetworkConnector.state.collectAsState()
    val playerState by repository.playerState.collectAsState()
    val publicState by repository.publicState.collectAsState()
    val activeAnimation by repository.activeBoardAnimation.collectAsState()

    // The 2D race screen is removed after the final animation. Publish the
    // authoritative terminal snapshot here so the still-open AR Activity can
    // switch from the live board to the same podium shown in 2D.
    SideEffect {
        if (
            connState.isConnected &&
            playerState.phase != "RACING" &&
            activeAnimation == null
        ) {
            ArRaceSession.publish(
                publicState = publicState,
                animatedPositions = publicState.players.associate { it.id to it.position.toFloat() },
                playerState = playerState,
                animationEvent = null,
                isHost = connState.isHost
            )
        }
    }

    var showBoardManually by remember { mutableStateOf(false) }
    var arActivityLaunched by remember { mutableStateOf(false) }

    // AR HUD actions are routed through the same repository commands as 2D.
    LaunchedEffect(repository) {
        ArRaceSession.actions.collect { action ->
            when (action) {
                is ArRaceAction.RollDice -> repository.sendMessage(
                    """{"type":"ROLL_DICE","isReroll":${action.isReroll},"doubleRocket":${action.doubleRocket},"jogLegs":${action.jogLegs}}"""
                )
                is ArRaceAction.PromptChoice -> repository.sendMessage(
                    """{"type":"PROMPT_RESPONSE","choiceId":"${action.choiceId}"}"""
                )
                ArRaceAction.AnimationFinished -> repository.clearAnimationAndAck()
                ArRaceAction.NextRace -> repository.sendMessage("""{"type":"NEXT_RACE"}""")
                ArRaceAction.ResetLobby -> repository.sendMessage("""{"type":"RESET_LOBBY"}""")
            }
        }
    }

    // Each race is an independent AR session. All inter-race screens remain
    // in the normal 2D flow; the next AR session starts only when RACING begins.
    LaunchedEffect(connState.isConnected, playerState.displayMode, playerState.phase) {
        if (!connState.isConnected || playerState.displayMode != "AR") {
            arActivityLaunched = false
        } else if (playerState.phase == "RACING") {
            if (!arActivityLaunched) {
                arActivityLaunched = true
                context.startActivity(Intent(context, IndependentArPrototypeActivity::class.java))
            }
        } else {
            arActivityLaunched = false
        }
    }

    LaunchedEffect(connState.isConnected, playerState.phase, activeAnimation?.seqId) {
        val raceBoardVisible = playerState.phase == "RACING" ||
            (playerState.phase in setOf("FINISHED", "GAME_OVER") && activeAnimation != null)
        (context as? MainActivity)?.setRaceImmersiveMode(
            connState.isConnected && raceBoardVisible
        )
        // A tela inicial de conexão fica em retrato. Depois de entrar na sala,
        // lobby de espera, draft, escalação, corrida e pódio usam paisagem.
        (context as? Activity)?.requestedOrientation =
            if (connState.isConnected) {
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
    }

    LaunchedEffect(p2pState.isConnected, p2pState.isGroupOwner, p2pState.groupOwnerIp, p2pState.pendingPlayerName) {
        if (p2pState.isConnected && p2pState.isGroupOwner &&
            p2pState.pendingPlayerName.isNotBlank() &&
            !connState.isConnected &&
            !connState.isConnecting
        ) {
            val targetIp = if (p2pState.isGroupOwner) {
                "127.0.0.1"
            } else {
                p2pState.groupOwnerIp
            }

            // A client must never connect to its own loopback interface.
            if (!p2pState.isGroupOwner && (targetIp.isBlank() || targetIp == "127.0.0.1" || targetIp == "0.0.0.0")) {
                repository.disconnect()
            } else {
                repository.connect(
                    targetIp,
                    8080,
                    p2pState.pendingPlayerName,
                    p2pState.isGroupOwner
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MagicalPalette.Ink)
    ) {
        if (!connState.isConnected) {
            LobbyConnectScreen(
                p2pState = p2pState,
                connectionError = connState.error,
                networkStatus = wifiNetworkState.statusMessage,
                audioManager = audioManager,
                onCreateHost = { playerName, ssid, passphrase ->
                    repository.disconnect()
                    wifiNetworkConnector.disconnect()
                    HostForegroundService.start(context)
                    wifiDirect.createHostGroup(playerName, ssid, passphrase)
                },
                onConnectViaNetwork = { ssid, passphrase, playerName ->
                    repository.disconnect()
                    HostForegroundService.stop(context)
                    wifiNetworkConnector.connect(ssid, passphrase) { network, gatewayIp ->
                        repository.connect(
                            gatewayIp,
                            8080,
                            playerName,
                            isHost = false,
                            socketFactory = network.socketFactory
                        )
                    }
                }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (playerState.phase != "RACING" && activeAnimation == null) {
                    TopHudBar(
                        phase = playerState.phase,
                        raceNumber = playerState.raceNumber,
                        maxRaces = playerState.maxRaces,
                        points = playerState.points,
                        isHost = connState.isHost,
                        showBoardBtn = playerState.phase == "FINISHED",
                        onToggleBoard = { showBoardManually = !showBoardManually },
                        onAbortGame = { repository.sendMessage("""{"type":"ABORT_GAME"}""") }
                    )
                }

                when (playerState.phase) {
                    "LOBBY" -> WaitingLobbyScreen(
                        publicState = publicState,
                        isHost = connState.isHost,
                        groupPassphrase = p2pState.passphrase,
                        networkName = p2pState.networkName,
                        audioManager = audioManager,
                        onStartGame = { repository.sendMessage("""{"type":"START_GAME"}""") },
                        onBackToHome = {
                            repository.disconnect()
                            HostForegroundService.stop(context)
                            wifiDirect.leaveGroup()
                            showBoardManually = false
                        },
                        localPlayerId = playerState.playerId,
                        selectedDisplayMode = playerState.displayMode,
                        onDisplayModeChange = { mode ->
                            repository.sendMessage("{\"type\":\"SET_DISPLAY_MODE\",\"displayMode\":\"" + mode + "\"}")
                        }
                    )
                    "DRAFT" -> DraftScreen(
                        playerState = playerState,
                        publicState = publicState,
                        onPickRunner = { runnerId ->
                            repository.sendMessage("""{"type":"DRAFT_PICK","runnerId":"$runnerId"}""")
                        }
                    )
                    "LINEUP_SELECT" -> LineupSelectScreen(
                        playerState = playerState,
                        publicState = publicState,
                        onSelectRunner = { runnerId ->
                            repository.sendMessage("""{"type":"SELECT_LINEUP","runnerId":"$runnerId"}""")
                        }
                    )
                    "RACING", "FINISHED", "GAME_OVER" -> {
                        if (playerState.phase == "RACING" || activeAnimation != null) {
                            // Keep the modern race board mounted until the final move animation
                            // has completed, even if the server has already advanced the phase.
                            RaceTableScreen(
                                playerState = playerState,
                                publicState = publicState,
                                animationEvent = activeAnimation,
                                onAnimationFinished = {
                                    // In AR mode the visible AR HUD owns the ACK.
                                    // The background 2D host screen must not release it early.
                                    if (playerState.displayMode != "AR") {
                                        repository.clearAnimationAndAck()
                                    }
                                },
                                onRollDice = { isReroll, doubleRocket, jogLegs ->
                                    repository.sendMessage(
                                        """{"type":"ROLL_DICE","isReroll":$isReroll,"doubleRocket":$doubleRocket,"jogLegs":$jogLegs}"""
                                    )
                                },
                                onPromptChoice = { choiceId ->
                                    repository.sendMessage("""{"type":"PROMPT_RESPONSE","choiceId":"$choiceId"}""")
                                },
                                audioManager = audioManager,
                                isHost = connState.isHost
                            )
                        } else {
                            PodiumScreen(
                                publicState = publicState,
                                isHost = connState.isHost,
                                onNextRace = { repository.sendMessage("""{"type":"NEXT_RACE"}""") },
                                onResetLobby = { repository.sendMessage("""{"type":"RESET_LOBBY"}""") }
                            )
                        }
                    }
                }
            }
        }

        val currentAnim = activeAnimation
        if (connState.isConnected && playerState.phase != "RACING" && currentAnim == null && showBoardManually) {
            MildMileBoardOverlay(
                publicState = publicState,
                animationEvent = currentAnim,
                isManualView = currentAnim == null,
                onAnimationFinished = {
                    repository.clearAnimationAndAck()
                },
                onCloseManual = {
                    showBoardManually = false
                }
            )
        }
    }
}

@Composable
private fun TopHudBar(
    phase: String,
    raceNumber: Int,
    maxRaces: Int,
    points: Int,
    isHost: Boolean,
    showBoardBtn: Boolean,
    onToggleBoard: () -> Unit,
    onAbortGame: () -> Unit
) {
    Surface(color = Color(0xFF0B1120)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                MagicalText(
                    text = if (isHost) "MAGICAL ATHLETE • HOST" else "MAGICAL ATHLETE",
                    color = Color(0xFFF59E0B),
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp
                )
                MagicalText(
                    text = "Corrida $raceNumber/$maxRaces • ${ptsLabel(points)}",
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showBoardBtn) {
                    OutlinedButton(
                        onClick = onToggleBoard,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        MagicalText("Pista", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (isHost && phase != "LOBBY") {
                    OutlinedButton(
                        onClick = onAbortGame,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        MagicalText("Encerrar", color = Color(0xFFFCA5A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private fun ptsLabel(pts: Int): String = if (pts == 1) "1 pt" else "$pts pts"
