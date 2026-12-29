package com.magicalathlete.p2p.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * A single in-flight visual step. The engine awaits this barrier before it can
 * execute the next rule/reaction, so a queue can never run ahead of the UI.
 */
internal class AnimationAckBarrier(
    private val timeoutMillis: Long = 30_000L
) {
    private data class PendingAnimation(
        val seqId: Long,
        val pendingClients: MutableSet<String>,
        val completion: CompletableDeferred<Unit> = CompletableDeferred()
    )

    private val lock = Any()
    private var active: PendingAnimation? = null

    suspend fun awaitAcknowledgements(
        seqId: Long,
        recipients: Set<String>,
        send: suspend (clientId: String) -> Unit
    ) {
        val pending = PendingAnimation(seqId, recipients.toMutableSet())
        synchronized(lock) {
            check(active == null) {
                "Animation $seqId was dispatched while animation ${active?.seqId} is still active."
            }
            active = pending
        }

        try {
            withTimeout(timeoutMillis) {
                recipients.forEach { clientId ->
                    send(clientId)
                }
                if (recipients.isEmpty()) pending.completion.complete(Unit)
                pending.completion.await()
            }
        } catch (timeout: TimeoutCancellationException) {
            throw AnimationAckTimeoutException(seqId, timeout)
        } finally {
            synchronized(lock) {
                if (active === pending) active = null
            }
        }
    }

    /**
     * Returns false for an unknown sequence, a non-recipient or a duplicate ACK.
     */
    fun acknowledge(clientId: String, seqId: Long): Boolean = synchronized(lock) {
        val pending = active ?: return@synchronized false
        if (pending.seqId != seqId || !pending.pendingClients.remove(clientId)) {
            return@synchronized false
        }
        if (pending.pendingClients.isEmpty()) pending.completion.complete(Unit)
        true
    }

    /**
     * Disconnecting an expected peer aborts the resolution. It must not be
     * treated as an ACK, otherwise later steps could run on a partial client set.
     */
    fun onClientDisconnected(clientId: String) {
        synchronized(lock) {
            val pending = active ?: return
            if (clientId in pending.pendingClients) {
                pending.completion.completeExceptionally(
                    AnimationClientDisconnectedException(clientId, pending.seqId)
                )
            }
        }
    }

    fun cancelActive() {
        synchronized(lock) {
            active?.completion?.cancel()
        }
    }
}

internal class AnimationAckTimeoutException(
    val seqId: Long,
    cause: Throwable? = null
) : Exception("Timed out waiting for ACKs for animation $seqId.", cause)

internal class AnimationClientDisconnectedException(
    val clientId: String,
    val seqId: Long
) : Exception("Client $clientId disconnected before ACKing animation $seqId.")
