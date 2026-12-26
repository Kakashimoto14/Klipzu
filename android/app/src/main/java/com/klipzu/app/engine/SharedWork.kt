package com.klipzu.app.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Work that several may be waiting for at once and that is done only once for all of them. It goes on when whoever
 * asked stops waiting, because the answer is kept for later; unless nobody who asked wants that.
 */
class SharedWork<K : Any, V>(private val scope: CoroutineScope) {
    private class Running<V>(val work: Deferred<V>) { var waiting = 0; var keep = false }

    private val running = HashMap<K, Running<V>>()

    /** The answer for [key]. With [keep] off, the work stops when you stop waiting and nobody else needs it. */
    suspend fun get(key: K, keep: Boolean = true, work: suspend () -> V): V {
        val r = synchronized(running) {
            val existing = running[key]
            val chosen = if (existing == null || existing.work.isCompleted) {
                Running(scope.async(start = CoroutineStart.LAZY) { work() }).also { running[key] = it }
            } else {
                existing
            }
            chosen.also { it.waiting++; it.keep = it.keep || keep }
        }
        r.work.invokeOnCompletion { synchronized(running) { if (running[key] === r) running.remove(key) } }
        try {
            return r.work.await()
        } finally {
            val unwanted = synchronized(running) {
                (--r.waiting == 0 && !r.keep && !r.work.isCompleted).also { if (it && running[key] === r) running.remove(key) }
            }
            if (unwanted) r.work.cancel()
        }
    }
}
