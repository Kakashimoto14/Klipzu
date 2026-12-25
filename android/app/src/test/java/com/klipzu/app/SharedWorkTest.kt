package com.klipzu.app

import com.klipzu.app.engine.SharedWork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedWorkTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val shared = SharedWork<String, Int>(scope)
    private val begun = CompletableDeferred<Unit>()
    private val stopped = CompletableDeferred<Unit>()
    private val answer = CompletableDeferred<Int>()
    private var times = 0

    private suspend fun work(): Int {
        times++; begun.complete(Unit)
        try { return answer.await() } catch (e: kotlinx.coroutines.CancellationException) { stopped.complete(Unit); throw e }
    }

    @After fun end() = scope.cancel()

    @Test fun stopsWhenNobodyWantsItAnyMore() = runBlocking {
        val one = async(Dispatchers.Default) { shared.get("a", keep = false, ::work) }
        withTimeout(5_000) { begun.await() }
        one.cancelAndJoin()
        withTimeout(5_000) { stopped.await() }
        answer.complete(1)
        assertEquals("a new question starts over", 1, shared.get("a", work = ::work))
        assertEquals(2, times)
    }

    @Test fun goesOnForTheOthersAndForLater() = runBlocking {
        val one = async(Dispatchers.Default) { shared.get("a", keep = false, ::work) }
        withTimeout(5_000) { begun.await() }
        val two = async(kotlinx.coroutines.Dispatchers.Unconfined) { shared.get("a", keep = true, ::work) }
        yield()
        one.cancelAndJoin(); two.cancelAndJoin()
        val three = async(kotlinx.coroutines.Dispatchers.Unconfined) { shared.get("a", keep = false, ::work) }
        answer.complete(7)
        assertEquals(7, three.await())
        assertEquals(1, times)
    }
}
