package com.klipzu.app.data

import com.klipzu.app.engine.ErrorKind

/**
 * The download queue's rules, kept free of Android so they're unit tested:
 * which moves between states are allowed, what happens after a restart, retries and duplicates.
 */
object Queue {
    /** Allowed state changes. Anything else is a bug and is ignored by [canMove]. */
    private val moves: Map<Status, Set<Status>> = mapOf(
        Status.QUEUED to setOf(Status.PREPARING, Status.RUNNING, Status.PAUSED, Status.CANCELLED, Status.FAILED),
        Status.PREPARING to setOf(Status.RUNNING, Status.QUEUED, Status.PAUSED, Status.CANCELLED, Status.FAILED, Status.DONE),
        Status.RUNNING to setOf(Status.DONE, Status.FAILED, Status.CANCELLED, Status.PAUSED, Status.QUEUED),
        Status.PAUSED to setOf(Status.QUEUED, Status.CANCELLED),
        Status.FAILED to setOf(Status.QUEUED),
        Status.CANCELLED to setOf(Status.QUEUED),
        Status.DONE to setOf(Status.QUEUED),
    )

    fun canMove(from: Status, to: Status): Boolean = from == to || to in moves[from].orEmpty()

    /** Transient errors are retried on their own this many times, waiting longer each time. */
    const val MAX_AUTO_RETRIES = 3

    fun retryDelayMs(attempt: Int): Long = when (attempt) {
        0 -> 4_000L
        1 -> 12_000L
        2 -> 30_000L
        else -> 60_000L
    }

    fun shouldAutoRetry(kind: ErrorKind, attempts: Int): Boolean =
        attempts < MAX_AUTO_RETRIES && kind in setOf(ErrorKind.NETWORK, ErrorKind.RATE_LIMIT, ErrorKind.SERVER, ErrorKind.EXPIRED_URL)

    /**
     * After the app was closed or killed: anything that was running goes back in the queue (its
     * partial file is kept, so it resumes), queued and paused items stay as they were.
     */
    fun recoverAfterRestart(items: List<DownloadItem>): List<DownloadItem> = items.map {
        when (it.status) {
            Status.RUNNING, Status.PREPARING -> it.copy(
                status = Status.QUEUED, stage = "", speedBps = 0, etaSec = -1,
                notice = "Resumed after Klipzu was closed.",
            )
            else -> it
        }
    }

    fun dedupeKey(url: String, kind: String, formatId: String?, saveAs: String, playlistIndex: Int?, photos: Int): String =
        listOf(url.trim().trimEnd('/'), kind, formatId.orEmpty(), saveAs, playlistIndex?.toString().orEmpty(), photos.toString()).joinToString("|")

    /** "Wi-Fi only" is on and this is mobile data (or no network): nothing may download. */
    fun mustHold(wifiOnly: Boolean, unmetered: Boolean): Boolean = wifiOnly && !unmetered

    /** An item still to do with the same link and choice, if there is one. */
    fun findDuplicate(items: List<DownloadItem>, candidate: DownloadItem): DownloadItem? =
        items.firstOrNull { it.isPending && it.id != candidate.id && it.dedupeKey == candidate.dedupeKey }

    /**
     * Which queued items to start now, oldest first, so at most [limit] run at once.
     * [canRun] says whether an item may start (network and storage rules).
     */
    fun nextToStart(items: List<DownloadItem>, running: Set<String>, limit: Int, canRun: (DownloadItem) -> Boolean): List<DownloadItem> {
        val free = limit.coerceAtLeast(1) - running.size
        if (free <= 0) return emptyList()
        return items.asSequence()
            .filter { it.status == Status.QUEUED && it.id !in running && canRun(it) }
            .sortedBy { it.createdAt }
            .take(free)
            .toList()
    }

    /** A finished download is only DONE if every saved file is really there. */
    fun verifyOutputs(sizes: List<Long>): Boolean = sizes.isNotEmpty() && sizes.all { it > 0 }
}
