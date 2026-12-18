package com.kana.meta

import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import com.kana.meta.platform.DpiRelayHandler
import com.kana.meta.platform.PlatformDpiRelay
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JvmDpiRelayLoopbackTest {

    @Test
    fun dpiRelayRejectsDisallowedHostWith403() {
        val relay = PlatformDpiRelay(
            object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig? = null
                override fun isBypassActive(): Boolean = true
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = listOf("127.0.0.1")
                override fun shouldApplyDesync(targetHost: String): Boolean = true
                override fun isAllowedHost(targetHost: String): Boolean = IspBypassPolicy.isAllowedProxyTargetHost(targetHost)
            }
        )
        val port = relay.start()
        assertTrue(port in 1..65535)
        try {
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                sock.getOutputStream().write("CONNECT blocked.example.com:443 HTTP/1.1\r\n\r\n".toByteArray())
                sock.getOutputStream().flush()
                val header = readHttpHeader(sock.getInputStream())
                assertTrue(header.startsWith("HTTP/1.1 403 Forbidden"), "Unexpected header: $header")
            }
        } finally {
            relay.stop()
        }
    }

    @Test
    fun dpiRelayDesyncReconstructsTlsClientHelloAndRelaysEcho() {
        val hello = buildClientHello("i.nhentai.net")
        assertTrue(TlsClientHelloDesync.isTlsClientHello(hello, hello.size))
        val observedUpstreamFirstPayload = AtomicReference<ByteArray>()
        val upstreamServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val upstreamPort = upstreamServer.localPort
        val upstreamThread = thread(isDaemon = true) {
            upstreamServer.accept().use { client ->
                client.soTimeout = 4000
                val inp = client.getInputStream()
                val out = client.getOutputStream()
                val acc = ByteArrayOutputStream()
                val buf = ByteArray(1024)
                while (acc.size() < hello.size) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    acc.write(buf, 0, n)
                }
                observedUpstreamFirstPayload.set(acc.toByteArray())
                out.write("TLS_SERVER_HELLO_OK".toByteArray())
                out.flush()
            }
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
        try {
            Socket("127.0.0.1", relayPort).use { sock ->
                sock.soTimeout = 4000
                val out = sock.getOutputStream()
                val inp = sock.getInputStream()
                out.write("CONNECT i.nhentai.net:$upstreamPort HTTP/1.1\r\nHost: i.nhentai.net:$upstreamPort\r\n\r\n".toByteArray())
                out.flush()
                val connectLine = readHttpHeader(inp)
                assertTrue(connectLine.startsWith("HTTP/1.1 200 Connection Established"))
                out.write(hello)
                out.flush()
                val replyBuf = ByteArray(64)
                val n = inp.read(replyBuf)
                assertTrue(n > 0)
                assertEquals("TLS_SERVER_HELLO_OK", String(replyBuf, 0, n))
            }
            upstreamThread.join(3000)
            val reassembled = observedUpstreamFirstPayload.get()
            assertNotNull(reassembled)
            val splitRecs = TlsClientHelloDesync.splitTlsRecordAt(
                hello,
                hello.size,
                TlsClientHelloDesync.computeSniSplitOffset(hello, hello.size)
            )!!
            val expectedWire = splitRecs.first + splitRecs.second
            assertEquals(expectedWire.toList(), reassembled.toList())
        } finally {
            relay.stop()
            runCatching { upstreamServer.close() }
        }
    }

    @Test
    fun dpiRelayChainsUpstreamHttpConnectWithBasicAuth() {
        val targetEcho = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val echoPort = targetEcho.localPort
        val echoThread = thread(isDaemon = true) {
            targetEcho.accept().use { sock ->
                val buf = ByteArray(64)
                val n = sock.getInputStream().read(buf)
                if (n > 0) {
                    sock.getOutputStream().write(buf, 0, n)
                    sock.getOutputStream().flush()
                }
            }
        }

        val httpProxyServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val upstreamProxyPort = httpProxyServer.localPort
        val seenAuth = AtomicReference<String?>()
        val proxyThread = thread(isDaemon = true) {
            httpProxyServer.accept().use { client ->
                val inp = client.getInputStream()
                val reqHeader = readHttpHeader(inp)
                seenAuth.set(
                    reqHeader.lineSequence().firstOrNull {
                        it.startsWith("Proxy-Authorization:", ignoreCase = true)
                    }?.trim()
                )
                Socket("127.0.0.1", echoPort).use { remote ->
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    out.flush()
                    val payload = ByteArray(64)
                    val n = inp.read(payload)
                    if (n > 0) {
                        remote.getOutputStream().write(payload, 0, n)
                        remote.getOutputStream().flush()
                        val back = remote.getInputStream().read(payload)
                        if (back > 0) {
                            out.write(payload, 0, back)
                            out.flush()
                        }
                    }
                }
            }
        }

        val cfg = CustomUpstreamProxyConfig(
            type = CustomProxyType.HTTP,
            host = "127.0.0.1",
            port = upstreamProxyPort,
            username = "u1",
            password = "p1"
        )
        val relay = PlatformDpiRelay(
            object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.DOH_ONLY
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig = cfg
                override fun isBypassActive(): Boolean = false
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = emptyList()
                override fun shouldApplyDesync(targetHost: String): Boolean = false
                override fun isAllowedHost(targetHost: String): Boolean = IspBypassPolicy.isAllowedProxyTargetHost(targetHost)
            }
        )
        val relayPort = relay.start()
        try {
            Socket("127.0.0.1", relayPort).use { sock ->
                sock.soTimeout = 4000
                sock.getOutputStream().write("CONNECT nhentai.net:$echoPort HTTP/1.1\r\n\r\n".toByteArray())
                sock.getOutputStream().flush()
                val header = readHttpHeader(sock.getInputStream())
                assertTrue(header.startsWith("HTTP/1.1 200 Connection Established"))
                sock.getOutputStream().write("PING_HTTP".toByteArray())
                sock.getOutputStream().flush()
                val back = ByteArray(32)
                val n = sock.getInputStream().read(back)
                assertEquals("PING_HTTP", String(back, 0, n))
            }
            proxyThread.join(3000)
            echoThread.join(3000)
            val expectedB64 = Base64.getEncoder().encodeToString("u1:p1".toByteArray())
            assertEquals("Proxy-Authorization: Basic $expectedB64", seenAuth.get())
        } finally {
            relay.stop()
            runCatching { httpProxyServer.close() }
            runCatching { targetEcho.close() }
        }
    }

    @Test
    fun dpiRelayChainsUpstreamSocks5WithUserPassAuth() {
        val socksServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val socksPort = socksServer.localPort
        val requestedHost = AtomicReference<String>()
        val socksThread = thread(isDaemon = true) {
            socksServer.accept().use { client ->
                val inp = client.getInputStream()
                val out = client.getOutputStream()
                val ver = inp.read()
                val nMethods = inp.read()
                val methods = ByteArray(nMethods)
                readFully(inp, methods)
                assertEquals(0x05, ver)
                assertTrue(methods.contains(0x02))
                out.write(byteArrayOf(0x05, 0x02))
                out.flush()

                assertEquals(0x01, inp.read())
                val uLen = inp.read()
                val uBytes = ByteArray(uLen)
                readFully(inp, uBytes)
                val pLen = inp.read()
                val pBytes = ByteArray(pLen)
                readFully(inp, pBytes)
                assertEquals("suser", String(uBytes))
                assertEquals("spass", String(pBytes))
                out.write(byteArrayOf(0x01, 0x00))
                out.flush()

                val reqHead = ByteArray(4)
                readFully(inp, reqHead)
                assertEquals(0x05, reqHead[0].toInt() and 0xFF)
                assertEquals(0x01, reqHead[1].toInt() and 0xFF)
                assertEquals(0x03, reqHead[3].toInt() and 0xFF)
                val dLen = inp.read()
                val dBytes = ByteArray(dLen)
                readFully(inp, dBytes)
                val portBytes = ByteArray(2)
                readFully(inp, portBytes)
                requestedHost.set(String(dBytes))

                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80))
                out.flush()

                val msg = ByteArray(32)
                val n = inp.read(msg)
                if (n > 0) {
                    out.write(msg, 0, n)
                    out.flush()
                }
            }
        }

        val cfg = CustomUpstreamProxyConfig(
            type = CustomProxyType.SOCKS5,
            host = "127.0.0.1",
            port = socksPort,
            username = "suser",
            password = "spass"
        )
        val relay = PlatformDpiRelay(
            object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.DOH_ONLY
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig = cfg
                override fun isBypassActive(): Boolean = false
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = emptyList()
                override fun shouldApplyDesync(targetHost: String): Boolean = false
                override fun isAllowedHost(targetHost: String): Boolean = IspBypassPolicy.isAllowedProxyTargetHost(targetHost)
            }
        )
        val relayPort = relay.start()
        try {
            Socket("127.0.0.1", relayPort).use { sock ->
                sock.soTimeout = 4000
                sock.getOutputStream().write("CONNECT nhentai.net:443 HTTP/1.1\r\n\r\n".toByteArray())
                sock.getOutputStream().flush()
                val header = readHttpHeader(sock.getInputStream())
                assertTrue(header.startsWith("HTTP/1.1 200 Connection Established"))
                sock.getOutputStream().write("SOCKS_OK".toByteArray())
                sock.getOutputStream().flush()
                val reply = ByteArray(32)
                val n = sock.getInputStream().read(reply)
                assertEquals("SOCKS_OK", String(reply, 0, n))
            }
            socksThread.join(3000)
            assertEquals("nhentai.net", requestedHost.get())
        } finally {
            relay.stop()
            runCatching { socksServer.close() }
        }
    }

    private fun readHttpHeader(inp: InputStream): String {
        val acc = ByteArrayOutputStream()
        while (acc.size() < 8192) {
            val b = inp.read()
            if (b < 0) break
            acc.write(b)
            val arr = acc.toByteArray()
            val n = arr.size
            if (n >= 4 &&
                arr[n - 4] == '\r'.code.toByte() &&
                arr[n - 3] == '\n'.code.toByte() &&
                arr[n - 2] == '\r'.code.toByte() &&
                arr[n - 1] == '\n'.code.toByte()
            ) {
                return String(arr, 0, n)
            }
        }
        return acc.toString()
    }

    private fun readFully(inp: InputStream, buf: ByteArray) {
        var pos = 0
        while (pos < buf.size) {
            val n = inp.read(buf, pos, buf.size - pos)
            if (n <= 0) break
            pos += n
        }
    }

    private fun buildClientHello(sniHost: String): ByteArray {
        val hostBytes = sniHost.encodeToByteArray()
        val sniEntryLen = 1 + 2 + hostBytes.size
        val sniExtDataLen = 2 + sniEntryLen
        val extensionsLen = 4 + sniExtDataLen
        val body = ArrayList<Byte>()
        body.add(0x03); body.add(0x03)
        repeat(32) { body.add(0x22) }
        body.add(0x00)
        body.add(0x00); body.add(0x02)
        body.add(0x13); body.add(0x01)
        body.add(0x01); body.add(0x00)
        body.add(((extensionsLen ushr 8) and 0xFF).toByte())
        body.add((extensionsLen and 0xFF).toByte())
        body.add(0x00); body.add(0x00)
        body.add(((sniExtDataLen ushr 8) and 0xFF).toByte())
        body.add((sniExtDataLen and 0xFF).toByte())
        body.add(((sniEntryLen ushr 8) and 0xFF).toByte())
        body.add((sniEntryLen and 0xFF).toByte())
        body.add(0x00)
        body.add(((hostBytes.size ushr 8) and 0xFF).toByte())
        body.add((hostBytes.size and 0xFF).toByte())
        for (b in hostBytes) body.add(b)
        val hsLen = body.size
        val recLen = 4 + hsLen
        val out = ByteArray(5 + recLen)
        out[0] = 0x16; out[1] = 0x03; out[2] = 0x01
        out[3] = ((recLen ushr 8) and 0xFF).toByte()
        out[4] = (recLen and 0xFF).toByte()
        out[5] = 0x01
        out[6] = ((hsLen ushr 16) and 0xFF).toByte()
        out[7] = ((hsLen ushr 8) and 0xFF).toByte()
        out[8] = (hsLen and 0xFF).toByte()
        for (i in body.indices) out[9 + i] = body[i]
        return out
    }
}
