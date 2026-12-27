package com.magicalathlete.p2p.ui

import com.magicalathlete.p2p.model.PublicPlayerInfo

/**
 * Prevents a locally completed animation from being replaced by the previous
 * server snapshot while its acknowledgement is still crossing the network.
 *
 * A null/empty target means there was no movement to reconcile. Every expected
 * player must be present in the authoritative snapshot at the target position
 * before the UI is allowed to replace its animated positions.
 */
internal fun hasAuthoritativePositionsCaughtUp(
    expectedPositions: Map<String, Int>?,
    players: List<PublicPlayerInfo>
): Boolean {
    if (expectedPositions.isNullOrEmpty()) return true

    val authoritativePositions = players.associate { it.id to it.position }
    return expectedPositions.all { (playerId, targetPosition) ->
        authoritativePositions[playerId] == targetPosition
    }
}
