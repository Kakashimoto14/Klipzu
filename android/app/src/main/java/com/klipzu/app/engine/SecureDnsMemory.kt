package com.klipzu.app.engine

import java.io.File

/**
 * Remembers which sites need secure DNS for every lookup. That mode turns Turbo off, so one bad
 * connection must not decide it for good: the first time only counts for [TRIAL_MS]. If the site
 * needs help again after that, it is most likely really blocked and is remembered for [KEEP_MS].
 */
class SecureDnsMemory(private val file: File?, private val now: () -> Long = System::currentTimeMillis) {
    private val until = LinkedHashMap<String, Long>()

    init {
        runCatching {
            file?.takeIf { it.exists() }?.readLines()?.forEach { line ->
                val (site, end) = line.trim().split("\t").let { it[0] to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
                // Klipzu 1.5.0 and older saved names without an end: those sites get a new chance now.
                if (site.isNotEmpty() && (end == 0L || now() - end < FORGET_MS)) until[site] = end
            }
        }
    }

    @Synchronized fun needsIt(site: String): Boolean = (until[site] ?: 0L) > now()

    /** Normal lookups just failed for [site] and secure DNS worked. */
    @Synchronized fun remember(site: String) {
        if (needsIt(site)) return
        until[site] = now() + if (site in until) KEEP_MS else TRIAL_MS
        runCatching { file?.writeText(until.entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
    }

    companion object {
        const val TRIAL_MS = 30 * 60_000L
        const val KEEP_MS = 7 * 24 * 3600_000L
        private const val FORGET_MS = 30 * 24 * 3600_000L
    }
}
