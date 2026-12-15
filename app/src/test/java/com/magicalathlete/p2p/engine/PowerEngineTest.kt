package com.magicalathlete.p2p.engine

import com.magicalathlete.p2p.model.Runner
import com.magicalathlete.p2p.model.RunnersPool
import com.magicalathlete.p2p.model.ServerGameState
import com.magicalathlete.p2p.model.ServerPlayer
import org.junit.Assert.assertEquals
import org.junit.Test

class PowerEngineTest {

    private fun racer(id: String, runnerId: String, position: Int = 0): ServerPlayer {
        val runner: Runner = requireNotNull(RunnersPool.getById(runnerId))
        return ServerPlayer(
            id = id,
            name = id,
            position = position,
            activeRunner = runner,
            effectiveRunnerId = runner.id
        )
    }

    private fun runTurn(
        runnerId: String,
        dieRolls: List<Int>,
        otherRunnerId: String = "legs",
        otherPosition: Int = 20,
        initialPosition: Int = 0,
        initialPoints: Int = 0,
        doubleRocket: Boolean = false,
        jogLegs: Boolean = false
    ): ServerGameState {
        val current = racer("current", runnerId, initialPosition)
        val other = racer("other", otherRunnerId, otherPosition)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = current.id,
            players = mutableListOf(current, other)
        )
        current.points = initialPoints
        val rolls = dieRolls.iterator()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = {},
            onLogEvent = {},
            rollDie = { check(rolls.hasNext()) { "Unexpected extra die roll" }; rolls.next() }
        )
        engine.handleRoll(current.id, doubleRocket = doubleRocket, jogLegs = jogLegs)
        return state
    }

    @Test
    fun alchemistConvertsRollOfOneIntoFourSpaces() {
        val state = runTurn("alchemist", listOf(1))
        assertEquals(4, state.players.first().position)
    }

    @Test
    fun alchemistConvertsRollOfTwoIntoFourSpaces() {
        val state = runTurn("alchemist", listOf(2))
        assertEquals(4, state.players.first().position)
    }

    @Test
    fun hareAddsTwoSpacesToMainMove() {
        val state = runTurn("hare", listOf(3))
        assertEquals(5, state.players.first().position)
    }

    @Test
    fun legsMovesFiveSpacesWithoutConsumingADieRoll() {
        val state = runTurn("legs", emptyList(), jogLegs = true)
        assertEquals(5, state.players.first().position)
    }

    @Test
    fun rocketScientistDoublesMoveAndIsTripped() {
        val state = runTurn("rocket_scientist", listOf(3), doubleRocket = true)
        assertEquals(6, state.players.first().position)
        org.junit.Assert.assertTrue(state.players.first().tripped)
    }

    @Test
    fun sisyphusReturnsToStartAndLosesOnePointOnSix() {
        val state = runTurn("sisyphus", listOf(6), initialPosition = 8, initialPoints = 4)
        assertEquals(0, state.players.first().position)
        assertEquals(3, state.players.first().points)
    }
}
