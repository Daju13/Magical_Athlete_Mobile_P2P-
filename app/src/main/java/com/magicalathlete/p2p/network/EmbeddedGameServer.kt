package com.magicalathlete.p2p.network

import com.magicalathlete.p2p.engine.PowerEngine
import com.magicalathlete.p2p.model.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class EmbeddedGameServer(private val port: Int = 8080) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var serverEngine: ApplicationEngine? = null
    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sessions = ConcurrentHashMap<String, DefaultWebSocketServerSession>()
    private val pendingAnimAcks = ConcurrentHashMap.newKeySet<String>()
    private val animationQueue = ArrayDeque<BoardAnimationEvent>()
    private var activeAnimationSeqId: Long? = null
    private var resolvingPlayerAction = false
    private var animTimeoutJob: Job? = null

    private val state = ServerGameState()
    private var stateVersion: Long = 0L
    private val engine = PowerEngine(
        state = state,
        onBroadcastState = { broadcastAll() },
        onBroadcastAnimation = { anim -> broadcastAnimation(anim) },
        onLogEvent = { msg ->
            addLog(msg)
            broadcastLogUpdate()
        }
    )

    fun start() {
        if (serverEngine != null) return
        serverEngine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriod = Duration.ofSeconds(15)
                timeout = Duration.ofSeconds(30)
                maxFrameSize = Long.MAX_VALUE
                masking = false
            }
            routing {
                webSocket("/") {
                    val connId = UUID.randomUUID().toString()
                    sessions[connId] = this
                    try {
                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                handleClientText(connId, frame.readText())
                            }
                        }
                    } finally {
                        sessions.remove(connId)
                        synchronized(this@EmbeddedGameServer) {
                            pendingAnimAcks.remove(connId)
                            removeDisconnectedPlayer(connId)
                            checkAnimationBarrier()
                        }
                    }
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        animTimeoutJob?.cancel()
        serverScope.cancel()
        serverEngine?.stop(500, 1000)
        serverEngine = null
    }

    @Synchronized
    private fun handleClientText(connId: String, raw: String) {
        val parsedCommand = runCatching { json.decodeFromString<ClientCommand>(raw) }
        val cmd = parsedCommand.getOrElse { error ->
            sendServerError(connId, "Comando recebido em formato inválido: " + (error.message ?: error::class.java.simpleName))
            return
        }

        when (cmd.type) {
            "REGISTER_PLAYER" -> {
                val cleanName = (cmd.name ?: "Jogador").trim().ifBlank { "Jogador" }
                val existing = state.players.find { it.id == connId }
                if (existing == null) {
                    if (state.phase != "LOBBY") {
                        sendServerError(connId, "A sala já iniciou a partida. O Host precisa reiniciar a sala.")
                        return
                    }
                    if (state.players.size >= 5) {
                        sendServerError(connId, "A sala atingiu o limite de 5 jogadores.")
                        return
                    }
                    state.players.add(
                        ServerPlayer(
                            id = connId,
                            name = cleanName,
                            isHost = cmd.isHost
                        )
                    )
                    addLog("🎮 $cleanName entrou na sala.")
                } else {
                    existing.name = cleanName
                }
                broadcastAll()
            }

            "SET_DISPLAY_MODE" -> {
                if (state.phase != "LOBBY") return
                val player = state.players.find { it.id == connId } ?: return
                val requestedMode = cmd.displayMode?.uppercase() ?: return
                if (requestedMode !in setOf("2D", "AR")) return
                player.displayMode = requestedMode
                addLog("🕶️ ${player.name} selecionou o modo $requestedMode.")
                broadcastAll()
            }

            "START_GAME" -> {
                val requester = state.players.find { it.id == connId } ?: return
                if (!requester.isHost || state.players.size < 2) return
                startDraftPhase()
                broadcastAll()
            }

            "DRAFT_PICK" -> {
                if (state.phase != "DRAFT") return
                val currentPicker = state.players.getOrNull(state.currentDraftIndex) ?: return
                if (currentPicker.id != connId) return
                val picked = state.draftPool.find { it.id == cmd.runnerId } ?: return

                state.draftPool.remove(picked)
                currentPicker.roster.add(picked)
                addLog("🃏 ${currentPicker.name} recrutou ${picked.icon} ${picked.name}!")
                advanceDraftTurn()
                broadcastAll()
            }

            "SELECT_LINEUP" -> {
                if (state.phase != "LINEUP_SELECT") return
                val player = state.players.find { it.id == connId } ?: return
                val chosen = player.roster.find { it.id == cmd.runnerId && !player.usedRunnerIds.contains(it.id) } ?: return
                player.activeRunner = chosen
                player.effectiveRunnerId = chosen.id
                addLog("✅ ${player.name} escolheu seu corredor secretamente.")

                if (state.players.all { it.activeRunner != null }) {
                    startRacePhase()
                }
                broadcastAll()
            }

            "ROLL_DICE" -> {
                if (state.phase != "RACING" || state.isAnimating) return
                resolvingPlayerAction = true
                try {
                    engine.handleRoll(connId, cmd.isReroll, cmd.doubleRocket, cmd.jogLegs)
                } finally {
                    resolvingPlayerAction = false
                    if (activeAnimationSeqId == null && animationQueue.isEmpty() && !state.isAnimating) {
                        broadcastAll()
                    }
                }
            }

            "PROMPT_RESPONSE" -> {
                if (state.phase != "RACING" || state.isAnimating) return
                val choiceId = cmd.choiceId ?: return
                resolvingPlayerAction = true
                try {
                    engine.handleAction(connId, choiceId)
                } finally {
                    resolvingPlayerAction = false
                    if (activeAnimationSeqId == null && animationQueue.isEmpty() && !state.isAnimating) {
                        broadcastAll()
                    }
                }
            }

            "ANIMATION_COMPLETE" -> {
                val acknowledgedSeq = cmd.seqId ?: return
                if (acknowledgedSeq != activeAnimationSeqId) return
                pendingAnimAcks.remove(connId)
                checkAnimationBarrier()
            }

            "NEXT_RACE" -> {
                val requester = state.players.find { it.id == connId } ?: return
                if (!requester.isHost || state.phase != "FINISHED" || state.isAnimating || animationQueue.isNotEmpty()) return
                if (state.raceNumber >= state.maxRaces) {
                    state.phase = "GAME_OVER"
                    addLog("🏆 Campeonato encerrado!")
                } else {
                    state.raceNumber++
                    state.phase = "LINEUP_SELECT"
                    state.players.forEach { it.activeRunner = null }
                    addLog("📋 Corrida ${state.raceNumber}/${state.maxRaces}: escolham seus corredores!")
                }
                broadcastAll()
            }

            "ABORT_GAME", "RESET_LOBBY" -> {
                val requester = state.players.find { it.id == connId } ?: return
                if (!requester.isHost) return
                resetToLobby()
                broadcastAll()
            }
        }
    }

    private fun sendServerError(connId: String, message: String) {
        val payload = """{"type":"SERVER_ERROR","data":{"message":${json.encodeToString(message)}}}"""
        serverScope.launch {
            sessions[connId]?.let { session ->
                runCatching { session.send(Frame.Text(payload)) }
            }
        }
    }

    /**
     * Remove the authoritative player record when its WebSocket closes. A match in
     * progress is reset because its draft/turn order can no longer be completed.
     */
    @Synchronized
    private fun removeDisconnectedPlayer(connId: String) {
        val departing = state.players.firstOrNull { it.id == connId } ?: return
        val wasHost = departing.isHost
        val wasActiveMatch = state.phase != "LOBBY"

        state.players.removeAll { it.id == connId }
        state.raceFinishers.removeAll { it.id == connId }
        state.eliminationOrder.removeAll { it == connId }
        pendingAnimAcks.remove(connId)

        if (wasActiveMatch) {
            state.phase = "LOBBY"
            state.raceNumber = 1
            state.isAnimating = false
            state.currentTurnIndex = 0
            state.currentTurnPlayerId = null
            state.nextRaceStarterIndex = 0
            state.currentDraftIndex = 0
            state.draftRound = 1
            state.draftDirection = 1
            state.draftPool.clear()
            state.raceFinishers.clear()
            state.eliminationOrder.clear()
            state.players.forEach {
                it.points = 0
                it.position = 0
                it.roster.clear()
                it.usedRunnerIds.clear()
                it.activeRunner = null
                it.effectiveRunnerId = null
                it.copycatTargetId = null
                it.predictedRoll = null
                it.mastermindTargetId = null
                it.tripped = false
                it.eliminated = false
                it.finishedRank = null
                it.rerollsLeft = 0
                it.pendingRoll = null
                it.pendingDoubleRocket = false
                it.pendingPrompt = null
            }
            animTimeoutJob?.cancel()
            pendingAnimAcks.clear()
            animationQueue.clear()
            activeAnimationSeqId = null
            state.isAnimating = false
        }

        if (wasHost && state.players.isNotEmpty()) {
            state.players.forEach { it.isHost = false }
            state.players.first().isHost = true
        }

        addLog("🔌 ${departing.name} desconectou. A sala voltou ao lobby.")
        broadcastAll()
    }

    private fun startDraftPhase() {
        state.phase = "DRAFT"
        state.raceNumber = 1
        state.draftRound = 1
        state.draftDirection = 1
        state.currentDraftIndex = 0
        state.previousWinnerRunners.clear()
        state.players.forEach {
            it.points = 0
            it.roster.clear()
            it.usedRunnerIds.clear()
            it.activeRunner = null
        }
        val poolSize = state.players.size * 4 + 2
        state.draftPool = RunnersPool.ALL.shuffled().take(poolSize).toMutableList()
        addLog("🎴 Draft iniciado! Cada jogador escolherá 4 corredores (Snake Draft).")
    }

    private fun advanceDraftTurn() {
        val totalNeeded = 4
        if (state.players.all { it.roster.size >= totalNeeded }) {
            state.phase = "LINEUP_SELECT"
            addLog("📋 Draft concluído! Escolham secretamente o corredor da Corrida 1.")
            return
        }

        val nextIdx = state.currentDraftIndex + state.draftDirection
        if (nextIdx >= state.players.size) {
            state.draftDirection = -1
            state.draftRound++
        } else if (nextIdx < 0) {
            state.draftDirection = 1
            state.draftRound++
        } else {
            state.currentDraftIndex = nextIdx
        }
    }

    private fun startRacePhase() {
        state.phase = "RACING"
        engine.resetRaceEffects()
        val starterIdx = state.nextRaceStarterIndex.coerceIn(0, (state.players.size - 1).coerceAtLeast(0))
        state.currentTurnIndex = starterIdx
        addLog("🚦 Largada autorizada para a Corrida ${state.raceNumber}!")
        engine.startTurn(state.players.getOrNull(starterIdx)?.id)
    }

    private fun resetToLobby() {
        state.phase = "LOBBY"
        state.raceNumber = 1
        state.isAnimating = false
        pendingAnimAcks.clear()
        animationQueue.clear()
        activeAnimationSeqId = null
        animTimeoutJob?.cancel()
        state.players.forEach {
            it.points = 0
            it.position = 0
            it.roster.clear()
            it.usedRunnerIds.clear()
            it.activeRunner = null
            it.tripped = false
            it.eliminated = false
            it.finishedRank = null
            it.rerollsLeft = 0
            it.pendingRoll = null
            it.pendingDoubleRocket = false
            it.pendingPrompt = null
        }
        addLog("🔄 Sala reiniciada pelo Host.")
    }

    private fun addLog(msg: String) {
        state.logs.add(0, msg)
        if (state.logs.size > 30) state.logs.removeLast()
    }

    private fun buildPublicState(): PublicGameState {
        val currentDraftId = if (state.phase == "DRAFT") {
            state.players.getOrNull(state.currentDraftIndex)?.id
        } else null

        return PublicGameState(
            stateVersion = stateVersion,
            phase = state.phase,
            raceNumber = state.raceNumber,
            maxRaces = state.maxRaces,
            trackLength = state.trackLength,
            isAnimating = state.isAnimating,
            currentTurnPlayerId = state.currentTurnPlayerId,
            currentDraftPlayerId = currentDraftId,
            draftRound = state.draftRound,
            draftPool = state.draftPool.toList(),
            players = state.players.map { p ->
                val revealRunner = state.phase != "LINEUP_SELECT"
                PublicPlayerInfo(
                    id = p.id,
                    name = p.name,
                    points = p.points,
                    position = p.position,
                    activeRunner = if (revealRunner) p.activeRunner else null,
                    effectiveRunnerId = if (revealRunner) p.effectiveRunnerId else null,
                    tripped = p.tripped,
                    eliminated = p.eliminated,
                    finishedRank = p.finishedRank,
                    ready = p.activeRunner != null,
                    isHost = p.isHost,
                    displayMode = p.displayMode,
                    draftedRunners = if (state.phase == "DRAFT") p.roster.toList() else emptyList()
                )
            },
            raceFinishers = state.raceFinishers.map { f ->
                PublicPlayerInfo(
                    id = f.id,
                    name = f.name,
                    points = f.points,
                    position = f.position,
                    activeRunner = f.activeRunner,
                    finishedRank = f.finishedRank
                )
            },
            logs = state.logs.toList()
        )
    }

    private fun buildPrivateState(p: ServerPlayer, publicState: PublicGameState): PrivatePlayerState {
        return PrivatePlayerState(
            stateVersion = stateVersion,
            playerId = p.id,
            name = p.name,
            phase = state.phase,
            raceNumber = state.raceNumber,
            maxRaces = state.maxRaces,
            points = p.points,
            position = p.position,
            activeRunner = p.activeRunner,
            effectiveRunnerId = p.effectiveRunnerId,
            roster = p.roster.toList(),
            usedRunnerIds = p.usedRunnerIds.toList(),
            isMyTurn = state.phase == "RACING" && state.currentTurnPlayerId == p.id && !state.isAnimating,
            isMyDraftTurn = state.phase == "DRAFT" && publicState.currentDraftPlayerId == p.id,
            rerollsLeft = p.rerollsLeft,
            pendingRoll = p.pendingRoll,
            pendingDoubleRocket = p.pendingDoubleRocket,
            pendingPrompt = p.pendingPrompt,
            tripped = p.tripped,
            eliminated = p.eliminated,
            finishedRank = p.finishedRank,
            displayMode = p.displayMode
        )
    }

    /**
     * Publish log events immediately without publishing private turn controls mid-resolution.
     * The final full snapshot still follows the action/animation as usual.
     */
    private fun broadcastLogUpdate() {
        // Do not leak a FINISHED snapshot while its final movement is still playing.
        if (resolvingPlayerAction || state.isAnimating || activeAnimationSeqId != null || animationQueue.isNotEmpty()) return
        stateVersion += 1L
        val publicState = buildPublicState()
        val payload = """{"type":"PUBLIC_STATE","data":${json.encodeToString(publicState)}}"""
        serverScope.launch {
            sessions.values.forEach { session ->
                runCatching { session.send(Frame.Text(payload)) }
            }
        }
    }

    private fun broadcastAll() {
        // Snapshots are withheld until the complete animation sequence has been ACKed.
        if (resolvingPlayerAction || state.isAnimating || activeAnimationSeqId != null || animationQueue.isNotEmpty()) return
        // A single monotonically increasing version identifies every authoritative snapshot.
        stateVersion += 1L
        val publicState = buildPublicState()
        val publicPayload = """{"type":"PUBLIC_STATE","data":${json.encodeToString(publicState)}}"""
        // Capture private snapshots before asynchronous socket writes to avoid mixed revisions.
        val privatePayloads = sessions.keys.mapNotNull { connId ->
            val player = state.players.find { it.id == connId } ?: return@mapNotNull null
            val privateState = buildPrivateState(player, publicState)
            connId to """{"type":"PLAYER_STATE","data":${json.encodeToString(privateState)}}"""
        }.toMap()

        serverScope.launch {
            sessions.forEach { (connId, session) ->
                runCatching { session.send(Frame.Text(publicPayload)) }
                privatePayloads[connId]?.let { payload ->
                    runCatching { session.send(Frame.Text(payload)) }
                }
            }
        }
    }

    @Synchronized
    private fun broadcastAnimation(anim: BoardAnimationEvent) {
        animationQueue.addLast(anim)
        state.isAnimating = true
        if (activeAnimationSeqId == null) dispatchNextAnimation()
    }

    /**
     * Only one BOARD_ANIMATION is in flight at a time. The authoritative final
     * snapshot is withheld until every queued animation has been acknowledged.
     */
    @Synchronized
    private fun dispatchNextAnimation() {
        if (activeAnimationSeqId != null) return
        val next = animationQueue.removeFirstOrNull()
        if (next == null) {
            pendingAnimAcks.clear()
            state.isAnimating = false
            animTimeoutJob?.cancel()
            broadcastAll()
            return
        }

        activeAnimationSeqId = next.seqId
        val recipients = state.players.mapNotNull { player ->
            sessions[player.id]?.let { player.id to it }
        }
        pendingAnimAcks.clear()
        pendingAnimAcks.addAll(recipients.map { it.first })

        val payload = """{"type":"BOARD_ANIMATION","data":${json.encodeToString(next)}}"""
        serverScope.launch {
            recipients.forEach { (_, session) ->
                runCatching { session.send(Frame.Text(payload)) }
            }
        }

        animTimeoutJob?.cancel()
        val expectedSeq = next.seqId
        animTimeoutJob = serverScope.launch {
            delay(30_000)
            synchronized(this@EmbeddedGameServer) {
                if (activeAnimationSeqId == expectedSeq) {
                    // Never release a later event merely because a client timed out.
                    // Abort the incomplete match and return all peers to a consistent lobby.
                    animationQueue.clear()
                    activeAnimationSeqId = null
                    pendingAnimAcks.clear()
                    state.isAnimating = false
                    resetToLobby()
                    addLog("⏱️ Sequência de animação interrompida: um dispositivo não confirmou o evento.")
                    broadcastAll()
                }
            }
        }

        if (pendingAnimAcks.isEmpty()) {
            activeAnimationSeqId = null
            animTimeoutJob?.cancel()
            dispatchNextAnimation()
        }
    }

    @Synchronized
    private fun checkAnimationBarrier() {
        if (activeAnimationSeqId != null && pendingAnimAcks.isEmpty()) {
            animTimeoutJob?.cancel()
            activeAnimationSeqId = null
            dispatchNextAnimation()
        }
    }
}
