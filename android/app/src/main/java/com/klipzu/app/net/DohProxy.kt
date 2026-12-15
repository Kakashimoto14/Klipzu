package com.klipzu.app.net

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A tiny proxy on 127.0.0.1 for Klipzu's built-in browser. It looks every site name up over
 * HTTPS (Cloudflare, then Google), so internet-provider DNS blocks don't apply. HTTPS stays
 * end to end: for CONNECT it only pipes the encrypted bytes.
 */
object DohProxy {
    private const val TAG = "KlipzuProxy"
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val cache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).build()

    /** Starts the proxy if needed and returns its port. */
    @Synchronized
    fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = s
        thread(name = "klipzu-proxy", isDaemon = true) {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { handle(client) }.onFailure { runCatching { client.close() } } }
            }
        }
        return s.localPort
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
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
            val host = target.substringBeforeLast(":")
            val port = target.substringAfterLast(":").toIntOrNull() ?: 443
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
        for (address in resolve(host)) {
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
        fun copy(from: InputStream, to: OutputStream, then: () -> Unit) = pool.execute {
            try {
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = from.read(buf)
                    if (n < 0) break
                    to.write(buf, 0, n)
                    to.flush()
                }
            } catch (_: Exception) {
            } finally {
                then()
            }
        }
        val closeBoth = { runCatching { client.close() }; runCatching { upstream.close() }; Unit }
        copy(clientIn, upstream.getOutputStream(), closeBoth)
        copy(upstream.getInputStream(), client.getOutputStream(), closeBoth)
    }

    /** DNS over HTTPS first (gets around provider blocks), then the phone's normal lookup. */
    fun resolve(host: String): List<InetAddress> {
        if (host.all { it.isDigit() || it == '.' } || host.contains(':')) {
            return runCatching { listOf(InetAddress.getByName(host)) }.getOrDefault(emptyList())
        }
        cache[host]?.let { (until, list) -> if (until > System.currentTimeMillis()) return list }
        val viaDoh = doh(host)
        val list = viaDoh.ifEmpty { runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList()) }
        if (list.isNotEmpty()) cache[host] = System.currentTimeMillis() + 5 * 60_000 to list
        return list
    }

    private fun doh(host: String): List<InetAddress> {
        val servers = listOf(
            "https://1.1.1.1/dns-query?name=$host&type=A" to true,
            "https://8.8.8.8/resolve?name=$host&type=A" to false,
        )
        for ((url, accept) in servers) {
            try {
                val req = Request.Builder().url(url).apply { if (accept) header("accept", "application/dns-json") }.build()
                val body = http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: continue
                val answers = json.parseToJsonElement(body).jsonObject["Answer"]?.jsonArray ?: return emptyList()
                return answers.mapNotNull { a ->
                    val o = a.jsonObject
                    if (o["type"]?.jsonPrimitive?.intOrNull != 1) return@mapNotNull null
                    runCatching { InetAddress.getByName(o["data"]!!.jsonPrimitive.content) }.getOrNull()
                }
            } catch (_: Exception) {
                continue
            }
        }
        return emptyList()
    }
}
