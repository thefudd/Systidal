package com.pulseline.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ReplyMatcherTest {
    private val battery = OpKey(OpKind.READ, Protocol.BATTERY_LEVEL)
    private val pending = OpKey(OpKind.READ, Protocol.PENDING)

    @Test fun `a late reply is not taken for the next request's answer`() = runBlocking {
        val m = ReplyMatcher()
        assertEquals(OpResult.TIMED_OUT, m.request(battery, 20.milliseconds) { true }.status)
        val r = m.request(pending, 5.seconds) {
            m.reply(battery, OpResult(0, byteArrayOf(99)))
            m.reply(pending, OpResult(0, byteArrayOf(4)))
            true
        }
        assertArrayEquals(byteArrayOf(4), r.value)
    }

    @Test fun `a reply of another kind for the same channel is ignored`() = runBlocking {
        val m = ReplyMatcher()
        val r = m.request(battery, 20.milliseconds) {
            m.reply(OpKey(OpKind.SUBSCRIBE, Protocol.BATTERY_LEVEL), OpResult(0))
            m.reply(OpKey(OpKind.MTU), OpResult(0))
            true
        }
        assertEquals(OpResult.TIMED_OUT, r.status)
    }

    @Test fun `the connection is stuck until the missing reply comes or it is reset`() = runBlocking {
        val m = ReplyMatcher()
        m.request(battery, 20.milliseconds) { true }
        assertTrue(m.stuck)
        m.reply(battery, OpResult(0))
        assertFalse(m.stuck)

        m.request(battery, 20.milliseconds) { true }
        m.reset()
        assertFalse(m.stuck)
    }

    @Test fun `an unanswered MTU request or a refused request doesn't count as stuck`() = runBlocking {
        val m = ReplyMatcher()
        m.request(OpKey(OpKind.MTU), 20.milliseconds) { true }
        assertEquals(OpResult.NOT_STARTED, m.request(battery, 5.seconds) { false }.status)
        assertFalse(m.stuck)
    }

    @Test fun `a disconnect ends the wait at once`() = runBlocking {
        val m = ReplyMatcher()
        val r = async(start = CoroutineStart.UNDISPATCHED) { m.request(battery, 60.seconds) { true } }
        m.reset()
        assertEquals(OpResult.DISCONNECTED, withTimeout(5.seconds) { r.await() }.status)
        assertFalse(m.stuck)
    }

    @Test fun `cancelling waits briefly for the reply so the clean-up can run`() = runBlocking {
        val m = ReplyMatcher(cancelGrace = 5.seconds)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { m.request(battery, 60.seconds) { true } }
        job.cancel()
        launch { m.reply(battery, OpResult(0)) }
        withTimeout(4.seconds) { job.join() }
        assertTrue(job.isCancelled)
        assertFalse(m.stuck)
    }

    @Test fun `cancelling with no reply marks the connection stuck`() = runBlocking {
        val m = ReplyMatcher(cancelGrace = 20.milliseconds)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { m.request(battery, 60.seconds) { true } }
        job.cancelAndJoin()
        assertTrue(m.stuck)
    }
}

class NotificationChannelsTest {
    private val uuid = Protocol.WAVEFORM

    @Test fun `a disconnect ends a wait at once`() = runBlocking {
        val n = NotificationChannels()
        val ch = n.listen(uuid)
        val ended = CompletableDeferred<ByteArray?>()
        launch(start = CoroutineStart.UNDISPATCHED) { ended.complete(ch.nextOrNull()) }
        n.closeAll()
        assertNull(withTimeout(5.seconds) { ended.await() })
    }

    @Test fun `what arrived before the disconnect is still received`() = runBlocking {
        val n = NotificationChannels()
        val ch = n.listen(uuid)
        n.dispatch(uuid, byteArrayOf(7))
        n.closeAll()
        n.dispatch(uuid, byteArrayOf(8))
        assertArrayEquals(byteArrayOf(7), ch.nextOrNull())
        assertNull(ch.nextOrNull())
    }

    @Test fun `listening works again after reconnecting`() = runBlocking {
        val n = NotificationChannels()
        n.listen(uuid)
        n.closeAll()
        val ch = n.listen(uuid)
        n.dispatch(uuid, byteArrayOf(9))
        assertArrayEquals(byteArrayOf(9), ch.nextOrNull())
    }
}
