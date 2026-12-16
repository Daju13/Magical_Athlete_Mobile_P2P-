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
    fun magicianCanChooseToRerollBeforeMovementIsApplied() {
        val magician = racer("magician-player", "magician")
        val opponent = racer("opponent", "legs", 20)
        magician.rerollsLeft = 2
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = magician.id,
            players = mutableListOf(magician, opponent)
        )
        val rolls = listOf(2, 5).iterator()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = {},
            onLogEvent = {},
            rollDie = { check(rolls.hasNext()); rolls.next() }
        )

        engine.handleRoll(magician.id)
        assertEquals(0, magician.position)
        assertEquals(2, magician.pendingRoll)
        assertEquals(2, magician.rerollsLeft)

        engine.handleRoll(magician.id, isReroll = true)
        assertEquals(0, magician.position)
        assertEquals(5, magician.pendingRoll)
        assertEquals(1, magician.rerollsLeft)

        engine.handleAction(magician.id, "ACCEPT_ROLL")
        assertEquals(5, magician.position)
        assertEquals(null, magician.pendingRoll)
        assertEquals(0, magician.rerollsLeft)
    }

    @Test
    fun magicianCanUseBothRerollsAndFinalRollResolvesAutomatically() {
        val magician = racer("magician-player", "magician")
        val opponent = racer("opponent", "legs", 20)
        magician.rerollsLeft = 2
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = magician.id,
            players = mutableListOf(magician, opponent)
        )
        val rolls = listOf(1, 4, 6).iterator()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = {},
            onLogEvent = {},
            rollDie = { check(rolls.hasNext()); rolls.next() }
        )

        engine.handleRoll(magician.id)
        assertEquals(1, magician.pendingRoll)
        engine.handleRoll(magician.id, isReroll = true)
        assertEquals(4, magician.pendingRoll)
        assertEquals(1, magician.rerollsLeft)
        assertEquals(0, magician.position)

        engine.handleRoll(magician.id, isReroll = true)
        assertEquals(null, magician.pendingRoll)
        assertEquals(0, magician.rerollsLeft)
        assertEquals(6, magician.position)
    }

    @Test
    fun dicemongerGrantsOneRerollAndMovesWhenAnotherPlayerUsesIt() {
        val current = racer("current", "legs")
        val dicemonger = racer("dicemonger", "dicemonger", 10)
        val opponent = racer("opponent", "hare", 20)
        current.rerollsLeft = 1
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = current.id,
            players = mutableListOf(current, dicemonger, opponent)
        )
        val rolls = listOf(2, 4).iterator()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = {},
            onLogEvent = {},
            rollDie = { check(rolls.hasNext()); rolls.next() }
        )

        engine.handleRoll(current.id)
        assertEquals(0, current.position)
        assertEquals(2, current.pendingRoll)
        engine.handleRoll(current.id, isReroll = true)

        assertEquals(4, current.position)
        assertEquals(11, dicemonger.position)
        assertEquals(null, current.pendingRoll)
    }

    @Test
    fun sisyphusReturnsToStartAndLosesOnePointOnSix() {
        val state = runTurn("sisyphus", listOf(6), initialPosition = 8, initialPoints = 4)
        assertEquals(0, state.players.first().position)
        assertEquals(3, state.players.first().points)
    }
}
