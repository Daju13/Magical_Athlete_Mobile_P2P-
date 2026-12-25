package com.magicalathlete.p2p.ar

import com.magicalathlete.p2p.model.PublicGameState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-local read model shared by the 2D race screen and the AR renderer.
 *
 * The 2D game remains authoritative. This object only transports its latest
 * public snapshot and the exact interpolated positions already used by the
 * 2D animation; it never advances a runner or acknowledges a server event.
 */
data class ArRaceSnapshot(
    val publicState: PublicGameState = PublicGameState(),
    val animatedPositions: Map<String, Float> = emptyMap()
)

object ArRaceSession {
    private val mutableSnapshot = MutableStateFlow(ArRaceSnapshot())
    val snapshot: StateFlow<ArRaceSnapshot> = mutableSnapshot.asStateFlow()

    fun publish(publicState: PublicGameState, animatedPositions: Map<String, Float>) {
        mutableSnapshot.value = ArRaceSnapshot(
            publicState = publicState,
            animatedPositions = animatedPositions.toMap()
        )
    }

    fun clear() {
        mutableSnapshot.value = ArRaceSnapshot()
    }
}
