package com.klipzu.app.net

import com.klipzu.app.dj.DjStreamCache
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

class NetClientTest {
    @Test
    fun ipv4FirstDnsSortsIpv4AheadOfIpv6() {
        val v6 = InetAddress.getByName("2606:4700:4700::1111")
        val v4 = InetAddress.getByName("1.1.1.1")
        val stub = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(v6, v4)
        }
        val resolved = NetClient.ipv4FirstDns(stub).lookup("example.com")
        assertTrue(resolved.first() is Inet4Address)
        assertTrue(resolved.last() is Inet6Address)
    }

    @Test
    fun ipv4FirstDnsKeepsIpv6OnlyResults() {
        val v6 = InetAddress.getByName("2606:4700:4700::1111")
        val stub = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(v6)
        }
        val resolved = NetClient.ipv4FirstDns(stub).lookup("ipv6only.example")
        assertEquals(listOf(v6), resolved)
    }

    @Test
    fun djStreamCachePinsAndUnpinsKeys() {
        val key = DjStreamCache.cacheKey("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals(32, key.length)
        assertFalse(DjStreamCache.isPinned(key))
        DjStreamCache.pin(key)
        assertTrue(DjStreamCache.isPinned(key))
        DjStreamCache.unpin(key)
        assertFalse(DjStreamCache.isPinned(key))
    }
}
