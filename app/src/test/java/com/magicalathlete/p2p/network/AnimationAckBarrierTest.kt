package com.magicalathlete.p2p.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationAckBarrierTest {

    @Test
    fun waitsForEveryRecipientAndIgnoresInvalidOrDuplicateAcks() = runBlocking {
        val barrier = AnimationAckBarrier(timeoutMillis = 2_000)
        val dispatched = mutableListOf<String>()
        val allDispatched = CompletableDeferred<Unit>()

        val resolution = async {
            barrier.awaitAcknowledgements(41L, setOf("client-a", "client-b")) { clientId ->
                dispatched += clientId
                if (dispatched.size == 2) allDispatched.complete(Unit)
            }
        }

        allDispatched.await()
        yield()
        assertEquals(listOf("client-a", "client-b"), dispatched)
        assertFalse(resolution.isCompleted)
        assertFalse(barrier.acknowledge("client-a", 40L))
        assertFalse(barrier.acknowledge("unknown-client", 41L))

        assertTrue(barrier.acknowledge("client-a", 41L))
        assertFalse(barrier.acknowledge("client-a", 41L))
        assertFalse(resolution.isCompleted)

        assertTrue(barrier.acknowledge("client-b", 41L))
        resolution.await()
        assertTrue(resolution.isCompleted)
    }

    @Test
    fun disconnectingAnUnacknowledgedClientAbortsTheBarrier() = runBlocking {
        supervisorScope {
            val barrier = AnimationAckBarrier(timeoutMillis = 2_000)
            val resolution = async {
                barrier.awaitAcknowledgements(7L, setOf("connected", "departing")) { }
            }

            yield()
            barrier.onClientDisconnected("departing")

            val failure = runCatching { resolution.await() }.exceptionOrNull()
            assertTrue(failure is AnimationClientDisconnectedException)
            assertFalse(barrier.acknowledge("connected", 7L))
        }
    }

    @Test
    fun timeoutFailsInsteadOfReleasingTheNextStep() = runBlocking {
        val barrier = AnimationAckBarrier(timeoutMillis = 20)
        val failure = runCatching {
            barrier.awaitAcknowledgements(99L, setOf("silent-client")) { }
        }.exceptionOrNull()

        assertTrue(failure is AnimationAckTimeoutException)
        assertFalse(barrier.acknowledge("silent-client", 99L))
    }
}
