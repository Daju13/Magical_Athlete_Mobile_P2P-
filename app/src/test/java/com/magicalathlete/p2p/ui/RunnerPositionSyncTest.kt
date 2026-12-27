package com.magicalathlete.p2p.ui

import com.magicalathlete.p2p.model.PublicPlayerInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunnerPositionSyncTest {
    @Test
    fun staleSnapshotCannotReplaceCompletedAnimationPositions() {
        val expected = mapOf("p1" to 12, "p2" to 7)
        val stalePlayers = listOf(
            PublicPlayerInfo(id = "p1", name = "Player 1", position = 0),
            PublicPlayerInfo(id = "p2", name = "Player 2", position = 3)
        )

        assertFalse(hasAuthoritativePositionsCaughtUp(expected, stalePlayers))
    }

    @Test
    fun matchingAuthoritativeSnapshotReleasesPendingPositions() {
        val expected = mapOf("p1" to 12, "p2" to 7)
        val authoritativePlayers = listOf(
            PublicPlayerInfo(id = "p1", name = "Player 1", position = 12),
            PublicPlayerInfo(id = "p2", name = "Player 2", position = 7)
        )

        assertTrue(hasAuthoritativePositionsCaughtUp(expected, authoritativePlayers))
    }

    @Test
    fun missingPlayerDoesNotCountAsAuthoritativeConfirmation() {
        val expected = mapOf("p1" to 12, "p2" to 7)
        val partialPlayers = listOf(
            PublicPlayerInfo(id = "p1", name = "Player 1", position = 12)
        )

        assertFalse(hasAuthoritativePositionsCaughtUp(expected, partialPlayers))
    }

    @Test
    fun noPendingAnimationTargetsAllowsNormalInitialSynchronization() {
        val players = listOf(
            PublicPlayerInfo(id = "p1", name = "Player 1", position = 4)
        )

        assertTrue(hasAuthoritativePositionsCaughtUp(null, players))
        assertTrue(hasAuthoritativePositionsCaughtUp(emptyMap(), players))
    }
}
