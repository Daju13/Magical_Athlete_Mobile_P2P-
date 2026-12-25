package com.magicalathlete.p2p.ar

import com.magicalathlete.p2p.model.PublicPlayerInfo
import com.magicalathlete.p2p.model.Runner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArRaceStateBridgeTest {
    private fun runner(id: String) = Runner(
        id = id,
        name = id,
        icon = "🏃",
        color = "#FFFFFF",
        powerTitle = "TEST",
        ability = "Test runner"
    )

    @Test
    fun usesSelectedRunnerArtworkInsteadOfCopiedPowerIdentity() {
        val placements = ArRaceStateBridge.placements(
            listOf(
                PublicPlayerInfo(
                    id = "p1",
                    name = "Player 1",
                    position = 12,
                    activeRunner = runner("heckler"),
                    effectiveRunnerId = "copycat"
                )
            )
        )

        assertEquals(1, placements.size)
        assertEquals("heckler", placements.single().runnerId)
        assertEquals(12, placements.single().logicalSpace)
        assertEquals("SPACE_12", placements.single().boardNode)
    }

    @Test
    fun animatedPositionOverridesSnapshotAndMapsToSameNumberedNode() {
        val placements = ArRaceStateBridge.placements(
            players = listOf(
                PublicPlayerInfo(
                    id = "p1",
                    name = "Player 1",
                    position = 2,
                    activeRunner = runner("alchemist")
                )
            ),
            animatedPositions = mapOf("p1" to 9.6f)
        )

        assertEquals(10, placements.single().logicalSpace)
        assertEquals("SPACE_10", placements.single().boardNode)
    }

    @Test
    fun excludesEliminatedPlayersAndPlayersWithoutSelectedRunner() {
        val placements = ArRaceStateBridge.placements(
            listOf(
                PublicPlayerInfo(
                    id = "eliminated",
                    name = "Eliminated",
                    position = 4,
                    activeRunner = runner("hare"),
                    eliminated = true
                ),
                PublicPlayerInfo(
                    id = "unselected",
                    name = "Unselected",
                    position = 7,
                    effectiveRunnerId = "copycat"
                )
            )
        )

        assertTrue(placements.isEmpty())
    }

    @Test
    fun clampsPositionsToTheBoardRange() {
        val placements = ArRaceStateBridge.placements(
            listOf(
                PublicPlayerInfo(
                    id = "before",
                    name = "Before",
                    position = -5,
                    activeRunner = runner("gunk")
                ),
                PublicPlayerInfo(
                    id = "after",
                    name = "After",
                    position = 35,
                    activeRunner = runner("hare")
                )
            )
        )

        assertEquals(listOf(0, 30), placements.map { it.logicalSpace })
        assertEquals(listOf("SPACE_00", "SPACE_30"), placements.map { it.boardNode })
    }
}
