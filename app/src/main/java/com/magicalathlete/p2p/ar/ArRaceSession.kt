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

enum class DiceInputMode { DIGITAL, PHYSICAL }

data class ArRaceSnapshot(
    val publicState: PublicGameState = PublicGameState(),
    val playerState: PrivatePlayerState = PrivatePlayerState(),
    val animationEvent: BoardAnimationEvent? = null,
    val animatedPositions: Map<String, Float> = emptyMap(),
    val isHost: Boolean = false,
    val diceInputMode: DiceInputMode = DiceInputMode.DIGITAL,
    val physicalDiceScanRequested: Boolean = false,
    val physicalDiceScanRequestId: Long = 0L,
    val physicalDiceIsReroll: Boolean = false,
    val physicalDiceDoubleRocket: Boolean = false,
    val physicalDiceStatus: String = "Dado digital selecionado.",
    val physicalDiceValue: Int? = null
)

sealed interface ArRaceAction {
    data class RollDice(val isReroll: Boolean, val doubleRocket: Boolean, val jogLegs: Boolean) : ArRaceAction
    data class PhysicalDiceResult(val value: Int, val isReroll: Boolean, val doubleRocket: Boolean) : ArRaceAction
    data class PromptChoice(val choiceId: String) : ArRaceAction
    data object NextRace : ArRaceAction
    data object ResetLobby : ArRaceAction
}

object ArRaceSession {
    private val mutableSnapshot = MutableStateFlow(ArRaceSnapshot())
    val snapshot: StateFlow<ArRaceSnapshot> = mutableSnapshot.asStateFlow()
    private val mutableActions = MutableSharedFlow<ArRaceAction>(extraBufferCapacity = 16)
    val actions: SharedFlow<ArRaceAction> = mutableActions.asSharedFlow()

    fun publish(publicState: PublicGameState, animatedPositions: Map<String, Float>, playerState: PrivatePlayerState, animationEvent: BoardAnimationEvent?, isHost: Boolean) {
        mutableSnapshot.value = mutableSnapshot.value.copy(
            publicState = publicState,
            playerState = playerState,
            animationEvent = animationEvent,
            animatedPositions = animatedPositions.toMap(),
            isHost = isHost
        )
    }

    fun setDiceInputMode(mode: DiceInputMode) {
        mutableSnapshot.value = mutableSnapshot.value.copy(
            diceInputMode = mode,
            physicalDiceScanRequested = false,
            physicalDiceValue = null,
            physicalDiceStatus = if (mode == DiceInputMode.PHYSICAL)
                "Dado físico selecionado. Posicione o dado parado no centro da câmera."
            else "Dado digital selecionado."
        )
    }

    fun requestPhysicalDiceScan(isReroll: Boolean = false, doubleRocket: Boolean = false) {
        val current = mutableSnapshot.value
        if (current.diceInputMode != DiceInputMode.PHYSICAL) return
        mutableSnapshot.value = current.copy(
            physicalDiceScanRequested = true,
            physicalDiceScanRequestId = current.physicalDiceScanRequestId + 1L,
            physicalDiceIsReroll = isReroll,
            physicalDiceDoubleRocket = doubleRocket,
            physicalDiceStatus = "Detectando o dado parado… mantenha-o visível no centro da câmera.",
            physicalDiceValue = null
        )
    }

    fun updatePhysicalDiceStatus(status: String) {
        val current = mutableSnapshot.value
        if (current.physicalDiceScanRequested && current.physicalDiceStatus != status) {
            mutableSnapshot.value = current.copy(physicalDiceStatus = status)
        }
    }

    fun completePhysicalDiceTestScan(value: Int) {
        if (value !in 1..6) return
        val current = mutableSnapshot.value
        if (current.diceInputMode != DiceInputMode.PHYSICAL || !current.physicalDiceScanRequested) return
        mutableSnapshot.value = current.copy(
            physicalDiceScanRequested = false,
            physicalDiceValue = value,
            physicalDiceStatus = "Resultado reconhecido: $value"
        )
    }

    fun submitPhysicalDiceResult(value: Int) {
        if (value !in 1..6) return
        val current = mutableSnapshot.value
        if (!current.physicalDiceScanRequested || current.diceInputMode != DiceInputMode.PHYSICAL) return
        mutableSnapshot.value = current.copy(
            physicalDiceScanRequested = false,
            physicalDiceValue = value,
            physicalDiceStatus = "Resultado reconhecido: $value. Enviando à partida…"
        )
        mutableActions.tryEmit(ArRaceAction.PhysicalDiceResult(value, current.physicalDiceIsReroll, current.physicalDiceDoubleRocket))
    }

    fun dispatch(action: ArRaceAction) { mutableActions.tryEmit(action) }
    fun clear() { mutableSnapshot.value = ArRaceSnapshot() }
}
