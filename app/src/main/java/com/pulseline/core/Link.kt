package com.pulseline.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class OpKind { MTU, DISCOVER, READ, WRITE, SUBSCRIBE }

/** Identifies a Bluetooth request, so that only its own reply can complete it. */
data class OpKey(val kind: OpKind, val uuid: UUID? = null)

class OpResult(val status: Int, val value: ByteArray? = null) {
    val ok: Boolean get() = status == 0

    companion object {
        const val DISCONNECTED = -1
        const val NOT_STARTED = -2
        const val TIMED_OUT = -3
    }
}

/**
 * Pairs each Bluetooth request with its own reply. A reply that arrives after its request timed
 * out is dropped instead of being taken for the answer to a later request. The caller makes sure
 * only one request runs at a time; replies may come from any thread.
 */
class ReplyMatcher(private val cancelGrace: Duration = 2.seconds) {
    private class Waiting(val key: OpKey) {
        val reply = CompletableDeferred<OpResult>()
    }

    private var current: Waiting? = null
    private var unanswered: OpKey? = null

    /**
     * True while a request that was given up on still has no reply. Android refuses further
     * requests until it comes, so the connection should be reopened before it is used again.
     */
    val stuck: Boolean @Synchronized get() = unanswered != null

    /** Runs [start], which returns false if the request was refused, and waits for its reply. */
    suspend fun request(key: OpKey, timeout: Duration, start: () -> Boolean): OpResult {
        val w = Waiting(key)
        synchronized(this) { current = w }
        try {
            if (!start()) return OpResult(OpResult.NOT_STARTED)
            val r = try {
                withTimeoutOrNull(timeout) { w.reply.await() }
            } catch (e: CancellationException) {
                // Give the reply a moment, so the clean-up that follows a cancel isn't refused.
                withContext(NonCancellable) { withTimeoutOrNull(cancelGrace) { w.reply.await() } }
                giveUp(w)
                throw e
            }
            return r ?: giveUp(w)
        } finally {
            synchronized(this) { if (current === w) current = null }
        }
    }

    @Synchronized
    private fun giveUp(w: Waiting): OpResult {
        if (current === w && !w.reply.isCompleted) {
            current = null
            // Some devices never answer an MTU request and work fine without it.
            if (w.key.kind != OpKind.MTU) unanswered = w.key
        }
        return OpResult(OpResult.TIMED_OUT)
    }

    @Synchronized
    fun reply(key: OpKey, result: OpResult) {
        if (unanswered == key) unanswered = null
        current?.takeIf { it.key == key }?.reply?.complete(result)
    }

    /** Ends any wait as disconnected and starts afresh. */
    @Synchronized
    fun reset() {
        unanswered = null
        current?.reply?.complete(OpResult(OpResult.DISCONNECTED))
        current = null
    }
}

/**
 * Hands each notification to whoever is listening for it. The channels close when the connection
 * ends, so a wait stops at once; anything that arrived before then can still be received.
 */
class NotificationChannels {
    private val listeners = ConcurrentHashMap<UUID, CopyOnWriteArrayList<Channel<ByteArray>>>()

    fun listen(uuid: UUID): Channel<ByteArray> {
        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        listeners.getOrPut(uuid) { CopyOnWriteArrayList() }.add(ch)
        return ch
    }

    fun dispatch(uuid: UUID, value: ByteArray) {
        listeners[uuid]?.forEach { it.trySend(value) }
    }

    fun stop(uuid: UUID, ch: Channel<ByteArray>) {
        listeners[uuid]?.remove(ch)
        ch.close()
    }

    fun closeAll() {
        listeners.values.forEach { list -> list.forEach { it.close() }; list.clear() }
    }
}

/** The next notification, or null once the connection has ended and everything received is read. */
suspend fun Channel<ByteArray>.nextOrNull(): ByteArray? = receiveCatching().getOrNull()
