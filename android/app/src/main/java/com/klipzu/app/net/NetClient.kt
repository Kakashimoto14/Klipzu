package com.klipzu.app.net

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp hub for Klipzu: one connection pool, one dispatcher, and IPv4-first DNS with
 * DoH fallback so mobile carriers with flaky IPv6 never stall stream resolution or downloads.
 *
 * Callers that need custom timeouts, cookies, or redirect behavior derive via [newBuilder] so
 * sockets, TLS sessions, and thread pools are reused app-wide.
 */
object NetClient {
    /** Sorts IPv4 addresses ahead of IPv6 while preserving IPv6 fallback on IPv6-only networks. */
    fun ipv4FirstDns(delegate: Dns = DohProxy.fallbackDns): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = delegate.lookup(hostname)
            if (all.size <= 1) return all
            val v4 = ArrayList<InetAddress>(all.size)
            val v6 = ArrayList<InetAddress>(all.size)
            for (addr in all) {
                if (addr is Inet4Address) v4.add(addr) else v6.add(addr)
            }
            if (v4.isEmpty()) return all
            if (v6.isEmpty()) return v4
            v4.addAll(v6)
            return v4
        }
    }

    val dns: Dns = ipv4FirstDns(DohProxy.fallbackDns)

    val connectionPool: ConnectionPool = ConnectionPool(16, 5, TimeUnit.MINUTES)

    val dispatcher: Dispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 16
    }

    /** Shared base client with IPv4-first DoH-fallback DNS and sensible timeouts. */
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .dns(dns)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /** Derives a lightweight client sharing [connectionPool], [dispatcher], and [dns]. */
    fun newBuilder(): OkHttpClient.Builder = base.newBuilder()
}
