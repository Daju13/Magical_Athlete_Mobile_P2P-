package com.magicalathlete.p2p.model

import kotlinx.serialization.Serializable

@Serializable
data class PromptChoice(
    val id: String,
    val label: String
)

@Serializable
data class PlayerPrompt(
    val promptId: String,
    val title: String,
    val choices: List<PromptChoice> = emptyList()
)

@Serializable
data class PublicPlayerInfo(
    val id: String,
    val name: String,
    val points: Int = 0,
    val position: Int = 0,
    val activeRunner: Runner? = null,
    val effectiveRunnerId: String? = null,
    val tripped: Boolean = false,
    val eliminated: Boolean = false,
    val finishedRank: Int? = null,
    val ready: Boolean = false,
    val isHost: Boolean = false,
    val displayMode: String = "2D",
    /** Public draft history, used only while the initial draft is in progress. */
    val draftedRunners: List<Runner> = emptyList()
)

@Serializable
data class PublicGameState(
    /** Monotonic authoritative snapshot version assigned by the host. */
    val stateVersion: Long = 0L,
    val phase: String = "LOBBY",
    val raceNumber: Int = 1,
    val maxRaces: Int = 4,
    val trackLength: Int = 30,
    val isAnimating: Boolean = false,
    val currentTurnPlayerId: String? = null,
    val currentDraftPlayerId: String? = null,
    val draftRound: Int = 1,
    val draftPool: List<Runner> = emptyList(),
    val players: List<PublicPlayerInfo> = emptyList(),
    val raceFinishers: List<PublicPlayerInfo> = emptyList(),
    val logs: List<String> = emptyList()
)

@Serializable
data class PrivatePlayerState(
    val stateVersion: Long = 0L,
    val playerId: String = "",
    val name: String = "",
    val phase: String = "LOBBY",
    val raceNumber: Int = 1,
    val maxRaces: Int = 4,
    val points: Int = 0,
    val position: Int = 0,
    val activeRunner: Runner? = null,
    val effectiveRunnerId: String? = null,
    val roster: List<Runner> = emptyList(),
    val usedRunnerIds: List<String> = emptyList(),
    val isMyTurn: Boolean = false,
    val isMyDraftTurn: Boolean = false,
    val rerollsLeft: Int = 0,
    val pendingRoll: Int? = null,
    val pendingDoubleRocket: Boolean = false,
    val pendingPrompt: PlayerPrompt? = null,
    val tripped: Boolean = false,
    val eliminated: Boolean = false,
    val finishedRank: Int? = null,
    val displayMode: String = "2D"
)

@Serializable
data class RunnerMovementEvent(
    val sequence: Long = 0L,
    val playerId: String,
    val fromSpace: Int,
    val toSpace: Int,
    val cause: String = "NORMAL"
)

@Serializable
data class BoardAnimationEvent(
    val seqId: Long = 0L,
    val dieValue: Int? = null,
    val rollerName: String = "",
    val headline: String = "",
    val fromPositions: Map<String, Int> = emptyMap(),
    val toPositions: Map<String, Int> = emptyMap(),
    /** Ordered authoritative position changes; empty on legacy clients/events. */
    val movements: List<RunnerMovementEvent> = emptyList(),
    /** Explicit continuation stage for the authoritative resolution state machine. */
    val resolutionStage: String = "MOVEMENT"
)

@Serializable
data class ClientCommand(
    val type: String,
    val name: String? = null,
    val isHost: Boolean = false,
    val runnerId: String? = null,
    val choiceId: String? = null,
    val isReroll: Boolean = false,
    val doubleRocket: Boolean = false,
    val jogLegs: Boolean = false,
    val seqId: Long? = null,
    val displayMode: String? = null,
    val diceValue: Int? = null
)

data class ServerPlayer(
    val id: String,
    var name: String,
    var isHost: Boolean = false,
    var displayMode: String = "2D",
    var points: Int = 0,
    var position: Int = 0,
    var roster: MutableList<Runner> = mutableListOf(),
    var usedRunnerIds: MutableList<String> = mutableListOf(),
    var activeRunner: Runner? = null,
    var effectiveRunnerId: String? = null,
    var copycatTargetId: String? = null,
    var predictedRoll: Int? = null,
    var mastermindTargetId: String? = null,
    var tripped: Boolean = false,
    var eliminated: Boolean = false,
    var finishedRank: Int? = null,
    var rerollsLeft: Int = 0,
    var pendingRoll: Int? = null,
    var pendingDoubleRocket: Boolean = false,
    var pendingPrompt: PlayerPrompt? = null,
    var raceStartDone: Boolean = false,
    var turnStartPos: Int = 0
)

data class ServerGameState(
    var phase: String = "LOBBY",
    var raceNumber: Int = 1,
    val maxRaces: Int = 4,
    val trackLength: Int = 30,
    var isAnimating: Boolean = false,
    var currentTurnIndex: Int = 0,
    var currentTurnPlayerId: String? = null,
    var nextRaceStarterIndex: Int = 0,
    var draftRound: Int = 1,
    var draftDirection: Int = 1,
    var currentDraftIndex: Int = 0,
    var draftPool: MutableList<Runner> = mutableListOf(),
    val players: MutableList<ServerPlayer> = mutableListOf(),
    val raceFinishers: MutableList<ServerPlayer> = mutableListOf(),
    val eliminationOrder: MutableList<String> = mutableListOf(),
    val previousWinnerRunners: MutableList<Runner> = mutableListOf(),
    val logs: MutableList<String> = mutableListOf()
)
