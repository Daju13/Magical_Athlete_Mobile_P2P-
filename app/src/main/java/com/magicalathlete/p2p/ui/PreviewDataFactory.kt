package com.magicalathlete.p2p.ui

import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.Runner
import com.magicalathlete.p2p.model.RunnersPool

/**
 * Dados determinísticos e reutilizáveis para Compose Previews.
 *
 * Mantém os exemplos fora das telas reais e evita que cada Preview invente
 * jogadores, corredores e estados incompatíveis entre si.
 */
object PreviewDataFactory {

    val runners: List<Runner>
        get() = RunnersPool.ALL.take(8)

    fun players(
        count: Int = 4,
        positions: List<Int>? = null,
        points: List<Int>? = null,
        finished: Boolean = false
    ): List<PublicPlayerInfo> {
        return runners.take(count.coerceIn(0, runners.size)).mapIndexed { index, runner ->
            PublicPlayerInfo(
                id = "preview-player-${index + 1}",
                name = "Jogador ${index + 1}",
                points = points?.getOrNull(index) ?: (count - index).coerceAtLeast(0),
                position = positions?.getOrNull(index) ?: index * 3,
                activeRunner = runner,
                finishedRank = if (finished) index + 1 else null,
                ready = index != 2,
                isHost = index == 0
            )
        }
    }

    fun gameState(
        phase: String = "LOBBY",
        raceNumber: Int = 1,
        draftRound: Int = 1,
        samplePlayers: List<PublicPlayerInfo> = players(),
        logs: List<String> = listOf(
            "Prévia de demonstração.",
            "Os dados são fictícios e não afetam partidas."
        )
    ): PublicGameState {
        return PublicGameState(
            phase = phase,
            raceNumber = raceNumber,
            maxRaces = 4,
            trackLength = 30,
            currentDraftPlayerId = samplePlayers.firstOrNull()?.id,
            currentTurnPlayerId = samplePlayers.firstOrNull()?.id,
            draftRound = draftRound,
            draftPool = runners,
            players = samplePlayers,
            raceFinishers = samplePlayers.sortedByDescending { it.position },
            logs = logs
        )
    }

    fun draftPlayerState(): PrivatePlayerState {
        return PrivatePlayerState(
            playerId = "preview-player-1",
            name = "Jogador 1",
            phase = "DRAFT",
            roster = runners.take(3),
            isMyDraftTurn = true
        )
    }

    fun lineupPlayerState(): PrivatePlayerState {
        return PrivatePlayerState(
            playerId = "preview-player-1",
            name = "Jogador 1",
            phase = "LINEUP",
            raceNumber = 2,
            maxRaces = 4,
            roster = runners,
            usedRunnerIds = listOf(runners.first().id)
        )
    }

    fun racingPlayerState(): PrivatePlayerState {
        return PrivatePlayerState(
            playerId = "preview-player-1",
            name = "Jogador 1",
            phase = "RACING",
            raceNumber = 1,
            maxRaces = 4,
            activeRunner = runners.first(),
            roster = runners.take(4),
            isMyTurn = true,
            position = 3
        )
    }
}
