package com.magicalathlete.p2p.ar

import com.magicalathlete.p2p.model.BoardAnimationEvent
import com.magicalathlete.p2p.model.PrivatePlayerState
import com.magicalathlete.p2p.model.PublicGameState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-local read model shared by the 2D race screen and the AR renderer.
 *
 * The 2D game remains authoritative. This object transports the current
 * public/private UI state and the exact interpolated positions used by 2D.
 * Actions travel back to MainActivity, which forwards them through the existing
 * GameClientRepository/WebSocket command path.
 */
data class ArRaceSnapshot(
    val publicState: PublicGameState = PublicGameState(),
    val playerState: PrivatePlayerState = PrivatePlayerState(),
    val animationEvent: BoardAnimationEvent? = null,
    val animatedPositions: Map<String, Float> = emptyMap(),
    val isHost: Boolean = false
)

sealed interface ArRaceAction {
    data class RollDice(
        val isReroll: Boolean,
        val doubleRocket: Boolean,
        val jogLegs: Boolean
    ) : ArRaceAction
    data class PromptChoice(val choiceId: String) : ArRaceAction
    data object AnimationFinished : ArRaceAction
    data object NextRace : ArRaceAction
    data object ResetLobby : ArRaceAction
}

object ArRaceSession {
    private val mutableSnapshot = MutableStateFlow(ArRaceSnapshot())
    val snapshot: StateFlow<ArRaceSnapshot> = mutableSnapshot.asStateFlow()

    private val mutableActions = MutableSharedFlow<ArRaceAction>(extraBufferCapacity = 16)
    val actions: SharedFlow<ArRaceAction> = mutableActions.asSharedFlow()

    fun publish(
        publicState: PublicGameState,
        animatedPositions: Map<String, Float>,
        playerState: PrivatePlayerState,
        animationEvent: BoardAnimationEvent?,
        isHost: Boolean
    ) {
        mutableSnapshot.value = ArRaceSnapshot(
            publicState = publicState,
            playerState = playerState,
            animationEvent = animationEvent,
            animatedPositions = animatedPositions.toMap(),
            isHost = isHost
        )
    }

    fun dispatch(action: ArRaceAction) {
        mutableActions.tryEmit(action)
    }

    fun clear() {
        mutableSnapshot.value = ArRaceSnapshot()
    }
}
