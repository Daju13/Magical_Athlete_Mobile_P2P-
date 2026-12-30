package com.magicalathlete.p2p.engine

import com.magicalathlete.p2p.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

class PowerEngine(
    val state: ServerGameState,
    private val onBroadcastState: () -> Unit,
    private val onBroadcastAnimation: suspend (BoardAnimationEvent) -> Unit,
    private val onLogEvent: (String) -> Unit,
    private val onBroadcastInteractivePrompt: suspend () -> Unit = { onBroadcastState() },
    private val rollDie: () -> Int = { Random.nextInt(1, 7) }
) {
    private val racePayouts = mapOf(
        1 to (3 to 1),
        2 to (4 to 2),
        3 to (5 to 3),
        4 to (6 to 4)
    )
    private var scoocherDepth = 0
    private var animSeqCounter = 1L
    private val pendingMovementEvents = mutableListOf<RunnerMovementEvent>()
    private var pendingMovementFromPositions: Map<String, Int>? = null
    private var movementEventSequence = 0L
    private data class PendingPromptWaiter(
        val playerId: String,
        val completion: CompletableDeferred<String> = CompletableDeferred()
    )
    private val promptLock = Any()
    private var pendingPromptWaiter: PendingPromptWaiter? = null

    private fun setPlayerPosition(player: ServerPlayer, newPosition: Int, cause: String) {
        val target = newPosition.coerceIn(0, state.trackLength)
        val previous = player.position
        if (previous == target) return
        if (pendingMovementEvents.isEmpty()) {
            pendingMovementFromPositions = snapshotPositions()
        }
        player.position = target
        pendingMovementEvents += RunnerMovementEvent(movementEventSequence++, player.id, previous, target, cause)
    }

    private fun emitLogEvent(message: String) {
        var formatted = message
        state.players.forEach { player ->
            val runnerName = player.activeRunner?.name ?: return@forEach
            val escapedName = Regex.escape(player.name)
            formatted = Regex("$escapedName(?!\\s*\\()")
                .replace(formatted, "${player.name} (${runnerName})")
        }
        onLogEvent(formatted)
    }

    fun resetRaceEffects() {
        state.isAnimating = false
        pendingMovementEvents.clear()
        pendingMovementFromPositions = null
        state.raceFinishers.clear()
        state.eliminationOrder.clear()
        state.players.forEach { p ->
            p.position = 0
            p.tripped = false
            p.eliminated = false
            p.finishedRank = null
            p.rerollsLeft = 0
            p.pendingRoll = null
            p.pendingDoubleRocket = false
            p.pendingPrompt = null
            p.effectiveRunnerId = p.activeRunner?.id
            p.copycatTargetId = null
            p.predictedRoll = null
            p.mastermindTargetId = null
            p.raceStartDone = false
            p.turnStartPos = 0
        }
    }

    fun getActivePlayers(): List<ServerPlayer> =
        state.players.filter { it.activeRunner != null && !it.eliminated && it.finishedRank == null }

    fun getPlayer(id: String?): ServerPlayer? = state.players.find { it.id == id }

    fun getEffectiveId(player: ServerPlayer?): String? {
        if (player == null || player.activeRunner == null || player.eliminated || player.finishedRank != null) return null
        return player.effectiveRunnerId ?: player.activeRunner?.id
    }

    fun hasPower(player: ServerPlayer?, powerId: String): Boolean =
        hasPowerInternal(player, powerId, mutableSetOf())

    private fun hasPowerInternal(
        player: ServerPlayer?,
        powerId: String,
        resolvingCopycats: MutableSet<String>
    ): Boolean {
        val effId = getEffectiveId(player) ?: return false
        if (effId == powerId) return true
        if (effId != "copycat" || player == null) return false
        // Copycat never inherits powers whose card timing is "before my race".
        if (powerId in setOf("egg", "sisyphus", "twin")) return false
        if (!resolvingCopycats.add(player.id)) return false

        val leaders = getLeaders()
        if (leaders.isEmpty()) return false
        val target = leaders.find { it.id == player.copycatTargetId } ?: leaders.first()
        if (target.id == player.id) return false
        return hasPowerInternal(target, powerId, resolvingCopycats)
    }

    private suspend fun notifyPowerTriggered(sourcePlayerId: String, powerName: String) {
        if (scoocherDepth > 8) return

        val sourceName = getPlayer(sourcePlayerId)?.name ?: powerName
        emitBoardAnimation(
            fromPositions = snapshotPositions(),
            dieValue = null,
            rollerName = sourceName,
            headline = "⚡ $powerName ativado por $sourceName.",
            force = true,
            resolutionStage = "POWER_REACTION"
        )

        scoocherDepth++
        try {
            val scoochers = getActivePlayers().filter { it.id != sourcePlayerId && hasPower(it, "scoocher") }
            for (sc in scoochers) {
                emitLogEvent("🛴 Scoocher (${sc.name}) aproveitou o poder ($powerName) e moveu 1!")
                movePlayer(sc, 1, isMainMove = false, source = "SCOOCH")
            }
        } finally {
            scoocherDepth--
        }
    }

    fun getPlayersInTurnOrder(startFromPlayerId: String? = null): List<ServerPlayer> {
        if (state.players.isEmpty()) return emptyList()
        val startId = startFromPlayerId ?: state.currentTurnPlayerId
        val startIdx = max(0, state.players.indexOfFirst { it.id == startId })
        val ordered = mutableListOf<ServerPlayer>()
        for (i in state.players.indices) {
            ordered.add(state.players[(startIdx + i) % state.players.size])
        }
        return ordered.filter { it.activeRunner != null && !it.eliminated && it.finishedRank == null }
    }

    fun getLeaders(): List<ServerPlayer> {
        val active = getActivePlayers()
        if (active.isEmpty()) return emptyList()
        val maxPos = active.maxOf { it.position }
        return active.filter { it.position == maxPos }
    }

    fun getLastPlacePlayers(): List<ServerPlayer> {
        val active = getActivePlayers()
        if (active.isEmpty()) return emptyList()
        val minPos = active.minOf { it.position }
        return active.filter { it.position == minPos }
    }

    private fun snapshotPositions(): Map<String, Int> =
        state.players.associate { it.id to it.position }

    /**
     * A Suckerfish decision is part of the active resolution, not a later turn
     * action. This waiter preserves the coroutine continuation until its owner
     * chooses follow or stay.
     */
    private suspend fun awaitPendingPromptResponse(player: ServerPlayer): String {
        val waiter = PendingPromptWaiter(player.id)
        synchronized(promptLock) {
            check(pendingPromptWaiter == null) {
                "Prompt for ${pendingPromptWaiter?.playerId} is still awaiting a response."
            }
            pendingPromptWaiter = waiter
        }

        var responseReceived = false
        return try {
            // The private prompt state is sent before the engine begins waiting.
            onBroadcastInteractivePrompt()
            waiter.completion.await().also { responseReceived = true }
        } finally {
            synchronized(promptLock) {
                if (pendingPromptWaiter === waiter) pendingPromptWaiter = null
            }
            player.pendingPrompt = null
            // Send prompt dismissal in-order before any follow-up power/movement event.
            if (responseReceived) onBroadcastInteractivePrompt()
        }
    }

    fun submitPendingPromptResponse(playerId: String, choiceId: String): Boolean =
        synchronized(promptLock) {
            val waiter = pendingPromptWaiter ?: return@synchronized false
            if (waiter.playerId != playerId) return@synchronized false
            val prompt = getPlayer(playerId)?.pendingPrompt ?: return@synchronized false
            if (prompt.choices.none { it.id == choiceId }) return@synchronized false
            waiter.completion.complete(choiceId)
        }

    fun hasPendingPromptForPlayer(playerId: String): Boolean =
        synchronized(promptLock) { pendingPromptWaiter?.playerId == playerId }

    fun cancelPendingPromptForPlayer(playerId: String): Boolean =
        synchronized(promptLock) {
            val waiter = pendingPromptWaiter ?: return@synchronized false
            if (waiter.playerId != playerId) return@synchronized false
            val prompt = getPlayer(playerId)?.pendingPrompt ?: return@synchronized false
            val stayChoice = prompt.choices.firstOrNull { it.id == "SUCKERFISH_STAY" }
                ?: return@synchronized false
            waiter.completion.complete(stayChoice.id)
        }

    private suspend fun resolveSuckerfishChoice(player: ServerPlayer, choiceId: String) {
        if (choiceId.startsWith("SUCKERFISH_FOLLOW_")) {
            val destination = choiceId.removePrefix("SUCKERFISH_FOLLOW_").toIntOrNull()
            if (destination != null && hasPower(player, "suckerfish") &&
                !player.eliminated && player.finishedRank == null
            ) {
                emitLogEvent("🐟 Suckerfish (${player.name}) escolheu acompanhar até a casa $destination!")
                notifyPowerTriggered(player.id, "Suckerfish")
                movePlayer(player, destination - player.position, source = "SUCKERFISH")
            }
        } else if (choiceId == "SUCKERFISH_STAY") {
            emitLogEvent("🐟 Suckerfish (${player.name}) decidiu permanecer na mesma casa.")
        }
    }

    private suspend fun awaitSuckerfishDecision(
        follower: ServerPlayer,
        title: String,
        followChoiceId: String
    ) {
        follower.pendingPrompt = PlayerPrompt(
            promptId = "SUCKERFISH_FOLLOW",
            title = title,
            choices = listOf(
                PromptChoice(followChoiceId, "🐟 Acompanhar"),
                PromptChoice("SUCKERFISH_STAY", "Ficar nesta casa")
            )
        )
        val response = awaitPendingPromptResponse(follower)
        resolveSuckerfishChoice(follower, response)
    }

    private suspend fun emitBoardAnimation(
        fromPositions: Map<String, Int>,
        dieValue: Int?,
        rollerName: String,
        headline: String,
        force: Boolean = false,
        resolutionStage: String = "MOVEMENT"
    ) {
        val toPositions = snapshotPositions()
        val visualFromPositions = pendingMovementFromPositions ?: fromPositions
        val movements = pendingMovementEvents.toList()
        val moved = movements.isNotEmpty() ||
            visualFromPositions.any { (id, pos) -> toPositions[id] != pos }

        if (force || dieValue != null || moved) {
            state.isAnimating = true
            onBroadcastAnimation(
                BoardAnimationEvent(
                    seqId = animSeqCounter++,
                    dieValue = dieValue,
                    rollerName = rollerName,
                    headline = headline,
                    fromPositions = visualFromPositions,
                    toPositions = toPositions,
                    movements = movements,
                    resolutionStage = resolutionStage
                )
            )
        }

        pendingMovementEvents.clear()
        pendingMovementFromPositions = null
    }

    suspend fun enforceHugeBabyRule() {
        val finishLine = state.trackLength
        val active = getActivePlayers()
        var changed = true
        var safety = 0
        while (changed && safety < 25) {
            changed = false
            safety++
            val babies = active
                .filter { hasPower(it, "huge_baby") && it.position in 1 until finishLine }
                .sortedBy { if (getEffectiveId(it) == "huge_baby") -1 else 1 }

            for (baby in babies) {
                val intruders = active.filter { it.id != baby.id && it.position == baby.position }
                for (intruder in intruders) {
                    val oldPos = intruder.position
                    setPlayerPosition(intruder, max(0, intruder.position - 1), "FORCED_HUGE_BABY")
                    if (intruder.position != oldPos) {
                        emitLogEvent("👶 Huge Baby não divide espaço! ${intruder.name} foi para a casa ${intruder.position}!")
                        notifyPowerTriggered(baby.id, "Huge Baby")
                        changed = true
                    }
                }
            }
        }
    }

    suspend fun warpPlayer(player: ServerPlayer, targetPos: Int, sourceLabel: String = "WARP") {
        if (player.eliminated || player.finishedRank != null) return
        val finishLine = state.trackLength
        val fromPositions = snapshotPositions()
        setPlayerPosition(player, targetPos.coerceIn(0, finishLine), "WARP_$sourceLabel")
        emitBoardAnimation(
            fromPositions,
            null,
            player.name,
            "🌀 ${player.name} foi reposicionado por $sourceLabel.",
            resolutionStage = "MOVEMENT"
        )
        enforceHugeBabyRule()
        if (!checkFinishers() && player.position in 1 until finishLine) {
            resolveLandingEffects(player)
            enforceHugeBabyRule()
            checkFinishers()
        }
    }

    suspend fun checkFinishers(): Boolean {
        val finishLine = state.trackLength
        val newlyFinished = state.players
            .filter { it.activeRunner != null && !it.eliminated && it.finishedRank == null && it.position >= finishLine }
            .sortedByDescending { it.position }

        for (p in newlyFinished) {
            setPlayerPosition(p, finishLine, "FINISH_LINE")
            if (state.raceFinishers.size < 2) {
                val rank = state.raceFinishers.size + 1
                p.finishedRank = rank
                p.activeRunner?.let { r ->
                    if (!p.usedRunnerIds.contains(r.id)) p.usedRunnerIds.add(r.id)
                    if (rank == 1 && state.previousWinnerRunners.none { it.id == r.id }) {
                        state.previousWinnerRunners.add(r)
                    }
                }
                state.raceFinishers.add(p)
                emitLogEvent(
                    if (rank == 1) "🥇 ${p.name} (${p.activeRunner?.name}) cruzou em 1º LUGAR!"
                    else "🥈 ${p.name} (${p.activeRunner?.name}) garantiu o 2º LUGAR!"
                )

                if (rank == 1) {
                    val mm = state.players.firstOrNull {
                        it.activeRunner != null && !it.eliminated && hasPower(it, "mastermind") && it.mastermindTargetId == p.id
                    }
                    if (mm != null && state.raceFinishers.size < 2) {
                        if (mm.finishedRank == null) mm.finishedRank = 2
                        state.raceFinishers.add(mm)
                        emitLogEvent("♟️ Mastermind (${mm.name}) acertou o vencedor e garantiu o 2º LUGAR!")
                        notifyPowerTriggered(mm.id, "Mastermind")
                    }
                }
            }
        }

        var remainingActive = getActivePlayers()
        if (remainingActive.size == 1 && state.raceFinishers.size < 2) {
            val last = remainingActive.single()
            val rank = if (state.raceFinishers.isEmpty()) 1 else 2
            last.finishedRank = rank
            last.activeRunner?.let { runner ->
                if (!last.usedRunnerIds.contains(runner.id)) last.usedRunnerIds.add(runner.id)
                if (rank == 1 && state.previousWinnerRunners.none { it.id == runner.id }) {
                    state.previousWinnerRunners.add(runner)
                }
            }
            state.raceFinishers.add(last)
            emitLogEvent("🏁 ${last.name} (${last.activeRunner?.name}) ficou como último corredor e recebe ${rank}º lugar!")
            remainingActive = getActivePlayers()
        }

        if (state.raceFinishers.size >= 2 || remainingActive.isEmpty()) {
            finishRace()
            emitBoardAnimation(
                snapshotPositions(),
                null,
                "",
                "🏁 Corrida ${state.raceNumber} encerrada. Classificação definida.",
                force = true,
                resolutionStage = "TURN_FINALIZATION"
            )
            return true
        }
        return false
    }

    private fun finishRace() {
        if (state.phase == "FINISHED") return
        state.phase = "FINISHED"
        state.players.forEach { p ->
            p.activeRunner?.let { r ->
                if (!p.usedRunnerIds.contains(r.id)) p.usedRunnerIds.add(r.id)
            }
        }
        val (firstPts, secondPts) = racePayouts[state.raceNumber] ?: (4 to 2)
        for (f in state.raceFinishers) {
            val player = getPlayer(f.id) ?: continue
            if (f.finishedRank == 1) player.points += firstPts
            if (f.finishedRank == 2) player.points += secondPts
        }

        if (state.eliminationOrder.isNotEmpty()) {
            val firstElimId = state.eliminationOrder.first()
            val idx = state.players.indexOfFirst { it.id == firstElimId }
            if (idx != -1) state.nextRaceStarterIndex = idx
        } else {
            var lowestIdx = 0
            var lowestPos = Int.MAX_VALUE
            state.players.forEachIndexed { idx, p ->
                if (p.finishedRank == null && p.position < lowestPos) {
                    lowestPos = p.position
                    lowestIdx = idx
                }
            }
            state.nextRaceStarterIndex = lowestIdx
        }
        emitLogEvent("🏁 Fim da Corrida ${state.raceNumber}! Pódio definido.")
    }

    suspend fun movePlayer(
        player: ServerPlayer,
        delta: Int,
        isMainMove: Boolean = false,
        ignoreLandingTriggers: Boolean = false,
        source: String = "NORMAL"
    ) {
        if (player.eliminated || player.finishedRank != null || delta == 0) return

        val finishLine = state.trackLength
        val startPos = player.position
        // Suckerfish begins every move alongside a racer on its starting space.
        // Capture followers before intermediate effects can change that space.
        val suckerfishFollowers = if (source == "SUCKERFISH") emptyList() else {
            getActivePlayers().filter {
                it.id != player.id && it.position == startPos && hasPower(it, "suckerfish")
            }
        }
        val sticklerActive = getActivePlayers().any {
            it.id != player.id && hasPower(it, "stickler")
        }
        // Stickler constrains every movement source, including powers and duels.
        if (sticklerActive && delta > 0 && startPos + delta > finishLine) {
            emitLogEvent("📏 Stickler impediu ${player.name} de ultrapassar a linha de chegada.")
            return
        }
        val step = if (delta > 0) 1 else -1
        val stepsCount = abs(delta)
        val isLeaptoad = hasPower(player, "leaptoad")
        var trippedByBanana = false

        for (i in 0 until stepsCount) {
            if (player.eliminated || player.finishedRank != null) break
            val nextPos = (player.position + step).coerceIn(0, finishLine)
            if (nextPos == player.position) break
            setPlayerPosition(player, nextPos, source)

            if (isLeaptoad) {
                var skipped = 0
                while (player.position in 0..finishLine &&
                    getActivePlayers().any { it.id != player.id && it.position == player.position }) {
                    // Leaptoad still passes occupied spaces: Banana reacts even
                    // though Leaptoad does not stop on the occupied house.
                    getActivePlayers()
                        .filter { it.id != player.id && it.position == player.position && hasPower(it, "banana") }
                        .forEach { banana ->
                            trippedByBanana = true
                            emitLogEvent("🍌 ${player.name} pulou sobre a Banana (${banana.name}) e vai cair ao terminar o movimento!")
                            notifyPowerTriggered(banana.id, "Banana")
                        }
                    val skippedTo = player.position + step
                    if (skippedTo !in 0..finishLine) break
                    skipped++
                    setPlayerPosition(player, skippedTo, "LEAPTOAD")
                }
                if (skipped > 0) {
                    emitLogEvent("🐸 Leaptoad (${player.name}) pulou $skipped casa(s) ocupada(s)!")
                    repeat(skipped) { notifyPowerTriggered(player.id, "Leaptoad") }
                }
            }

            if (player.position in 1 until finishLine && !isLeaptoad && i < stepsCount - 1) {
                val othersOnTile = getPlayersInTurnOrder(player.id).filter { it.id != player.id && it.position == player.position }
                for (other in othersOnTile) {
                    if (hasPower(other, "banana")) {
                        trippedByBanana = true
                        emitLogEvent("🍌 ${player.name} passou pela Banana (${other.name}) e vai cair ao parar!")
                        notifyPowerTriggered(other.id, "Banana")
                    }
                    if (hasPower(player, "centaur")) {
                        val before = other.position
                        emitBoardAnimation(
                            snapshotPositions(),
                            null,
                            player.name,
                            "🐴 Centaur atingiu ${other.name}; o deslocamento será resolvido.",
                            resolutionStage = "POWER_REACTION"
                        )
                        movePlayer(other, -2, isMainMove = false, source = "CENTAUR")
                        if (other.position != before) {
                            emitLogEvent("🐴 Centaur (${player.name}) acertou ${other.name} (move -2)!")
                            notifyPowerTriggered(player.id, "Centaur")
                        }
                    }
                }
            }
            if (player.position >= finishLine) break
        }

        if (trippedByBanana) player.tripped = true

        // Present the movement before resolving any arrival effect or chained reaction.
        emitBoardAnimation(
            snapshotPositions(),
            null,
            player.name,
            "🏃 ${player.name} concluiu o movimento ($source).",
            resolutionStage = "MOVEMENT"
        )

        enforceHugeBabyRule()

        if (!ignoreLandingTriggers && player.position in 1 until finishLine) {
            resolveLandingEffects(player)
            enforceHugeBabyRule()
        }
        checkFinishers()

        // Suckerfish is optional. Ask its controller after the moving racer's
        // complete movement and landing chain, so the offered destination is final.
        if (state.phase == "RACING" && player.position != startPos && !player.eliminated) {
            suckerfishFollowers.forEach { follower ->
                if (!follower.eliminated && follower.finishedRank == null &&
                    follower.position == startPos && player.position != follower.position &&
                    follower.pendingPrompt == null
                ) {
                    awaitSuckerfishDecision(
                        follower,
                        "🐟 Suckerfish: acompanhar ${player.name} até a casa ${player.position}?",
                        "SUCKERFISH_FOLLOW_${player.position}"
                    )
                }
            }
        }
    }

    private suspend fun resolveLandingEffects(player: ServerPlayer, resolveBabaYaga: Boolean = true) {
        // Wild Wilds: efeitos do tabuleiro são resolvidos no pouso, separados do movimento principal.
        if (state.raceNumber % 2 == 0) {
            when (player.position) {
                1, 13 -> {
                    player.points += 1
                    val headline = "⭐ ${player.name} parou na estrela e ganhou 1 ponto de bronze!"
                    emitLogEvent(headline)
                    emitBoardAnimation(
                        snapshotPositions(), null, player.name, headline,
                        force = true, resolutionStage = "LANDING_EFFECT"
                    )
                }
                5, 17, 26 -> {
                    player.tripped = true
                    val headline = "💫 ${player.name} caiu na casa TRIP e perderá seu próximo movimento principal."
                    emitLogEvent(headline)
                    emitBoardAnimation(
                        snapshotPositions(), null, player.name, headline,
                        force = true, resolutionStage = "LANDING_EFFECT"
                    )
                }
                7, 11, 16, 23, 24 -> {
                    // Wild Wilds: o efeito depende da casa, não apenas da direção visual.
                    val extraMove = when (player.position) {
                        7 -> 3   // seta para a direita: avança 3
                        11 -> 1  // seta para a direita: avança 1
                        16 -> -4 // seta para a direita: recua 4
                        23 -> 2  // seta para a esquerda: avança 2
                        else -> -2 // casa 24: seta para a direita: recua 2
                    }
                    val arrowTile = player.position
                    val headline = "➡️ ${player.name} acionou a seta da casa $arrowTile: movimento adicional de $extraMove casas!"
                    emitLogEvent(headline)
                    emitBoardAnimation(
                        snapshotPositions(), null, player.name, headline,
                        force = true, resolutionStage = "LANDING_EFFECT"
                    )
                    movePlayer(player, extraMove, isMainMove = false, source = "WILD_ARROW")
                    return
                }
            }
        }

        val othersOnTile = getPlayersInTurnOrder(player.id).filter { it.id != player.id && it.position == player.position }
        if (othersOnTile.isEmpty()) return

        if (othersOnTile.size == 1) {
            val romantics = getPlayersInTurnOrder(player.id).filter { hasPower(it, "romantic") }
            for (rom in romantics) {
                emitLogEvent("🌹 Romantic (${rom.name}) celebrou o encontro na casa ${player.position} e moveu 2!")
                notifyPowerTriggered(rom.id, "Romantic")
                movePlayer(rom, 2, ignoreLandingTriggers = false, source = "ROMANTIC")
            }
        }

        if (resolveBabaYaga) {
            if (hasPower(player, "baba_yaga")) {
                othersOnTile.forEach {
                    it.tripped = true
                    emitLogEvent("🏚️ Baba Yaga (${player.name}) derrubou ${it.name} na casa ${player.position}!")
                }
                notifyPowerTriggered(player.id, "Baba Yaga")
            }
            for (other in othersOnTile) {
                if (hasPower(other, "baba_yaga")) {
                    player.tripped = true
                    emitLogEvent("🏚️ Baba Yaga (${other.name}) derrubou ${player.name} na casa ${player.position}!")
                    notifyPowerTriggered(other.id, "Baba Yaga")
                }
            }
        }

        // Todos os duelos desta aterrissagem acontecem na casa original.
        // Se um adversário vencer e sair, o Duelist continua enfrentando quem
        // ainda estiver nessa casa. Se o próprio Duelist sair, a sequência termina.
        val duelTile = player.position
        var duelCount = 0
        while (duelCount < state.players.size * 2) {
            val activeAtDuelTile = getActivePlayers().filter { it.position == duelTile }
            val duelistPlayer = activeAtDuelTile.firstOrNull { hasPower(it, "duelist") }
                ?: break
            val opponent = activeAtDuelTile.firstOrNull { it.id != duelistPlayer.id }
                ?: break

            val rDuelist = rollDie()
            val rOpp = rollDie()
            val winner = if (rDuelist >= rOpp) duelistPlayer else opponent
            emitLogEvent("⚔️ DUELO! ${duelistPlayer.name} ($rDuelist) vs ${opponent.name} ($rOpp) → ${winner.name} move 2!")
            notifyPowerTriggered(duelistPlayer.id, "Duelist")
            val previousWinnerPosition = winner.position
            movePlayer(winner, 2, ignoreLandingTriggers = false, source = "DUEL")
            duelCount++

            // Evita repetir o mesmo duelo se o vencedor não conseguir sair.
            if (winner.position == previousWinnerPosition || state.phase != "RACING") break
            if (duelistPlayer.finishedRank != null || duelistPlayer.eliminated) break
            if (duelistPlayer.position != duelTile) break
        }

        val remainingOnTile = getActivePlayers().filter {
            it.id != player.id && it.position == player.position
        }
        if (hasPower(player, "mouth") && remainingOnTile.size == 1) {
            val victim = remainingOnTile.first()
            if (!hasPower(victim, "huge_baby")) {
                victim.eliminated = true
                state.eliminationOrder.add(victim.id)
                emitLogEvent("👄 M.O.U.T.H. (${player.name}) eliminou ${victim.name} na casa ${player.position}!")
                notifyPowerTriggered(player.id, "M.O.U.T.H.")
            }
        }
    }

    suspend fun startTurn(playerId: String? = null) {
        val player = if (playerId != null) getPlayer(playerId) else state.players.getOrNull(state.currentTurnIndex)
        if (player == null || player.eliminated || player.finishedRank != null) {
            advanceTurn()
            return
        }

        state.currentTurnPlayerId = player.id
        player.turnStartPos = player.position
        player.pendingPrompt = null
        player.pendingRoll = null
        player.pendingDoubleRocket = false
        player.predictedRoll = null

        val dicemongerOnBoard = getActivePlayers().any { hasPower(it, "dicemonger") }
        player.rerollsLeft = when {
            hasPower(player, "magician") -> 2
            dicemongerOnBoard -> 1
            else -> 0
        }

        if (!player.raceStartDone) {
            player.raceStartDone = true

            if (hasPower(player, "sisyphus")) {
                player.points += 4
                emitLogEvent("🪨 Sisyphus (${player.name}) iniciou a corrida com +4 pontos!")
                notifyPowerTriggered(player.id, "Sisyphus")
            }

            if (hasPower(player, "egg")) {
                val usedIds = state.players.flatMap { it.roster.map { r -> r.id } }.toSet()
                val choices = RunnersPool.ALL.filter { !usedIds.contains(it.id) }.shuffled().take(3)
                if (choices.isNotEmpty()) {
                    player.pendingPrompt = PlayerPrompt(
                        promptId = "EGG_CHOOSE",
                        title = "🥚 Egg: Escolha 1 entre 3 corredores do baralho:",
                        choices = choices.map { PromptChoice("EGG_${it.id}", "${it.icon} ${it.name}: ${it.ability}") }
                    )
                    onBroadcastState()
                    return
                }
            }

            if (hasPower(player, "twin") && state.previousWinnerRunners.isNotEmpty()) {
                player.pendingPrompt = PlayerPrompt(
                    promptId = "TWIN_CHOOSE",
                    title = "👯 Twin: Copiar um campeão anterior?",
                    choices = state.previousWinnerRunners.map {
                        PromptChoice("TWIN_${it.id}", "${it.icon} ${it.name}: ${it.ability}")
                    } + PromptChoice("SKIP_PROMPT", "Não copiar nenhum")
                )
                onBroadcastState()
                return
            }

            if (hasPower(player, "mastermind") && player.mastermindTargetId == null) {
                val racers = getActivePlayers()
                player.pendingPrompt = PlayerPrompt(
                    promptId = "MASTERMIND_PREDICT",
                    title = "♟️ Mastermind: Preveja quem vencerá esta corrida:",
                    choices = racers.map { PromptChoice("MM_${it.id}", "${it.activeRunner?.icon} ${it.name} (${it.activeRunner?.name})") }
                )
                onBroadcastState()
                return
            }
        }

        if (hasPower(player, "party_animal")) {
            val fromPos = snapshotPositions()
            val partyPosition = player.position
            // Determine every direction from the same pre-move snapshot. This avoids
            // later racers being evaluated against positions changed earlier in the loop.
            val pullPlan = getPlayersInTurnOrder(player.id)
                .filter { it.id != player.id }
                .mapNotNull { other ->
                    val delta = when {
                        other.position < partyPosition -> 1
                        other.position > partyPosition -> -1
                        else -> 0 // Already sharing Party Animal's space.
                    }
                    if (delta == 0) null else other to delta
                }

            // Party Animal movement is simultaneous. Suckerfish stays at its
            // original space until its controller chooses whether to follow.
            val suckerfishChoices = linkedMapOf<ServerPlayer, Int>()
            pullPlan.forEach { (moving, _) ->
                val movingStart = fromPos[moving.id] ?: moving.position
                getActivePlayers().filter { follower ->
                    follower.id != moving.id &&
                        hasPower(follower, "suckerfish") &&
                        (fromPos[follower.id] ?: follower.position) == movingStart
                }.forEach { follower ->
                    suckerfishChoices[follower] = (fromPos[moving.id] ?: moving.position) +
                        (if (moving.position < partyPosition) 1 else -1)
                }
            }

            val destinations = linkedMapOf<String, Int>()
            pullPlan.forEach { (other, delta) ->
                if (!other.eliminated && other.finishedRank == null &&
                    other !in suckerfishChoices.keys
                ) {
                    destinations[other.id] = (fromPos[other.id] ?: other.position) + delta
                }
            }

            destinations.forEach { (id, destination) ->
                getPlayer(id)?.let { racer ->
                    if (!racer.eliminated && racer.finishedRank == null) {
                        setPlayerPosition(racer, destination, "PARTY_ANIMAL")
                    }
                }
            }

            val msg = "🥳 Party Animal (${player.name}) moveu os outros corredores 1 casa em sua direção!"
            emitLogEvent(msg)
            notifyPowerTriggered(player.id, "Party Animal")

            // Party Animal's group movement is simultaneous, but each racer that
            // finishes moving still stops on its destination and resolves landing powers.
            val movedIds = destinations.keys.toSet()
            getPlayersInTurnOrder(player.id)
                .filter { it.id in movedIds && !it.eliminated && it.finishedRank == null }
                .forEach { movedRacer ->
                    if (state.phase == "RACING") resolveLandingEffects(movedRacer)
                }

            suckerfishChoices.forEach { (follower, destination) ->
                if (!follower.eliminated && follower.finishedRank == null &&
                    follower.pendingPrompt == null && destination != follower.position
                ) {
                    awaitSuckerfishDecision(
                        follower,
                        "🐟 Suckerfish: acompanhar o corredor até a casa $destination?",
                        "SUCKERFISH_FOLLOW_$destination"
                    )
                }
            }

            enforceHugeBabyRule()
            checkFinishers()
            if (state.phase != "RACING") {
                onBroadcastState()
                return
            }
        }


        if (hasPower(player, "hare")) {
            val leaders = getLeaders()
            if (leaders.size == 1 && leaders.first().id == player.id) {
                emitLogEvent("🐇 Hare (${player.name}) está sozinho na liderança e tirou um cochilo!")
                notifyPowerTriggered(player.id, "Hare")
                endTurnChecks(player)
                advanceTurn()
                onBroadcastState()
                return
            }
        }

        if (hasPower(player, "lovable_loser")) {
            val last = getLastPlacePlayers()
            if (last.size == 1 && last.first().id == player.id) {
                player.points += 1
                emitLogEvent("🥺 Lovable Loser (${player.name}) estava sozinho em último e ganhou +1 ponto!")
                notifyPowerTriggered(player.id, "Lovable Loser")
            }
        }


        if (buildPreMovePromptIfAny(player)) {
            onBroadcastState()
            return
        }

        // A trip skips only the main move. Pre-main-move powers above remain usable.
        if (player.tripped) {
            player.tripped = false
            emitLogEvent("💫 ${player.name} (${player.activeRunner?.name}) levantou-se e pulou o movimento principal.")
            endTurnChecks(player)
            advanceTurn()
            onBroadcastState()
            return
        }

        onBroadcastState()
    }

    private fun buildPreMovePromptIfAny(player: ServerPlayer): Boolean {
        if (getEffectiveId(player) == "copycat") {
            val leaders = getLeaders().filter { it.id != player.id }
            if (leaders.size > 1 && player.copycatTargetId == null) {
                player.pendingPrompt = PlayerPrompt(
                    promptId = "COPYCAT_PICK",
                    title = "🪞 Copycat: Empate na liderança! Escolha quem copiar:",
                    choices = leaders.map { PromptChoice("COPY_${it.id}", "${it.activeRunner?.icon} ${it.name} (${it.activeRunner?.name})") }
                )
                return true
            }
        }

        if (hasPower(player, "cheerleader")) {
            player.pendingPrompt = PlayerPrompt(
                promptId = "CHEERLEADER_PROMPT",
                title = "📣 Cheerleader: Dar +2 aos últimos e +1 a você?",
                choices = listOf(
                    PromptChoice("CHEER_YES", "📣 Sim! Vai Time! (+2 últimos / +1 você)"),
                    PromptChoice("SKIP_PROMPT", "Não usar agora")
                )
            )
            return true
        }

        if (hasPower(player, "hypnotist")) {
            val others = getActivePlayers().filter { it.id != player.id }
            if (others.isNotEmpty()) {
                player.pendingPrompt = PlayerPrompt(
                    promptId = "HYPNOTIST_PROMPT",
                    title = "🌀 Hypnotist: Teletransportar um corredor para sua casa?",
                    choices = others.map {
                        PromptChoice("HYP_${it.id}", "🌀 Puxar ${it.name} (casa ${it.position}) para casa ${player.position}")
                    } + PromptChoice("SKIP_PROMPT", "Não puxar ninguém")
                )
                return true
            }
        }

        if (hasPower(player, "flipflop")) {
            val others = getActivePlayers().filter { it.id != player.id }
            if (others.isNotEmpty()) {
                player.pendingPrompt = PlayerPrompt(
                    promptId = "FLIPFLOP_PROMPT",
                    title = "🔄 Flip Flop: Pular rolagem e trocar de casa com alguém?",
                    choices = others.map {
                        PromptChoice("FLIP_${it.id}", "🔄 Trocar com ${it.name} (casa ${it.position})")
                    } + PromptChoice("SKIP_PROMPT", "Rolar dado normalmente")
                )
                return true
            }
        }

        if (hasPower(player, "third_wheel")) {
            val counts = getActivePlayers().groupingBy { it.position }.eachCount()
            val validTiles = counts.filter { (_, cnt) -> cnt == 2 }.keys.sorted()
            if (validTiles.isNotEmpty()) {
                player.pendingPrompt = PlayerPrompt(
                    promptId = "THIRD_WHEEL_PROMPT",
                    title = "🕯️ Third Wheel: Ir para casa com exatamente 2 corredores?",
                    choices = validTiles.map { PromptChoice("TW_$it", "🕯️ Ir para a casa $it") } +
                        PromptChoice("SKIP_PROMPT", "Não teletransportar")
                )
                return true
            }
        }

        if (hasPower(player, "genius")) {
            player.pendingPrompt = PlayerPrompt(
                promptId = "GENIUS_PROMPT",
                title = "🧠 Genius: Preveja o dado (acerto = turno extra!):",
                choices = (1..6).map { PromptChoice("GENIUS_$it", "🎲 Prever $it") }
            )
            return true
        }

        return false
    }

    suspend fun handleRoll(
        playerId: String,
        isReroll: Boolean = false,
        doubleRocket: Boolean = false,
        jogLegs: Boolean = false,
        physicalRoll: Int? = null
    ) {
        val player = getPlayer(playerId) ?: return
        if (state.currentTurnPlayerId != playerId || state.phase != "RACING") return
        if (isReroll && player.pendingRoll == null) return
        if (!isReroll && player.pendingRoll != null) return

        // A tripped runner may resolve optional/mandatory pre-move powers first,
        // but must skip the main move when the roll action is finally requested.
        if (!isReroll && player.tripped) {
            player.tripped = false
            emitLogEvent("💫 ${player.name} (${player.activeRunner?.name}) levantou-se e pulou o movimento principal.")
            endTurnChecks(player)
            advanceTurn()
            onBroadcastState()
            return
        }

        val fromPos = snapshotPositions()

        if (jogLegs && !isReroll && hasPower(player, "legs")) {
            var jogMove = 5
            var note = ""
            if (getActivePlayers().any { it.position == player.position && hasPower(it, "coach") }) {
                jogMove += 1
                note += " 📋(+1 Coach)"
            }
            if (getActivePlayers().any { it.id != player.id && hasPower(it, "gunk") } && !hasPower(player, "gunk")) {
                jogMove = max(0, jogMove - 1)
                note += " 🟢(-1 Gunk)"
            }
            val msg = "🦵 Legs (${player.name}) trotando moveu $jogMove casas!$note"
            emitLogEvent(msg)
            notifyPowerTriggered(player.id, "Legs")
            movePlayer(player, jogMove, isMainMove = true, source = "LEGS_JOG")
            endTurnChecks(player)
            if (state.phase == "RACING") advanceTurn()
            onBroadcastState()
            return
        }

        val useDoubleRocket = if (isReroll) player.pendingDoubleRocket else doubleRocket
        if (isReroll) {
            if (player.rerollsLeft <= 0) return
            player.rerollsLeft--
            // Magician's reroll is a power activation and therefore triggers Scoocher.
            if (hasPower(player, "magician")) notifyPowerTriggered(player.id, "Magician")
            val dicemongers = getPlayersInTurnOrder(player.id).filter { it.id != player.id && hasPower(it, "dicemonger") }
            for (dm in dicemongers) {
                emitLogEvent("🎲 Dicemonger (${dm.name}) ganhou +1 casa pela rerrolagem de ${player.name}!")
                notifyPowerTriggered(dm.id, "Dicemonger")
                movePlayer(dm, 1, source = "DICEMONGER")
            }
        }

        if (physicalRoll != null && physicalRoll !in 1..6) return
        val die = physicalRoll ?: rollDie()
        if (player.rerollsLeft > 0) {
            player.pendingRoll = die
            player.pendingDoubleRocket = useDoubleRocket
            onBroadcastState()
            return
        }

        player.pendingRoll = null
        player.pendingDoubleRocket = false
        resolveRoll(player, die, fromPos, useDoubleRocket)
    }

    private suspend fun resolveRoll(
        player: ServerPlayer,
        die: Int,
        fromPos: Map<String, Int>,
        doubleRocket: Boolean
    ) {
        var finalMove = die
        var extraNote = ""
        var grantExtraTurn = false

        emitBoardAnimation(
            fromPos,
            die,
            player.name,
            "🎲 ${player.name} (${player.activeRunner?.name}) rolou $die!",
            resolutionStage = "ROLL_RESULT"
        )

        // Lackey reacts to the rolled die, before the roller's move or replacement effect.
        // In particular, this must happen before Sisyphus handles a rolled 6.
        if (die == 6) {
            val lackeys = getPlayersInTurnOrder(player.id).filter {
                it.id != player.id && hasPower(it, "lackey")
            }
            for (lk in lackeys) {
                val msg = "🧢 Lackey (${lk.name}) viu o 6 de ${player.name} e moveu 2 antes!"
                emitLogEvent(msg)
                notifyPowerTriggered(lk.id, "Lackey")
                movePlayer(lk, 2, ignoreLandingTriggers = false, source = "LACKEY")
                if (state.phase != "RACING") break
            }
            // Each Lackey movement is emitted and ACKed by movePlayer before the
            // roller's resolution continues.
            if (state.phase != "RACING") {
                onBroadcastState()
                return
            }
        }

        if (hasPower(player, "genius") && player.predictedRoll == die) {
            grantExtraTurn = true
            extraNote += " 🧠(Previsão certa!)"
            notifyPowerTriggered(player.id, "Genius")
        }

        if (hasPower(player, "sisyphus") && die == 6) {
            player.points = max(0, player.points - 1)
            val msg = "🪨 Sisyphus (${player.name}) rolou 6 e voltou ao Start (-1 pt)!"
            emitLogEvent(msg)
            notifyPowerTriggered(player.id, "Sisyphus")
            warpPlayer(player, 0, "SISYPHUS")
            endTurnChecks(player)
            if (state.phase == "RACING") advanceTurn()
            onBroadcastState()
            return
        }

        if (die == 1) {
            val inchworms = getPlayersInTurnOrder(player.id).filter { it.id != player.id && hasPower(it, "inchworm") }
            if (inchworms.isNotEmpty()) {
                val msg = "🐛 ${player.name} rolou 1, mas Inchworm cancelou e avançou!"
                emitLogEvent(msg)
                for (iw in inchworms) {
                    notifyPowerTriggered(iw.id, "Inchworm")
                    movePlayer(iw, 1, ignoreLandingTriggers = false, source = "INCHWORM")
                }
                val overridden = checkSkipperOnOne(player)
                endTurnChecks(player)
                if (state.phase == "RACING" && !overridden) advanceTurn()
                onBroadcastState()
                return
            }
        }

        if (hasPower(player, "alchemist") && (die == 1 || die == 2)) {
            finalMove = 4
            extraNote += " ⚗️($die→4)"
            notifyPowerTriggered(player.id, "Alchemist")
        }

        if (doubleRocket && hasPower(player, "rocket_scientist")) {
            finalMove *= 2
            player.tripped = true
            extraNote += " 🚀(2x + queda)"
            notifyPowerTriggered(player.id, "Rocket Scientist")
        }

        if (hasPower(player, "hare")) {
            finalMove += 2
            extraNote += " 🐇(+2)"
            notifyPowerTriggered(player.id, "Hare")
        }

        if (hasPower(player, "blimp")) {
            val deltaBlimp = if (player.position < 14) 3 else -1
            finalMove = max(0, finalMove + deltaBlimp)
            extraNote += if (deltaBlimp > 0) " 🎈(+3)" else " 🎈(-1)"
            notifyPowerTriggered(player.id, "Blimp")
        }

        if (getActivePlayers().any { it.position == player.position && hasPower(it, "coach") }) {
            finalMove += 1
            extraNote += " 📋(+1)"
        }

        if (hasPower(player, "party_animal")) {
            val companions = getActivePlayers().count { it.id != player.id && it.position == player.position }
            if (companions > 0) {
                finalMove += companions
                extraNote += " 🥳(+$companions)"
            }
        }

        val gunkOwner = getActivePlayers().firstOrNull { it.id != player.id && hasPower(it, "gunk") }
        if (gunkOwner != null && !hasPower(player, "gunk")) {
            finalMove = max(0, finalMove - 1)
            extraNote += " 🟢(-1 Gunk)"
            notifyPowerTriggered(gunkOwner.id, "Gunk")
        }

        val finishLine = state.trackLength

        val headline = "🎲 ${player.name} (${player.activeRunner?.name}) rolou $die!$extraNote"
        emitLogEvent(headline)

        if (finalMove > 0) {
            movePlayer(player, finalMove, isMainMove = true, source = "DICE")
        }

        var turnOverridden = false
        if (die == 1 && state.phase == "RACING") {
            turnOverridden = checkSkipperOnOne(player)
        }

        endTurnChecks(player)

        if (state.phase == "RACING") {
            if (grantExtraTurn && player.finishedRank == null && !player.eliminated) {
                emitLogEvent("🧠 Genius (${player.name}) iniciou seu turno extra!")
                startTurn(player.id)
            } else if (!turnOverridden) {
                advanceTurn()
            }
        }

        onBroadcastState()
    }

    private suspend fun checkSkipperOnOne(rollerPlayer: ServerPlayer): Boolean {
        val skipper = getPlayersInTurnOrder(rollerPlayer.id).firstOrNull {
            hasPower(it, "skipper")
        } ?: return false
        val skipperIdx = state.players.indexOfFirst { it.id == skipper.id }
        if (skipperIdx != -1) {
            emitLogEvent("⏭️ Skipper (${skipper.name}) aproveitou o 1 de ${rollerPlayer.name} e vai jogar agora!")
            notifyPowerTriggered(skipper.id, "Skipper")
            state.currentTurnIndex = skipperIdx
            state.currentTurnPlayerId = skipper.id
            startTurn(skipper.id)
            return true
        }
        return false
    }

    private suspend fun endTurnChecks(player: ServerPlayer) {
        if (state.phase != "RACING") return
        val dist = abs(player.position - player.turnStartPos)
        if (dist <= 1) {
            val hecklers = getPlayersInTurnOrder(player.id).filter { it.id != player.id && hasPower(it, "heckler") }
            for (h in hecklers) {
                emitLogEvent("🗣️ Heckler (${h.name}) riu de ${player.name} e moveu 2!")
                notifyPowerTriggered(h.id, "Heckler")
                movePlayer(h, 2, source = "HECKLER")
            }
        }
    }

    suspend fun handleAction(playerId: String, choiceId: String) {
        val player = getPlayer(playerId) ?: return
        if (state.phase != "RACING") return
        val isSuckerfishDecision = player.pendingPrompt?.promptId == "SUCKERFISH_FOLLOW"
        if (state.currentTurnPlayerId != playerId && !isSuckerfishDecision) return

        if (choiceId == "ACCEPT_ROLL") {
            val accepted = player.pendingRoll ?: return
            val useRocket = player.pendingDoubleRocket
            player.pendingRoll = null
            player.pendingDoubleRocket = false
            player.rerollsLeft = 0
            resolveRoll(player, accepted, snapshotPositions(), useRocket)
            return
        }

        if (player.pendingRoll != null) return
        val wasSuckerfishPrompt = player.pendingPrompt?.promptId == "SUCKERFISH_FOLLOW"
        player.pendingPrompt = null
        val fromPos = snapshotPositions()

        if (wasSuckerfishPrompt) {
            resolveSuckerfishChoice(player, choiceId)
            onBroadcastState()
            return
        }

        when {
            choiceId.startsWith("EGG_") -> {
                val runnerObj = RunnersPool.getById(choiceId.removePrefix("EGG_"))
                if (runnerObj != null) {
                    player.effectiveRunnerId = runnerObj.id
                    emitLogEvent("🥚 Egg (${player.name}) assumiu os poderes de ${runnerObj.name}!")
                    notifyPowerTriggered(player.id, "Egg")
                }
                startTurn(player.id)
                return
            }
            choiceId.startsWith("TWIN_") -> {
                val runnerObj = RunnersPool.getById(choiceId.removePrefix("TWIN_"))
                if (runnerObj != null) {
                    player.effectiveRunnerId = runnerObj.id
                    emitLogEvent("👯 Twin (${player.name}) assumiu os poderes de ${runnerObj.name}!")
                    notifyPowerTriggered(player.id, "Twin")
                }
                startTurn(player.id)
                return
            }
            choiceId.startsWith("MM_") -> {
                val target = getPlayer(choiceId.removePrefix("MM_"))
                if (target != null) {
                    player.mastermindTargetId = target.id
                    emitLogEvent("♟️ Mastermind (${player.name}) previu que ${target.name} vencerá!")
                }
                startTurn(player.id)
                return
            }
            choiceId.startsWith("COPY_") -> {
                player.copycatTargetId = choiceId.removePrefix("COPY_")
                startTurn(player.id)
                return
            }
            choiceId == "CHEER_YES" -> {
                val lastPlayers = getLastPlacePlayers()
                val msg = "📣 Cheerleader (${player.name}) incentivou os últimos (+2) e avançou +1!"
                emitLogEvent(msg)
                notifyPowerTriggered(player.id, "Cheerleader")
                lastPlayers.forEach { movePlayer(it, 2, source = "CHEER") }
                movePlayer(player, 1, source = "CHEER_SELF")
            }
            choiceId.startsWith("HYP_") -> {
                val target = getPlayer(choiceId.removePrefix("HYP_"))
                if (target != null) {
                    val msg = "🌀 Hypnotist (${player.name}) puxou ${target.name} para a casa ${player.position}!"
                    emitLogEvent(msg)
                    notifyPowerTriggered(player.id, "Hypnotist")
                    warpPlayer(target, player.position, "HYPNOTIST")
                }
            }
            choiceId.startsWith("FLIP_") -> {
                val target = getPlayer(choiceId.removePrefix("FLIP_"))
                if (target != null) {
                    val myPos = player.position
                    val targetPos = target.position
                    // Flip Flop is a simultaneous warp: neither racer passes through
                    // the other, but both resolve powers that care about stopping.
                    setPlayerPosition(player, targetPos, "WARP_FLIP_FLOP")
                    setPlayerPosition(target, myPos, "WARP_FLIP_FLOP")
                    val msg = "🔄 Flip Flop (${player.name}) trocou de casa com ${target.name}!"
                    emitLogEvent(msg)
                    notifyPowerTriggered(player.id, "Flip Flop")
                    enforceHugeBabyRule()
                    if (!checkFinishers() && state.phase == "RACING") {
                        // Flip Flop troca os dois corredores simultaneamente.
                        // A regra oficial exclui esse tipo de chegada do efeito de Baba Yaga.
                        resolveLandingEffects(player, resolveBabaYaga = false)
                        if (state.phase == "RACING" && !target.eliminated && target.finishedRank == null) {
                            resolveLandingEffects(target, resolveBabaYaga = false)
                        }
                        enforceHugeBabyRule()
                        checkFinishers()
                    }
                    endTurnChecks(player)
                    if (state.phase == "RACING") advanceTurn()
                }
            }
            choiceId.startsWith("TW_") -> {
                val tile = choiceId.removePrefix("TW_").toIntOrNull() ?: 0
                val msg = "🕯️ Third Wheel (${player.name}) foi para a casa $tile!"
                emitLogEvent(msg)
                notifyPowerTriggered(player.id, "Third Wheel")
                warpPlayer(player, tile, "THIRD_WHEEL")
            }
            choiceId.startsWith("GENIUS_") -> {
                val num = choiceId.removePrefix("GENIUS_").toIntOrNull() ?: 1
                player.predictedRoll = num
                emitLogEvent("🧠 Genius (${player.name}) previu o número $num!")
            }
        }
        onBroadcastState()
    }

    suspend fun advanceTurn() {
        if (state.phase != "RACING" || state.players.isEmpty()) return
        val currentIdx = state.currentTurnIndex
        for (offset in 1..state.players.size) {
            val nextIdx = (currentIdx + offset) % state.players.size
            val candidate = state.players[nextIdx]
            if (candidate.activeRunner != null && !candidate.eliminated && candidate.finishedRank == null) {
                state.currentTurnIndex = nextIdx
                startTurn(candidate.id)
                return
            }
        }
    }
}
