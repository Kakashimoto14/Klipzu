package com.klipzu.app

import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.Queue
import com.klipzu.app.data.Status
import com.klipzu.app.engine.ErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueTest {
    private fun item(id: String, status: Status = Status.QUEUED, created: Long = 0, url: String = "https://x.com/$id", kind: String = "VIDEO") =
        DownloadItem(id = id, url = url, title = id, kind = kind, status = status, createdAt = created)

    @Test fun allowedMoves() {
        assertTrue(Queue.canMove(Status.QUEUED, Status.RUNNING))
        assertTrue(Queue.canMove(Status.RUNNING, Status.PAUSED))
        assertTrue(Queue.canMove(Status.PAUSED, Status.QUEUED))
        assertTrue(Queue.canMove(Status.FAILED, Status.QUEUED))
        assertFalse(Queue.canMove(Status.DONE, Status.RUNNING))
        assertFalse(Queue.canMove(Status.CANCELLED, Status.DONE))
        assertFalse(Queue.canMove(Status.PAUSED, Status.DONE))
    }

    @Test fun restartRequeuesRunningOnly() {
        val out = Queue.recoverAfterRestart(listOf(item("a", Status.RUNNING), item("b", Status.PREPARING), item("c", Status.PAUSED), item("d", Status.DONE)))
        assertEquals(listOf(Status.QUEUED, Status.QUEUED, Status.PAUSED, Status.DONE), out.map { it.status })
        assertNotNull(out[0].notice)
        assertNull(out[2].notice)
    }

    @Test fun wifiOnlyHoldsDownloadsOnMobileData() {
        assertTrue(Queue.mustHold(wifiOnly = true, unmetered = false))
        assertFalse(Queue.mustHold(wifiOnly = true, unmetered = true))
        assertFalse(Queue.mustHold(wifiOnly = false, unmetered = false))
    }

    @Test fun startsOldestFirstWithinLimit() {
        val items = listOf(item("new", created = 30), item("old", created = 10), item("mid", created = 20), item("run", Status.RUNNING, 5))
        val next = Queue.nextToStart(items, running = setOf("run"), limit = 3) { true }
        assertEquals(listOf("old", "mid"), next.map { it.id })
        assertTrue(Queue.nextToStart(items, setOf("run", "x", "y"), 3) { true }.isEmpty())
        // Wi-Fi only (or similar): nothing may start.
        assertTrue(Queue.nextToStart(items, emptySet(), 3) { false }.isEmpty())
    }

    @Test fun limitBelowOneStillRunsOne() {
        assertEquals(1, Queue.nextToStart(listOf(item("a"), item("b")), emptySet(), 0) { true }.size)
    }

    @Test fun duplicatesOnlyAmongPending() {
        val pending = item("a", Status.QUEUED, url = "https://x.com/v/1")
        val done = item("b", Status.DONE, url = "https://x.com/v/2")
        assertNotNull(Queue.findDuplicate(listOf(pending), item("c", url = "https://x.com/v/1/")))
        assertNull(Queue.findDuplicate(listOf(done), item("c", url = "https://x.com/v/2")))
        assertNull(Queue.findDuplicate(listOf(pending), item("c", url = "https://x.com/v/1", kind = "AUDIO")))
    }

    @Test fun retriesOnlyNetworkLikeErrors() {
        assertTrue(Queue.shouldAutoRetry(ErrorKind.NETWORK, 0))
        assertTrue(Queue.shouldAutoRetry(ErrorKind.RATE_LIMIT, 1))
        assertTrue(Queue.shouldAutoRetry(ErrorKind.EXPIRED_URL, 0))
        assertFalse(Queue.shouldAutoRetry(ErrorKind.NETWORK, Queue.MAX_AUTO_RETRIES))
        assertFalse(Queue.shouldAutoRetry(ErrorKind.PRIVATE, 0))
        assertFalse(Queue.shouldAutoRetry(ErrorKind.DRM, 0))
        assertFalse(Queue.shouldAutoRetry(ErrorKind.INVALID_MEDIA, 0))
        assertFalse(Queue.shouldAutoRetry(ErrorKind.VERIFICATION_FAILED, 0))
        assertTrue(Queue.retryDelayMs(0) < Queue.retryDelayMs(1))
        assertTrue(Queue.retryDelayMs(1) < Queue.retryDelayMs(2))
        assertTrue(Queue.retryDelayMs(2) < Queue.retryDelayMs(5))
    }

    @Test fun outputsMustExistAndBeNonEmpty() {
        assertTrue(Queue.verifyOutputs(listOf(10, 20)))
        assertFalse(Queue.verifyOutputs(emptyList()))
        assertFalse(Queue.verifyOutputs(listOf(10, 0)))
    }
}
