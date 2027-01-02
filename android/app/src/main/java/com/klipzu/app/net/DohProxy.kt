package com.klipzu.app.net

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A tiny proxy on 127.0.0.1 for Klipzu's built-in browser. It looks every site name up over
 * HTTPS (Cloudflare, then Google), so internet-provider DNS blocks don't apply. HTTPS stays
 * end to end: for CONNECT it only pipes the encrypted bytes.
 */
object DohProxy {
    private const val TAG = "KlipzuProxy"
    private const val MAX_CACHE_ENTRIES = 256
    private val ALLOWED_PORTS = setOf(80, 443)
    private val HOSTNAME_RE = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")

    private var server: ServerSocket? = null
    private val threadSeq = AtomicInteger(1)
    private val pool = ThreadPoolExecutor(
        8,
        64,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        ThreadFactory { r -> Thread(r, "klipzu-proxy-${threadSeq.getAndIncrement()}").apply { isDaemon = true } },
    ).apply { allowCoreThreadTimeOut(true) }

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, Pair<Long, List<InetAddress>>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<InetAddress>>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val http by lazy {
        OkHttpClient.Builder()
            .connectionPool(NetClient.connectionPool)
            .dispatcher(NetClient.dispatcher)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    /** OkHttp Dns that uses system DNS first and falls back to DoH on failure or sinkhole answers. */
    val fallbackDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val sys = try {
                Dns.SYSTEM.lookup(hostname).filterNot { it.isAnyLocalAddress || it.isLoopbackAddress }
            } catch (_: UnknownHostException) {
                emptyList()
            }
            if (sys.isNotEmpty()) return sys
            return resolve(hostname).ifEmpty { throw UnknownHostException(hostname) }
        }
    }

    /** Starts the proxy if needed and returns its port. */
    @Synchronized
    fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = s
        thread(name = "klipzu-proxy", isDaemon = true) {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                try {
                    pool.execute { runCatching { handle(client) }.onFailure { runCatching { client.close() } } }
                } catch (_: RejectedExecutionException) {
                    runCatching { client.close() }
                }
            }
        }
        return s.localPort
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    internal fun isAllowedPort(port: Int): Boolean = port in ALLOWED_PORTS

    internal fun isValidHostname(host: String): Boolean {
        val h = host.trim().trimEnd('.')
        return h.length in 1..253 && HOSTNAME_RE.matches(h)
    }

    /** Blocks loopback, private, link-local, multicast, CGNAT, ULA, and reserved ranges against SSRF. */
    internal fun isBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        val b = addr.address
        if (b.size == 4) {
            return isBlockedIpv4(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF)
        }
        if (b.size == 16) {
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            // Unique Local Address fc00::/7
            if ((b0 and 0xFE) == 0xFC) return true
            // Link-local fe80::/10
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
            // Multicast ff00::/8
            if (b0 == 0xFF) return true
            // IPv4-mapped IPv6 ::ffff:a.b.c.d
            val isMapped = (0 until 10).all { b[it] == 0.toByte() } &&
                b[10] == 0xFF.toByte() && b[11] == 0xFF.toByte()
            if (isMapped) {
                return isBlockedIpv4(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF)
            }
        }
        return false
    }

    private fun isBlockedIpv4(b0: Int, b1: Int, b2: Int): Boolean = when {
        b0 == 0 -> true // 0.0.0.0/8
        b0 == 10 -> true // 10.0.0.0/8
        b0 == 100 && b1 in 64..127 -> true // 100.64.0.0/10 CGNAT
        b0 == 127 -> true // 127.0.0.0/8 loopback
        b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 link-local
        b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12 private
        b0 == 192 && b1 == 168 -> true // 192.168.0.0/16 private
        b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2) -> true // IETF / TEST-NET-1
        b0 == 198 && (b1 == 18 || b1 == 19) -> true // benchmark
        b0 >= 224 -> true // multicast / reserved / broadcast
        else -> false
    }

    private fun handle(client: Socket) {
        client.soTimeout = 60_000
        val input = BufferedInputStream(client.getInputStream())
        val head = readHead(input) ?: return client.close()
        val firstLine = head.lineSequence().first()
        val parts = firstLine.split(" ")
        if (parts.size < 3) return client.close()
        val (method, target) = parts[0] to parts[1]
        if (method.equals("CONNECT", true)) {
            val host = target.substringBeforeLast(":").trim('[', ']')
            val port = target.substringAfterLast(":").toIntOrNull() ?: 443
            if (!isAllowedPort(port)) {
                client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\n\r\n".toByteArray())
                return client.close()
            }
            val upstream = connect(host, port) ?: run {
                client.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
                return client.close()
            }
            client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            client.getOutputStream().flush()
            pipe(input, client, upstream)
        } else {
            // Plain http://host/path: rewrite to a normal request and forward it.
            val uri = runCatching { URI(target) }.getOrNull() ?: return client.close()
            val host = uri.host ?: return client.close()
            val port = if (uri.port > 0) uri.port else 80
            if (!isAllowedPort(port)) {
                client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\n\r\n".toByteArray())
                return client.close()
            }
            val upstream = connect(host, port) ?: return client.close()
            val path = (uri.rawPath?.ifEmpty { "/" } ?: "/") + (uri.rawQuery?.let { "?$it" } ?: "")
            val rest = head.substringAfter("\r\n")
                .lineSequence().filterNot { it.startsWith("Proxy-Connection:", true) }.joinToString("\r\n")
            upstream.getOutputStream().write("$method $path ${parts[2]}\r\n$rest".toByteArray())
            upstream.getOutputStream().flush()
            pipe(input, client, upstream)
        }
    }

    /** Reads up to the blank line that ends the request head. */
    private fun readHead(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 64 * 1024) {
            val b = input.read()
            if (b < 0) return null
            sb.append(b.toChar())
            if (sb.endsWith("\r\n\r\n")) return sb.toString()
        }
        return null
    }

    private fun connect(host: String, port: Int): Socket? {
        if (!isAllowedPort(port)) return null
        val allowed = resolve(host).filterNot(::isBlockedAddress)
        if (allowed.isEmpty()) {
            Log.w(TAG, "refused blocked/unresolved host $host:$port")
            return null
        }
        for (address in allowed) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(address, port), 10_000)
                socket.soTimeout = 60_000
                return socket
            } catch (_: Exception) {
                runCatching { socket.close() }
            }
        }
        Log.w(TAG, "couldn't connect to $host:$port")
        return null
    }

    private fun pipe(clientIn: InputStream, client: Socket, upstream: Socket) {
        val remaining = AtomicInteger(2)
        val closeBoth = {
            runCatching { client.close() }
            runCatching { upstream.close() }
            Unit
        }
        fun pump(from: InputStream, to: OutputStream, toSocket: Socket) {
            var failed = false
            try {
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = from.read(buf)
                    if (n < 0) break
                    to.write(buf, 0, n)
                    to.flush()
                }
            } catch (_: Exception) {
                failed = true
            } finally {
                if (failed) {
                    closeBoth()
                } else {
                    runCatching { toSocket.shutdownOutput() }
                    if (remaining.decrementAndGet() <= 0) closeBoth()
                }
            }
        }
        try {
            pool.execute { pump(clientIn, upstream.getOutputStream(), upstream) }
        } catch (_: RejectedExecutionException) {
            closeBoth()
            return
        }
        pump(upstream.getInputStream(), client.getOutputStream(), client)
    }

    /** DNS over HTTPS first (gets around provider blocks), then the phone's normal lookup. */
    fun resolve(host: String): List<InetAddress> {
        val clean = host.trim().trim('[', ']')
        if (clean.isEmpty()) return emptyList()
        if (clean.all { it.isDigit() || it == '.' } || clean.contains(':')) {
            return runCatching { listOf(InetAddress.getByName(clean)) }.getOrDefault(emptyList())
        }
        if (!isValidHostname(clean)) return emptyList()
        val key = clean.trimEnd('.').lowercase()
        synchronized(cacheLock) {
            cache[key]?.let { (until, list) -> if (until > System.currentTimeMillis()) return list }
        }
        val viaDoh = doh(key)
        val list = viaDoh.ifEmpty { runCatching { InetAddress.getAllByName(key).toList() }.getOrDefault(emptyList()) }
        if (list.isNotEmpty()) {
            synchronized(cacheLock) {
                cache[key] = (System.currentTimeMillis() + 5 * 60_000L) to list
            }
        }
        return list
    }

    private fun doh(host: String): List<InetAddress> {
        val ipv4 = dohQuery(host, "A", 1)
        if (ipv4.isNotEmpty()) return ipv4
        return dohQuery(host, "AAAA", 28)
    }

    private fun dohQuery(host: String, type: String, wantType: Int): List<InetAddress> {
        val encoded = runCatching { URLEncoder.encode(host, "UTF-8") }.getOrNull() ?: return emptyList()
        val servers = listOf(
            "https://1.1.1.1/dns-query?name=$encoded&type=$type" to true,
            "https://8.8.8.8/resolve?name=$encoded&type=$type" to false,
        )
        for ((url, accept) in servers) {
            try {
                val req = Request.Builder().url(url).apply { if (accept) header("accept", "application/dns-json") }.build()
                val body = http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: continue
                val answers = json.parseToJsonElement(body).jsonObject["Answer"]?.jsonArray ?: continue
                val addrs = answers.mapNotNull { a ->
                    val o = a.jsonObject
                    if (o["type"]?.jsonPrimitive?.intOrNull != wantType) return@mapNotNull null
                    val data = o["data"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    runCatching { InetAddress.getByName(data) }.getOrNull()
                }
                if (addrs.isNotEmpty()) return addrs
            } catch (_: Exception) {
                continue
            }
        }
        return emptyList()
    }
}
