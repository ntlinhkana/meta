package com.kana.meta

import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.platform.DpiRelayHandler
import com.kana.meta.platform.HttpClientRole
import com.kana.meta.platform.HttpProxyConfig
import com.kana.meta.platform.PlatformDpiRelay
import com.kana.meta.platform.PlatformHttpEngineFactory
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import com.kana.meta.platform.iosnet.meta_net_accept
import com.kana.meta.platform.iosnet.meta_net_apply_ios17_session_proxy
import com.kana.meta.platform.iosnet.meta_net_close
import com.kana.meta.platform.iosnet.meta_net_connect_ip
import com.kana.meta.platform.iosnet.meta_net_listen_loopback
import com.kana.meta.platform.iosnet.meta_net_read
import com.kana.meta.platform.iosnet.meta_net_write_all
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRunLoopRunInMode
import platform.CoreFoundation.kCFRunLoopDefaultMode
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURLSessionConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosLiveLoopbackProxyKtorTest {

    @Test
    fun ktorDarwinRoutesHttpsThroughLoopbackRelayWithTlsRecordSplit(): Unit = runBlocking<Unit> {
        val (mockListenFd, mockPort) = listenLoopback()
        val fdLock = PlatformLock()
        var mockListenOpen = true
        fun closeMockListenOnce() {
            val shouldClose = fdLock.withLock {
                if (mockListenOpen) {
                    mockListenOpen = false
                    true
                } else {
                    false
                }
            }
            if (shouldClose) meta_net_close(mockListenFd)
        }

        val relay = PlatformDpiRelay(
            object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig? = null
                override fun isBypassActive(): Boolean = true
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = listOf("127.0.0.1")
                override fun shouldApplyDesync(targetHost: String): Boolean = true
                override fun isAllowedHost(targetHost: String): Boolean = IspBypassPolicy.isAllowedProxyTargetHost(targetHost)
                override fun allowLoopbackTargetForTest(): Boolean = true
            }
        )
        val relayPort = relay.start()
        assertTrue(relayPort in 1..65535)
        assertTrue(relay.isListeningHealthy())
        val majorOs = NSProcessInfo.processInfo.operatingSystemVersion.useContents { majorVersion.toInt() }
        if (majorOs >= 17) {
            val probeCfg = NSURLSessionConfiguration.ephemeralSessionConfiguration()
            val cfCfg = CFBridgingRetain(probeCfg)
            assertTrue(cfCfg != null, "Expected CFBridgingRetain on NSURLSessionConfiguration")
            val appliedRc = try {
                meta_net_apply_ios17_session_proxy(cfCfg, "127.0.0.1", relayPort, "localhost\ngithub.com")
            } finally {
                CFRelease(cfCfg)
            }
            assertEquals(1, appliedRc, "Expected iOS 17+ NWProxyConfig dynamic application to return 1 on iOS $majorOs")
        }
        val client = HttpClient(
            PlatformHttpEngineFactory.create(
                role = HttpClientRole.AUTH_REFRESH,
                proxyConfig = HttpProxyConfig(host = "127.0.0.1", port = relayPort)
            )
        ) {
            expectSuccess = false
        }
        val serverJob = async(Dispatchers.Default) {
            val accepted = meta_net_accept(mockListenFd, 8000)
            closeMockListenOnce()
            if (accepted < 0) return@async ByteArray(0)
            try {
                val acc = ArrayList<Byte>(4096)
                val chunk = ByteArray(4096)
                val maxBytes = IspBypassPolicy.MAX_CLIENT_HELLO_BUFFER_BYTES + 64
                var reads = 0
                while (reads < 32 && acc.size < maxBytes) {
                    val n = chunk.usePinned { pin ->
                        meta_net_read(accepted, pin.addressOf(0).reinterpret<UByteVar>(), chunk.size, 1200)
                    }
                    if (n <= 0) break
                    for (i in 0 until n) acc.add(chunk[i])
                    reads += 1
                    val (recCountNow, payloadNow) = parseTlsHandshakeRecords(acc.toByteArray())
                    if (recCountNow >= 2 && containsAscii(payloadNow, "i3.nhentai.net")) {
                        break
                    }
                }
                acc.toByteArray()
            } finally {
                meta_net_close(accepted)
            }
        }
        val clientJob = launch(Dispatchers.Default) {
            runCatching {
                client.get("https://i3.nhentai.net:$mockPort/probe")
            }
        }
        try {
            val deadlineMs = PlatformTime.elapsedRealtimeMillis() + 12_000L
            while (!serverJob.isCompleted && PlatformTime.elapsedRealtimeMillis() < deadlineMs) {
                CFRunLoopRunInMode(kCFRunLoopDefaultMode, 0.02, false)
                delay(20L)
            }

            val received = if (serverJob.isCompleted) {
                serverJob.await()
            } else {
                closeMockListenOnce()
                serverJob.cancel()
                ByteArray(0)
            }
            assertTrue(received.size >= 10, "Expected TLS ClientHello bytes from Ktor Darwin via loopback relay, got ${received.size}")
            val (recordCount, reassembledPayload) = parseTlsHandshakeRecords(received)
            assertTrue(
                recordCount >= 2,
                "Expected TLS_RECORD_SPLIT to emit >= 2 handshake records, got $recordCount (rawBytes=${received.size})"
            )
            assertFalse(
                containsAscii(received, "i3.nhentai.net"),
                "Expected raw wire stream to split SNI i3.nhentai.net across TLS record boundary"
            )
            assertTrue(
                containsAscii(reassembledPayload, "i3.nhentai.net"),
                "Expected reassembled TLS ClientHello payload to preserve SNI i3.nhentai.net"
            )
        } finally {
            clientJob.cancel()
            client.close()
            relay.stop()
            assertFalse(relay.isListeningHealthy())
            closeMockListenOnce()
        }
    }

    @Test
    fun chainedHttpBasicAuthProxyAndMultiplexedTunnelOperateBidirectionally(): Unit = runBlocking<Unit> {
        val (upstreamListenFd, upstreamPort) = listenLoopback()
        val relay = PlatformDpiRelay(
            object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.DOH_ONLY
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig = CustomUpstreamProxyConfig(
                    type = CustomProxyType.HTTP,
                    host = "127.0.0.1",
                    port = upstreamPort,
                    username = "user",
                    password = "pass"
                )
                override fun isBypassActive(): Boolean = true
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = listOf("127.0.0.1")
                override fun shouldApplyDesync(targetHost: String): Boolean = false
                override fun isAllowedHost(targetHost: String): Boolean = true
                override fun allowLoopbackTargetForTest(): Boolean = true
            }
        )
        val relayPort = relay.start()
        assertTrue(relayPort in 1..65535)
        assertTrue(relay.isListeningHealthy())
        var clientFd = -1
        try {
            val mockProxyJob = async(Dispatchers.Default) {
                val fd = meta_net_accept(upstreamListenFd, 5000)
                if (fd < 0) return@async Pair("", "")
                try {
                    val hdrBuf = ByteArray(1024)
                    val n = hdrBuf.usePinned { pin ->
                        meta_net_read(fd, pin.addressOf(0).reinterpret<UByteVar>(), hdrBuf.size, 3000)
                    }
                    val hdr = if (n > 0) hdrBuf.decodeToString(0, n) else ""
                    val okResp = "HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray()
                    writeAllFd(fd, okResp)

                    val bodyBuf = ByteArray(256)
                    val bn = bodyBuf.usePinned { pin ->
                        meta_net_read(fd, pin.addressOf(0).reinterpret<UByteVar>(), bodyBuf.size, 3000)
                    }
                    val body = if (bn > 0) bodyBuf.decodeToString(0, bn) else ""
                    if (body.isNotEmpty()) {
                        writeAllFd(fd, "ECHO:$body".encodeToByteArray())
                    }
                    hdr to body
                } finally {
                    meta_net_close(fd)
                }
            }

            clientFd = meta_net_connect_ip("127.0.0.1", relayPort, 3000)
            assertTrue(clientFd >= 0)
            writeAllFd(clientFd, "CONNECT i3.nhentai.net:443 HTTP/1.1\r\nHost: i3.nhentai.net:443\r\n\r\n".encodeToByteArray())

            val respBuf = ByteArray(256)
            val rn = respBuf.usePinned { pin ->
                meta_net_read(clientFd, pin.addressOf(0).reinterpret<UByteVar>(), respBuf.size, 3000)
            }
            assertTrue(rn > 0)
            val connectReply = respBuf.decodeToString(0, rn)
            assertTrue(connectReply.startsWith("HTTP/1.1 200"), "Expected 200 from relay, got $connectReply")

            writeAllFd(clientFd, "PING_MUX".encodeToByteArray())
            val echoBuf = ByteArray(256)
            val en = echoBuf.usePinned { pin ->
                meta_net_read(clientFd, pin.addressOf(0).reinterpret<UByteVar>(), echoBuf.size, 3000)
            }
            assertTrue(en > 0)
            assertEquals("ECHO:PING_MUX", echoBuf.decodeToString(0, en))

            val (seenHdr, seenBody) = mockProxyJob.await()
            assertTrue(
                seenHdr.contains("Proxy-Authorization: Basic dXNlcjpwYXNz", ignoreCase = true),
                "Expected Basic Auth header for user:pass, got: $seenHdr"
            )
            assertEquals("PING_MUX", seenBody)

            relay.closeAllTunnels()
            assertTrue(relay.isListeningHealthy())
        } finally {
            if (clientFd >= 0) meta_net_close(clientFd)
            relay.stop()
            assertFalse(relay.isListeningHealthy())
            meta_net_close(upstreamListenFd)
        }
    }

    private fun listenLoopback(): Pair<Int, Int> = memScoped {
        val outPort = alloc<IntVar>()
        val fd = meta_net_listen_loopback(16, outPort.ptr)
        assertTrue(fd >= 0, "Failed to bind loopback mock server")
        assertTrue(outPort.value in 1..65535)
        fd to outPort.value
    }

    private fun writeAllFd(fd: Int, data: ByteArray) {
        val rc = data.usePinned { pin ->
            meta_net_write_all(fd, pin.addressOf(0).reinterpret<UByteVar>(), data.size, 3000)
        }
        assertEquals(0, rc, "meta_net_write_all failed with rc=$rc")
    }

    private fun parseTlsHandshakeRecords(bytes: ByteArray): Pair<Int, ByteArray> {
        var offset = 0
        var count = 0
        val payload = ArrayList<Byte>(bytes.size)
        while (offset + 5 <= bytes.size) {
            val contentType = bytes[offset].toInt() and 0xFF
            val major = bytes[offset + 1].toInt() and 0xFF
            if (contentType != 0x16 || major != 0x03) break
            val recLen = ((bytes[offset + 3].toInt() and 0xFF) shl 8) or (bytes[offset + 4].toInt() and 0xFF)
            if (recLen <= 0 || offset + 5 + recLen > bytes.size) break
            for (i in 0 until recLen) {
                payload.add(bytes[offset + 5 + i])
            }
            count += 1
            offset += 5 + recLen
        }
        return count to payload.toByteArray()
    }

    private fun containsAscii(haystack: ByteArray, needle: String): Boolean {
        val n = needle.encodeToByteArray()
        if (n.isEmpty() || n.size > haystack.size) return false
        outer@ for (i in 0..(haystack.size - n.size)) {
            for (j in n.indices) {
                if (haystack[i + j] != n[j]) continue@outer
            }
            return true
        }
        return false
    }
}
