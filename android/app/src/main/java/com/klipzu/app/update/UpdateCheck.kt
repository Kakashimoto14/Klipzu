package com.klipzu.app.update

import java.io.File
import java.security.MessageDigest

/** The updater's checks, free of Android so they're unit tested. */
object UpdateCheck {
    /** "1.1.0" > "1.0.9"; "1.10.0" > "1.9.0"; anything after a "-" is ignored. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").substringBefore("-").split(".")
            .map { it.toIntOrNull() ?: 0 }.let { it + List((3 - it.size).coerceAtLeast(0)) { 0 } }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Index of the highest version in [versions]; the first one wins a tie. */
    fun newest(versions: List<String>): Int? =
        versions.indices.reduceOrNull { best, i -> if (isNewer(versions[i], versions[best])) i else best }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")

    /** GitHub's asset "digest" field: "sha256:<hex>". */
    fun digestField(value: String?): String? =
        value?.takeIf { it.startsWith("sha256:", true) }?.substringAfter(':')?.takeIf { HEX64.matches(it) }?.lowercase()

    /** The checksum for [fileName] in a `sha256sum` output ("<hex>  name" per line). */
    fun fromSums(text: String, fileName: String): String? = text.lines().firstNotNullOfOrNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        if (parts.size == 2 && parts[1].removePrefix("*") == fileName && HEX64.matches(parts[0])) parts[0].lowercase() else null
    }

    /**
     * The release file for this phone: the first of [abis] (best first, as Android lists them)
     * with an APK named exactly `…-<abi>.apk`, else a `…-universal.apk`. "x86" never picks "x86_64".
     */
    fun pickAsset(names: List<String>, abis: List<String>): String? {
        val apks = names.filter { it.endsWith(".apk") }
        return abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { it.endsWith("-$abi.apk") } }
            ?: apks.firstOrNull { it.endsWith("-universal.apk") }
    }

    /**
     * The checksum to hold the download to. Both sources must agree when both exist; a release
     * with neither is refused (Klipzu 1.1+ releases always ship SHA256SUMS.txt).
     */
    fun expectedChecksum(githubDigest: String?, fromSums: String?): String {
        if (githubDigest != null && fromSums != null && githubDigest != fromSums) {
            throw IllegalStateException("The release's checksums disagree, so Klipzu won't install it.")
        }
        return fromSums ?: githubDigest
            ?: throw IllegalStateException("This release has no checksum, so Klipzu won't install it.")
    }

    /** Same signer when the installed app's certificate is among the update's (a rotated key keeps its history). */
    fun sameSigner(installed: Set<String>, update: Set<String>): Boolean =
        installed.isNotEmpty() && update.isNotEmpty() && (installed.any { it in update })
}
