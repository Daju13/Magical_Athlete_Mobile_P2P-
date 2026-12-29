package com.magicalathlete.p2p.engine

import com.magicalathlete.p2p.model.Runner
import com.magicalathlete.p2p.model.RunnersPool
import com.magicalathlete.p2p.model.ServerGameState
import com.magicalathlete.p2p.model.ServerPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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
        runBlocking { engine.handleRoll(current.id, doubleRocket = doubleRocket, jogLegs = jogLegs) }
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

        runBlocking { engine.handleRoll(magician.id) }
        assertEquals(0, magician.position)
        assertEquals(2, magician.pendingRoll)
        assertEquals(2, magician.rerollsLeft)

        runBlocking { engine.handleRoll(magician.id, isReroll = true) }
        assertEquals(0, magician.position)
        assertEquals(5, magician.pendingRoll)
        assertEquals(1, magician.rerollsLeft)

        runBlocking { engine.handleAction(magician.id, "ACCEPT_ROLL") }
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

        runBlocking { engine.handleRoll(magician.id) }
        assertEquals(1, magician.pendingRoll)
        runBlocking { engine.handleRoll(magician.id, isReroll = true) }
        assertEquals(4, magician.pendingRoll)
        assertEquals(1, magician.rerollsLeft)
        assertEquals(0, magician.position)

        runBlocking { engine.handleRoll(magician.id, isReroll = true) }
        assertEquals(null, magician.pendingRoll)
        assertEquals(0, magician.rerollsLeft)
        assertEquals(6, magician.position)
    }

    @Test
    fun scoocherMovesWhenMagicianUsesAReroll() {
        val magician = racer("magician", "magician", 0).apply { rerollsLeft = 2 }
        val scoocher = racer("scoocher", "scoocher", 10)
        val opponent = racer("opponent", "legs", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = magician.id,
            players = mutableListOf(magician, scoocher, opponent)
        )
        val rolls = listOf(2, 5).iterator()
        val engine = PowerEngine(
            state, {}, {}, {},
            rollDie = { check(rolls.hasNext()); rolls.next() }
        )

        runBlocking { engine.handleRoll(magician.id) }
        runBlocking { engine.handleRoll(magician.id, isReroll = true) }

        assertEquals(11, scoocher.position)
        assertEquals(5, magician.pendingRoll)
    }

    @Test
    fun dicemongerGrantsOneRerollAndMovesWhenAnotherPlayerUsesIt() {
        val current = racer("current", "legs")
        val dicemonger = racer("dicemonger", "dicemonger", 10)
        val opponent = racer("opponent", "hare", 20)
        current.rerollsLeft = 1
        val state = ServerGameState(
            phase = "RACING",
            raceNumber = 2,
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

        runBlocking { engine.handleRoll(current.id) }
        assertEquals(0, current.position)
        assertEquals(2, current.pendingRoll)
        runBlocking { engine.handleRoll(current.id, isReroll = true) }

        assertEquals(4, current.position)
        assertEquals(12, dicemonger.position) // House 11 arrow advances one more space.
        assertEquals(null, current.pendingRoll)
    }

    @Test
    fun hecklerMovementResolvesWildWildsArrowAtDestination() {
        val current = racer("current", "legs", 0)
        val heckler = racer("heckler", "heckler", 9)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            raceNumber = 2,
            currentTurnIndex = 0,
            currentTurnPlayerId = current.id,
            players = mutableListOf(current, heckler, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 1 })

        runBlocking { engine.handleRoll(current.id) }

        assertEquals(12, heckler.position) // Heckler moves 2 to house 11, then its arrow advances 1.
    }

    @Test
    fun cheerleaderMovementResolvesWildWildsArrowForOtherRacersAndSelf() {
        val cheerleader = racer("cheerleader", "cheerleader", 10)
        val last = racer("last", "legs", 5)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            raceNumber = 2,
            currentTurnIndex = 0,
            currentTurnPlayerId = cheerleader.id,
            players = mutableListOf(cheerleader, last, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 3 })

        runBlocking { engine.handleAction(cheerleader.id, "CHEER_YES") }

        assertEquals(10, last.position) // +2 reaches house 7, whose arrow advances 3.
        assertEquals(12, cheerleader.position) // +1 reaches house 11, whose arrow advances 1.
    }

    @Test
    fun sisyphusReturnsToStartAndLosesOnePointOnSix() {
        val state = runTurn("sisyphus", listOf(6), initialPosition = 8, initialPoints = 4)
        assertEquals(0, state.players.first().position)
        assertEquals(3, state.players.first().points)
    }
    @Test
    fun leaptoadSkipsOccupiedSpacesWhenMovingBackward() {
        val leaptoad = racer("leaptoad", "leaptoad", 10)
        val blocker = racer("blocker", "legs", 9)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = leaptoad.id,
            players = mutableListOf(leaptoad, blocker)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 3 })

        runBlocking { engine.movePlayer(leaptoad, -2, ignoreLandingTriggers = true) }

        assertEquals(7, leaptoad.position)
    }

    @Test
    fun leaptoadStillTriggersBananaWhenJumpingOverItsOccupiedSpace() {
        val leaptoad = racer("leaptoad", "leaptoad", 10)
        val banana = racer("banana", "banana", 9)
        val other = racer("other", "legs", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = leaptoad.id,
            players = mutableListOf(leaptoad, banana, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 3 })

        runBlocking { engine.movePlayer(leaptoad, -2, ignoreLandingTriggers = true) }

        assertEquals(7, leaptoad.position)
        org.junit.Assert.assertTrue(leaptoad.tripped)
    }

    @Test
    fun sticklerPreventsOvershootForPowerMovementToo() {
        val moving = racer("moving", "legs", 28)
        val stickler = racer("stickler", "stickler", 5)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = moving.id,
            players = mutableListOf(moving, stickler)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 3 })

        runBlocking { engine.movePlayer(moving, 5, source = "DUEL") }

        assertEquals(28, moving.position)
        assertEquals(null, moving.finishedRank)
    }

    @Test
    fun onlyRemainingRacerWinsRaceImmediately() {
        val eliminated = racer("eliminated", "legs", 12).apply { this.eliminated = true }
        val survivor = racer("survivor", "hare", 8)
        val state = ServerGameState(
            phase = "RACING",
            players = mutableListOf(eliminated, survivor)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 2 })

        val ended = runBlocking { engine.checkFinishers() }

        assertEquals(true, ended)
        assertEquals("FINISHED", state.phase)
        assertEquals(1, survivor.finishedRank)
        assertEquals(survivor.id, state.raceFinishers.single().id)
    }

    @Test
    fun suckerfishCanChooseToFollowTheWholeMove() = runBlocking {
        val suckerfish = racer("suckerfish", "suckerfish", 6)
        val moving = racer("moving", "legs", 6)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 1,
            currentTurnPlayerId = moving.id,
            players = mutableListOf(suckerfish, moving, other)
        )
        val promptSnapshots = mutableListOf<Boolean>()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = {},
            onLogEvent = {},
            onBroadcastInteractivePrompt = {
                promptSnapshots += (suckerfish.pendingPrompt != null)
            },
            rollDie = { 2 }
        )

        val movement = async { engine.movePlayer(moving, 3) }
        yield()

        assertEquals(9, moving.position)
        assertEquals(6, suckerfish.position)
        assertEquals("SUCKERFISH_FOLLOW", suckerfish.pendingPrompt?.promptId)
        assertEquals(listOf(true), promptSnapshots)
        org.junit.Assert.assertFalse(movement.isCompleted)
        org.junit.Assert.assertFalse(
            engine.submitPendingPromptResponse("moving", "SUCKERFISH_FOLLOW_9")
        )
        org.junit.Assert.assertFalse(
            engine.submitPendingPromptResponse(suckerfish.id, "SUCKERFISH_FOLLOW_10")
        )
        org.junit.Assert.assertTrue(
            engine.submitPendingPromptResponse(suckerfish.id, "SUCKERFISH_FOLLOW_9")
        )
        movement.await()

        assertEquals(9, suckerfish.position)
        assertEquals(null, suckerfish.pendingPrompt)
        assertEquals(listOf(true, false), promptSnapshots)
    }

    @Test
    fun suckerfishCanChooseToStayWithoutMovingOrTriggeringArrivalEffects() = runBlocking {
        val suckerfish = racer("suckerfish", "suckerfish", 6)
        val moving = racer("moving", "legs", 6)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 1,
            currentTurnPlayerId = moving.id,
            players = mutableListOf(suckerfish, moving, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 2 })

        val movement = async { engine.movePlayer(moving, 3) }
        yield()
        assertEquals("SUCKERFISH_FOLLOW", suckerfish.pendingPrompt?.promptId)
        org.junit.Assert.assertFalse(movement.isCompleted)
        org.junit.Assert.assertTrue(engine.submitPendingPromptResponse(suckerfish.id, "SUCKERFISH_STAY"))
        movement.await()

        assertEquals(6, suckerfish.position)
        assertEquals(null, suckerfish.pendingPrompt)
    }

    @Test
    fun disconnectingSuckerfishControllerUsesStayAndUnblocksResolution() = runBlocking {
        val suckerfish = racer("suckerfish", "suckerfish", 6)
        val moving = racer("moving", "legs", 6)
        val other = racer("other", "legs", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 1,
            currentTurnPlayerId = moving.id,
            players = mutableListOf(suckerfish, moving, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 2 })

        val movement = async { engine.movePlayer(moving, 3) }
        yield()
        assertEquals("SUCKERFISH_FOLLOW", suckerfish.pendingPrompt?.promptId)
        org.junit.Assert.assertFalse(movement.isCompleted)

        org.junit.Assert.assertTrue(engine.cancelPendingPromptForPlayer(suckerfish.id))
        movement.await()

        assertEquals(6, suckerfish.position)
        assertEquals(null, suckerfish.pendingPrompt)
        org.junit.Assert.assertFalse(engine.cancelPendingPromptForPlayer(suckerfish.id))
    }

    @Test
    fun suckerfishFollowTriggersScoocher() = runBlocking {
        val suckerfish = racer("suckerfish", "suckerfish", 6)
        val moving = racer("moving", "legs", 6)
        val scoocher = racer("scoocher", "scoocher", 10)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 1,
            currentTurnPlayerId = moving.id,
            players = mutableListOf(suckerfish, moving, scoocher, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 2 })

        val movement = async { engine.movePlayer(moving, 3) }
        yield()
        assertEquals(6, suckerfish.position)
        assertEquals("SUCKERFISH_FOLLOW", suckerfish.pendingPrompt?.promptId)
        org.junit.Assert.assertFalse(movement.isCompleted)
        org.junit.Assert.assertTrue(
            engine.submitPendingPromptResponse(suckerfish.id, "SUCKERFISH_FOLLOW_9")
        )
        movement.await()

        assertEquals(9, suckerfish.position)
        assertEquals(11, scoocher.position)
    }

    @Test
    fun partyAnimalPullsAllOtherRacersTowardItsSpaceSimultaneously() {
        val party = racer("party", "party_animal", 5)
        val behind = racer("behind", "legs", 3)
        val ahead = racer("ahead", "hare", 7)
        val alreadyThere = racer("same", "coach", 5)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = party.id,
            players = mutableListOf(party, behind, ahead, alreadyThere)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 4 })

        runBlocking { engine.startTurn(party.id) }

        assertEquals(5, party.position)
        assertEquals(4, behind.position)
        assertEquals(6, ahead.position)
        assertEquals(5, alreadyThere.position)
    }

    @Test
    fun partyAnimalPullCarriesSuckerfishWithItsMovingRacer() = runBlocking {
        val party = racer("party", "party_animal", 5)
        val moving = racer("moving", "legs", 3)
        val suckerfish = racer("suckerfish", "suckerfish", 3)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = party.id,
            players = mutableListOf(party, moving, suckerfish)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 4 })

        val turnStart = async { engine.startTurn(party.id) }
        yield()

        assertEquals(4, moving.position)
        assertEquals(3, suckerfish.position)
        assertEquals("SUCKERFISH_FOLLOW", suckerfish.pendingPrompt?.promptId)
        org.junit.Assert.assertFalse(turnStart.isCompleted)
        org.junit.Assert.assertTrue(
            engine.submitPendingPromptResponse(suckerfish.id, "SUCKERFISH_FOLLOW_4")
        )
        turnStart.await()

        assertEquals(4, suckerfish.position)
        assertEquals(null, suckerfish.pendingPrompt)
    }

    @Test
    fun gunkReducesAnotherRacersMainMoveByOne() {
        val state = runTurn(
            runnerId = "legs",
            dieRolls = listOf(4),
            otherRunnerId = "gunk",
            otherPosition = 20
        )
        assertEquals(3, state.players.first().position)
    }

    @Test
    fun gunkDoesNotReduceItsOwnMainMove() {
        val state = runTurn(
            runnerId = "gunk",
            dieRolls = listOf(4),
            otherRunnerId = "legs",
            otherPosition = 20
        )
        assertEquals(4, state.players.first().position)
    }

    @Test
    fun gunkAlsoReducesLegsAlternativeMainMove() {
        val state = runTurn(
            runnerId = "legs",
            dieRolls = emptyList(),
            otherRunnerId = "gunk",
            otherPosition = 20,
            jogLegs = true
        )
        assertEquals(4, state.players.first().position)
    }

    @Test
    fun centaurPublishesEveryPositionChangeInAuthoritativeOrder() {
        val centaur = racer("centaur-player", "centaur", 10)
        val target = racer("target-player", "legs", 12)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = centaur.id,
            players = mutableListOf(centaur, target)
        )
        val events = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = { events += it },
            onLogEvent = {},
            rollDie = { 3 }
        )

        runBlocking { engine.handleRoll(centaur.id) }

        val movements = events.flatMap { it.movements }
        assertEquals(
            listOf(
                centaur.id to (10 to 11),
                centaur.id to (11 to 12),
                target.id to (12 to 11),
                target.id to (11 to 10),
                centaur.id to (12 to 13)
            ),
            movements.map { it.playerId to (it.fromSpace to it.toSpace) }
        )
        assertEquals(movements.indices.map { it.toLong() }, movements.map { it.sequence })
        assertEquals("CENTAUR", movements.first { it.playerId == target.id }.cause)
    }

    @Test
    fun trippedHypnotistCanUsePreMovePowerBeforeSkippingMainMove() {
        val hypnotist = racer("hypnotist", "hypnotist", 5).apply { tripped = true }
        val target = racer("target", "legs", 12)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = hypnotist.id,
            players = mutableListOf(hypnotist, target, other)
        )
        val engine = PowerEngine(
            state, {}, {}, {},
            rollDie = { error("A tripped runner must not roll for the skipped main move") }
        )

        runBlocking { engine.startTurn(hypnotist.id) }
        assertEquals("HYPNOTIST_PROMPT", hypnotist.pendingPrompt?.promptId)

        runBlocking { engine.handleAction(hypnotist.id, "HYP_${target.id}") }
        assertEquals(5, target.position)
        assertEquals(true, hypnotist.tripped)

        runBlocking { engine.handleRoll(hypnotist.id) }
        assertEquals(false, hypnotist.tripped)
        assertEquals(5, hypnotist.position)
    }

    @Test
    fun copycatNeverCopiesBeforeRacePowers() {
        val copycat = racer("copycat-player", "copycat", 10)
        val leader = racer("leader", "sisyphus", 20)
        copycat.copycatTargetId = leader.id
        val state = ServerGameState(
            phase = "RACING",
            players = mutableListOf(copycat, leader)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 4 })

        org.junit.Assert.assertFalse(engine.hasPower(copycat, "sisyphus"))
        org.junit.Assert.assertFalse(engine.hasPower(copycat, "egg"))
        org.junit.Assert.assertFalse(engine.hasPower(copycat, "twin"))
    }

    @Test
    fun thirdWheelWarpPublishesWarpMovementCause() {
        val thirdWheel = racer("third-wheel", "third_wheel", 2)
        val first = racer("first", "legs", 8)
        val second = racer("second", "hare", 8)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = thirdWheel.id,
            players = mutableListOf(thirdWheel, first, second)
        )
        val animations = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val engine = PowerEngine(
            state, {}, { animations += it }, {}, rollDie = { 4 }
        )

        runBlocking { engine.startTurn(thirdWheel.id) }
        runBlocking { engine.handleAction(thirdWheel.id, "TW_8") }

        assertEquals(8, thirdWheel.position)
        org.junit.Assert.assertTrue(
            animations.flatMap { it.movements }.any {
                it.playerId == thirdWheel.id &&
                    it.cause == "WARP_THIRD_WHEEL" &&
                    it.fromSpace == 2 && it.toSpace == 8
            }
        )
    }

    @Test
    fun flipFlopSwapResolvesLandingPowersAtBothDestinations() {
        val flip = racer("flip", "flipflop", 5)
        val target = racer("target", "legs", 8)
        val babaAtEight = racer("baba-eight", "baba_yaga", 8)
        val babaAtFive = racer("baba-five", "baba_yaga", 5)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = flip.id,
            players = mutableListOf(flip, target, babaAtEight, babaAtFive)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 4 })

        runBlocking { engine.handleAction(flip.id, "FLIP_${target.id}") }

        assertEquals(8, flip.position)
        assertEquals(5, target.position)
        // A troca é simultânea: pela regra oficial, nenhum dos dois tropeça
        // apenas por aterrissar junto de Baba Yaga nessa mesma resolução.
        org.junit.Assert.assertFalse(flip.tripped)
        org.junit.Assert.assertFalse(target.tripped)
    }

    @Test
    fun ordinaryArrivalAtStationaryBabaYagaTripsTheArrivingRacer() {
        val arriving = racer("arriving", "legs", 4)
        val baba = racer("baba", "baba_yaga", 5)
        val other = racer("other", "hare", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = arriving.id,
            players = mutableListOf(arriving, baba, other)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 1 })

        runBlocking { engine.movePlayer(arriving, 1) }

        org.junit.Assert.assertTrue(arriving.tripped)
    }

    @Test
    fun copycatPowerResolutionStopsWhenCopycatsWouldFormACycle() {
        val first = racer("first-copycat", "copycat", 10)
        val second = racer("second-copycat", "copycat", 10)
        first.copycatTargetId = second.id
        second.copycatTargetId = first.id
        val state = ServerGameState(
            phase = "RACING",
            players = mutableListOf(first, second)
        )
        val engine = PowerEngine(state, {}, {}, {}, rollDie = { 4 })

        org.junit.Assert.assertFalse(engine.hasPower(first, "hare"))
    }

    @Test
    fun duelistCanResolveSuccessiveDuelsWhenOpponentsRemainOnItsSpace() {
        val duelist = racer("duelist", "duelist", 5)
        val firstOpponent = racer("first", "legs", 4)
        val secondOpponent = racer("second", "hare", 5)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 1,
            currentTurnPlayerId = firstOpponent.id,
            players = mutableListOf(duelist, firstOpponent, secondOpponent)
        )
        val rolls = listOf(1, 6, 1, 6).iterator()
        val engine = PowerEngine(
            state, {}, {}, {},
            rollDie = { check(rolls.hasNext()); rolls.next() }
        )

        runBlocking { engine.movePlayer(firstOpponent, 1) }

        assertEquals(5, duelist.position)
        assertEquals(7, firstOpponent.position)
        assertEquals(7, secondOpponent.position)
    }

    @Test
    fun lackeyReactionWaitsForVisibleRollResultAndItsOwnMovementStep() = runBlocking {
        val roller = racer("roller", "legs", 0)
        val lackey = racer("lackey", "lackey", 10)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = roller.id,
            players = mutableListOf(roller, lackey)
        )
        val animations = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = { animations += it },
            onLogEvent = {},
            rollDie = { 6 }
        )

        engine.handleRoll(roller.id)

        assertEquals("ROLL_RESULT", animations.first().resolutionStage)
        assertEquals(6, animations.first().dieValue)
        val lackeyEventIndex = animations.indexOfFirst { event ->
            event.movements.any { it.playerId == lackey.id && it.cause == "LACKEY" }
        }
        val rollerEventIndex = animations.indexOfFirst { event ->
            event.movements.any { it.playerId == roller.id && it.cause == "DICE" }
        }
        org.junit.Assert.assertTrue(lackeyEventIndex > 0)
        org.junit.Assert.assertTrue(rollerEventIndex > lackeyEventIndex)
        org.junit.Assert.assertEquals("MOVEMENT", animations[lackeyEventIndex].resolutionStage)
        org.junit.Assert.assertEquals("MOVEMENT", animations[rollerEventIndex].resolutionStage)
        org.junit.Assert.assertTrue(
            animations[lackeyEventIndex].seqId < animations[rollerEventIndex].seqId
        )
    }

    @Test
    fun rollResolutionWaitsForAckBeforeMovementAndLandingEffects() = runBlocking {
        val roller = racer("roller", "legs", 4)
        val other = racer("other", "legs", 20)
        val state = ServerGameState(
            phase = "RACING",
            raceNumber = 2,
            currentTurnIndex = 0,
            currentTurnPlayerId = roller.id,
            players = mutableListOf(roller, other)
        )
        val events = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val acknowledgements = List(3) { CompletableDeferred<Unit>() }
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = { event ->
                events += event
                acknowledgements.getOrNull(events.lastIndex)?.await()
            },
            onLogEvent = {},
            rollDie = { 1 }
        )

        val resolution = async { engine.handleRoll(roller.id) }
        yield()

        assertEquals(1, events.size)
        assertEquals("ROLL_RESULT", events[0].resolutionStage)
        assertEquals(4, roller.position)
        assertEquals(roller.id, state.currentTurnPlayerId)
        org.junit.Assert.assertFalse(roller.tripped)
        org.junit.Assert.assertFalse(resolution.isCompleted)

        acknowledgements[0].complete(Unit)
        yield()
        assertEquals(2, events.size)
        assertEquals("MOVEMENT", events[1].resolutionStage)
        assertEquals(5, roller.position)
        assertEquals(roller.id, state.currentTurnPlayerId)
        org.junit.Assert.assertFalse(roller.tripped)
        org.junit.Assert.assertFalse(resolution.isCompleted)

        acknowledgements[1].complete(Unit)
        yield()
        assertEquals(3, events.size)
        assertEquals("LANDING_EFFECT", events[2].resolutionStage)
        org.junit.Assert.assertTrue(roller.tripped)
        assertEquals(roller.id, state.currentTurnPlayerId)
        org.junit.Assert.assertFalse(resolution.isCompleted)

        acknowledgements[2].complete(Unit)
        resolution.await()
        org.junit.Assert.assertTrue(resolution.isCompleted)
        assertEquals(other.id, state.currentTurnPlayerId)
    }

    @Test
    fun inchwormReactionFollowsTheVisibleRollAndPrecedesTheRollerMove() = runBlocking {
        val roller = racer("roller", "legs", 0)
        val inchworm = racer("inchworm", "inchworm", 10)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = roller.id,
            players = mutableListOf(roller, inchworm)
        )
        val events = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = { events += it },
            onLogEvent = {},
            rollDie = { 1 }
        )

        engine.handleRoll(roller.id)

        assertEquals("ROLL_RESULT", events[0].resolutionStage)
        assertEquals(1, events[0].dieValue)
        val reactionIndex = events.indexOfFirst {
            it.resolutionStage == "POWER_REACTION" && it.headline.contains("Inchworm")
        }
        val inchwormMoveIndex = events.indexOfFirst { event ->
            event.movements.any { it.playerId == inchworm.id && it.cause == "INCHWORM" }
        }
        org.junit.Assert.assertTrue(reactionIndex > 0)
        org.junit.Assert.assertTrue(inchwormMoveIndex > reactionIndex)
        assertEquals(11, inchworm.position)
        assertEquals(0, roller.position)
        org.junit.Assert.assertTrue(
            events.none { event -> event.movements.any { it.playerId == roller.id && it.cause == "DICE" } }
        )
    }

    @Test
    fun scoocherReactionIsPresentedBeforeItsMovementAndTheTriggeringMove() = runBlocking {
        val roller = racer("roller", "hare", 0)
        val scoocher = racer("scoocher", "scoocher", 10)
        val other = racer("other", "legs", 20)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = roller.id,
            players = mutableListOf(roller, scoocher, other)
        )
        val events = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = { events += it },
            onLogEvent = {},
            rollDie = { 2 }
        )

        engine.handleRoll(roller.id)

        val rollIndex = events.indexOfFirst { it.resolutionStage == "ROLL_RESULT" }
        val hareReactionIndex = events.indexOfFirst {
            it.resolutionStage == "POWER_REACTION" && it.headline.contains("Hare")
        }
        val scoocherMoveIndex = events.indexOfFirst { event ->
            event.movements.any { it.playerId == scoocher.id && it.cause == "SCOOCH" }
        }
        val rollerMoveIndex = events.indexOfFirst { event ->
            event.movements.any { it.playerId == roller.id && it.cause == "DICE" }
        }

        org.junit.Assert.assertTrue(rollIndex >= 0)
        org.junit.Assert.assertTrue(hareReactionIndex > rollIndex)
        org.junit.Assert.assertTrue(scoocherMoveIndex > hareReactionIndex)
        org.junit.Assert.assertTrue(rollerMoveIndex > scoocherMoveIndex)
        assertEquals(11, scoocher.position)
        assertEquals(4, roller.position)
    }

    @Test
    fun finisherIsScoredOnlyAfterMovementAckAndFinalizationHasItsOwnStep() = runBlocking {
        val finisher = racer("finisher", "legs", 29)
        val other = racer("other", "hare", 0)
        val state = ServerGameState(
            phase = "RACING",
            currentTurnIndex = 0,
            currentTurnPlayerId = finisher.id,
            players = mutableListOf(finisher, other)
        )
        val events = mutableListOf<com.magicalathlete.p2p.model.BoardAnimationEvent>()
        val acknowledgements = List(3) { CompletableDeferred<Unit>() }
        val engine = PowerEngine(
            state = state,
            onBroadcastState = {},
            onBroadcastAnimation = { event ->
                events += event
                acknowledgements.getOrNull(events.lastIndex)?.await()
            },
            onLogEvent = {},
            rollDie = { 1 }
        )

        val resolution = async { engine.handleRoll(finisher.id) }
        yield()
        assertEquals(1, events.size)
        assertEquals("ROLL_RESULT", events[0].resolutionStage)
        assertEquals(29, finisher.position)
        assertEquals("RACING", state.phase)
        assertEquals(0, finisher.points)

        acknowledgements[0].complete(Unit)
        yield()
        assertEquals(2, events.size)
        assertEquals("MOVEMENT", events[1].resolutionStage)
        assertEquals(30, finisher.position)
        assertEquals("RACING", state.phase)
        assertEquals(0, finisher.points)
        org.junit.Assert.assertFalse(resolution.isCompleted)

        acknowledgements[1].complete(Unit)
        yield()
        assertEquals(3, events.size)
        assertEquals("TURN_FINALIZATION", events[2].resolutionStage)
        assertEquals("FINISHED", state.phase)
        assertEquals(3, finisher.points)
        org.junit.Assert.assertFalse(resolution.isCompleted)

        acknowledgements[2].complete(Unit)
        resolution.await()
        org.junit.Assert.assertTrue(resolution.isCompleted)
    }

}
