package com.magicalathlete.p2p.ar

import com.magicalathlete.p2p.model.PublicPlayerInfo
import kotlin.math.roundToInt

/**
 * Render-only projection of the authoritative 2D race state into the AR board's
 * authored SPACE nodes. This class does not own movement rules or game state.
 */
data class ArRunnerPlacement(
    val playerId: String,
    val runnerId: String,
    val logicalSpace: Int,
    val boardNode: String
)

object ArRaceStateBridge {
    fun placements(
        players: List<PublicPlayerInfo>,
        animatedPositions: Map<String, Float> = emptyMap()
    ): List<ArRunnerPlacement> = players.mapNotNull { player ->
        if (player.eliminated) return@mapNotNull null

        // activeRunner identifies the selected runner and its visual sprite.
        // effectiveRunnerId may represent a copied power and must not replace
        // the runner artwork shown on the 2D board.
        val runnerId = player.activeRunner?.id ?: return@mapNotNull null
        val logicalSpace = (animatedPositions[player.id] ?: player.position.toFloat())
            .roundToInt()
            .coerceIn(BoardSpaceMapping.FIRST_SPACE, BoardSpaceMapping.LAST_SPACE)

        ArRunnerPlacement(
            playerId = player.id,
            runnerId = runnerId,
            logicalSpace = logicalSpace,
            boardNode = BoardSpaceMapping.nodeName(logicalSpace)
        )
    }
}
