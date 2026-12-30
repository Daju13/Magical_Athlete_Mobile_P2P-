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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class EmbeddedGameServer(private val port: Int = 8080) {

    private data class QueuedClientCommand(
        val connId: String,
        val command: ClientCommand,
        val receivedStateVersion: Long
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var serverEngine: ApplicationEngine? = null
    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sessions = ConcurrentHashMap<String, DefaultWebSocketServerSession>()
    private val commandMutex = Mutex()
    private val commandQueue = Channel<QueuedClientCommand>(Channel.UNLIMITED)
    private val animationAckBarrier = AnimationAckBarrier(timeoutMillis = 30_000L)
    @Volatile
    private var resolvingPlayerAction = false

    private val state = ServerGameState()
    @Volatile
    private var stateVersion: Long = 0L
    private val engine = PowerEngine(
        state = state,
        onBroadcastState = { broadcastAll() },
        onBroadcastAnimation = { anim -> broadcastAnimation(anim) },
        onLogEvent = { msg ->
            addLog(msg)
            broadcastLogUpdate()
        },
        onBroadcastInteractivePrompt = { broadcastPendingPrompt() }
    )

    fun start() {
        if (serverEngine != null) return
        commandWorker = serverScope.launch {
            for (queued in commandQueue) {
                try {
                    processClientCommand(queued.connId, queued.command, queued.receivedStateVersion)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    sendServerError(
                        queued.connId,
                        "Falha ao processar comando: ${failure.message ?: failure::class.java.simpleName}"
                    )
                }
            }
        }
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
                        animationAckBarrier.onClientDisconnected(connId)
                        engine.cancelPendingPromptForPlayer(connId)
                        commandMutex.withLock {
                            removeDisconnectedPlayer(connId)
                        }
                    }
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        animationAckBarrier.cancelActive()
        serverScope.cancel()
        serverEngine?.stop(500, 1000)
        serverEngine = null
    }

    /**
     * Keep the WebSocket reader free while an engine action is suspended. ACKs
     * and Suckerfish replies release that action inline; other commands enter
     * the single sequential worker so their processing order remains deterministic.
     */
    private suspend fun handleClientText(connId: String, raw: String) {
        val parsedCommand = runCatching { json.decodeFromString<ClientCommand>(raw) }
        val cmd = parsedCommand.getOrElse { error ->
            sendServerError(connId, "Comando recebido em formato inválido: " + (error.message ?: error::class.java.simpleName))
            return
        }

        if (cmd.type == "ANIMATION_COMPLETE") {
            val acknowledgedSeq = cmd.seqId ?: return
            animationAckBarrier.acknowledge(connId, acknowledgedSeq)
            return
        }

        if (cmd.type == "PROMPT_RESPONSE" && engine.hasPendingPromptForPlayer(connId)) {
            cmd.choiceId?.let { engine.submitPendingPromptResponse(connId, it) }
            return
        }

        if (resolvingPlayerAction) return
        commandQueue.send(
            QueuedClientCommand(
                connId = connId,
                command = cmd,
                receivedStateVersion = stateVersion
            )
        )
    }

    private suspend fun processClientCommand(
        connId: String,
        cmd: ClientCommand,
        receivedStateVersion: Long
    ) {
        commandMutex.withLock {
        if (resolvingPlayerAction) return@withLock
        if (
            cmd.type in setOf("ROLL_DICE", "PROMPT_RESPONSE", "NEXT_RACE", "ABORT_GAME", "RESET_LOBBY") &&
            stateVersion != receivedStateVersion
        ) return@withLock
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
                    resolvingPlayerAction = true
                    try {
                        startRacePhase()
                    } catch (_: AnimationResolutionAbortedException) {
                        // The ACK barrier already reset the match to a consistent lobby.
                    } finally {
                        resolvingPlayerAction = false
                        state.isAnimating = false
                        broadcastAll()
                    }
                } else {
                    broadcastAll()
                }
            }

            "ROLL_DICE" -> {
                if (state.phase != "RACING" || state.isAnimating) return
                resolvingPlayerAction = true
                try {
                    engine.handleRoll(connId, cmd.isReroll, cmd.doubleRocket, cmd.jogLegs)
                } catch (_: AnimationResolutionAbortedException) {
                    // The barrier already reset the match to a consistent lobby.
                } finally {
                    resolvingPlayerAction = false
                    state.isAnimating = false
                    broadcastAll()
                }
            }

            "PROMPT_RESPONSE" -> {
                if (state.phase != "RACING" || state.isAnimating) return
                val choiceId = cmd.choiceId ?: return
                resolvingPlayerAction = true
                try {
                    engine.handleAction(connId, choiceId)
                } catch (_: AnimationResolutionAbortedException) {
                    // The barrier already reset the match to a consistent lobby.
                } finally {
                    resolvingPlayerAction = false
                    state.isAnimating = false
                    broadcastAll()
                }
            }

            "NEXT_RACE" -> {
                val requester = state.players.find { it.id == connId } ?: return
                if (!requester.isHost || state.phase != "FINISHED" || state.isAnimating) return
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
            animationAckBarrier.cancelActive()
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

    private suspend fun startRacePhase() {
        state.phase = "RACING"
        engine.resetRaceEffects()
        val starterIdx = state.nextRaceStarterIndex.coerceIn(0, (state.players.size - 1).coerceAtLeast(0))
        state.currentTurnIndex = starterIdx
        state.currentTurnPlayerId = state.players.getOrNull(starterIdx)?.id
        addLog("🚦 Largada autorizada para a Corrida ${state.raceNumber}!")

        // The last lineup selection can trigger an animation inside startTurn()
        // (for example Party Animal). Publish RACING before that first event so
        // clients mount RaceTableScreen and are able to present/ACK the event.
        state.isAnimating = true
        broadcastIntermediateSnapshot("❌ Não foi possível sincronizar a largada com todos os clientes.")
        engine.startTurn(state.players.getOrNull(starterIdx)?.id)
    }

    /**
     * Send an intermediate authoritative snapshot in-order while an action is
     * suspended. Used before the first race animation and around Suckerfish prompts.
     */
    private suspend fun broadcastIntermediateSnapshot(failureMessage: String) {
        stateVersion += 1L
        val publicState = buildPublicState()
        val publicPayload = """{"type":"PUBLIC_STATE","data":${json.encodeToString(publicState)}}"""
        val privatePayloads = sessions.keys.mapNotNull { connId ->
            val player = state.players.find { it.id == connId } ?: return@mapNotNull null
            val privateState = buildPrivateState(player, publicState)
            connId to """{"type":"PLAYER_STATE","data":${json.encodeToString(privateState)}}"""
        }.toMap()

        try {
            val recipients = sessions.entries.map { it.key to it.value }
            for ((connId, session) in recipients) {
                session.send(Frame.Text(publicPayload))
                val privatePayload = privatePayloads[connId]
                if (privatePayload != null) session.send(Frame.Text(privatePayload))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            resetToLobby()
            addLog(failureMessage)
            throw AnimationResolutionAbortedException(-1L, failure)
        }
    }

    private fun resetToLobby() {
        state.phase = "LOBBY"
        state.raceNumber = 1
        state.isAnimating = false
        animationAckBarrier.cancelActive()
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
        if (resolvingPlayerAction || state.isAnimating) return
        stateVersion += 1L
        val publicState = buildPublicState()
        val payload = """{"type":"PUBLIC_STATE","data":${json.encodeToString(publicState)}}"""
        serverScope.launch {
            sessions.values.forEach { session ->
                runCatching { session.send(Frame.Text(payload)) }
            }
        }
    }

    /**
     * Publish the versioned prompt checkpoint to all clients while the engine is
     * suspended on a Suckerfish choice. The shared isAnimating flag stays true.
     */
    private suspend fun broadcastPendingPrompt() {
        // Send both prompt display and dismissal before the suspended engine resumes.
        broadcastIntermediateSnapshot("❌ Não foi possível sincronizar a escolha do Suckerfish.")
    }

    private fun broadcastAll() {
        // Snapshots are withheld until the complete animation sequence has been ACKed.
        if (resolvingPlayerAction || state.isAnimating) return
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

    /**
     * Sends one visual step and suspends the authoritative engine until every
     * connected player acknowledges this exact sequence.
     */
    private suspend fun broadcastAnimation(anim: BoardAnimationEvent) {
        state.isAnimating = true
        val recipients = state.players.mapNotNull { player ->
            sessions[player.id]?.let { player.id to it }
        }.toMap()
        val payload = """{"type":"BOARD_ANIMATION","data":${json.encodeToString(anim)}}"""

        try {
            animationAckBarrier.awaitAcknowledgements(anim.seqId, recipients.keys) { clientId ->
                val session = recipients[clientId]
                    ?: throw AnimationClientDisconnectedException(clientId, anim.seqId)
                session.send(Frame.Text(payload))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            resetToLobby()
            val message = when (failure) {
                is AnimationAckTimeoutException ->
                    "⏱️ Resolução interrompida: timeout aguardando confirmação da animação ${failure.seqId}."
                is AnimationClientDisconnectedException ->
                    "🔌 Resolução interrompida: um jogador desconectou antes de confirmar a animação."
                else ->
                    "❌ Resolução interrompida por falha ao distribuir a animação: ${failure.message ?: "erro desconhecido"}."
            }
            addLog(message)
            throw AnimationResolutionAbortedException(anim.seqId, failure)
        }
    }

    private class AnimationResolutionAbortedException(
        val seqId: Long,
        cause: Throwable
    ) : Exception("Resolution aborted at animation $seqId.", cause)
}
