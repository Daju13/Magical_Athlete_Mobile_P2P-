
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

        engine.handleAction(cheerleader.id, "CHEER_YES")

        assertEquals(10, last.position) // +2 reaches house 7, whose arrow advances 3.
        assertEquals(12, cheerleader.position) // +1 reaches house 11, whose arrow advances 1.
    }

    @Test
    fun sisyphusReturnsToStartAndLosesOnePointOnSix() {
        val state = runTurn("sisyphus", listOf(6), initialPosition = 8, initialPoints = 4)