package com.kana.meta.platform

import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.CancelledKeyException
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

actual object PlatformSystemDns {
    actual fun resolve(hostname: String): List<String> {
        val clean = IspBypassPolicy.normalizeHost(hostname)
        if (clean.isEmpty()) return emptyList()
        return runCatching {
            InetAddress.getAllByName(clean).mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())
    }
}

actual object PlatformWebViewProxy {
    actual fun applyLoopbackProxyPort(port: Int, onApplied: (Boolean) -> Unit) {
        onApplied(port > 0)
    }
}

actual class PlatformDpiRelay actual constructor(
    private val handler: DpiRelayHandler
) {
    private val lifecycleLock = Any()
    private val seq = AtomicInteger(1)
    private val handshakeExecutor = ThreadPoolExecutor(
        2,
        16,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        ThreadFactory { r -> Thread(r, "meta-dpi-hs-${seq.getAndIncrement()}").apply { isDaemon = true } }
    ).apply { allowCoreThreadTimeOut(true) }

    private val nioRelay = JvmNioRelay()

    @Volatile
    private var serverChannel: ServerSocketChannel? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var activePort: Int = 0

    actual val boundPort: Int
        get() = activePort

    actual fun start(): Int {
        val ch = serverChannel
        if (activePort > 0 && ch != null && ch.isOpen) return activePort
        return synchronized(lifecycleLock) {
            val recheck = serverChannel
            if (activePort > 0 && recheck != null && recheck.isOpen) {
                return@synchronized activePort
            }
            var opened: ServerSocketChannel? = null
            try {
                if (!nioRelay.ensureStarted()) return@synchronized 0
                val ssc = ServerSocketChannel.open()
                opened = ssc
                ssc.configureBlocking(true)
                ssc.socket().reuseAddress = true
                ssc.socket().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 64)
                val port = ssc.socket().localPort
                serverChannel = ssc
                activePort = port
                val t = Thread({ runAcceptLoop(ssc) }, "meta-dpi-accept").apply { isDaemon = true }
                acceptThread = t
                t.start()
                port
            } catch (_: Throwable) {
                runCatching { opened?.close() }
                serverChannel = null
                acceptThread = null
                activePort = 0
                0
            }
        }
    }

    actual fun isListeningHealthy(): Boolean {
        val ch = serverChannel
        return activePort > 0 && ch != null && ch.isOpen
    }

    actual fun closeAllTunnels() {
        nioRelay.closeAllTunnels()
    }

    actual fun stop() {
        synchronized(lifecycleLock) {
            val ssc = serverChannel
            serverChannel = null
            activePort = 0
            runCatching { ssc?.close() }
            acceptThread?.interrupt()
            acceptThread = null
        }
        nioRelay.shutdown()
        handshakeExecutor.shutdownNow()
    }

    private fun runAcceptLoop(ssc: ServerSocketChannel) {
        while (ssc.isOpen && !Thread.currentThread().isInterrupted) {
            val client = try {
                ssc.accept()
            } catch (_: IOException) {
                if (!ssc.isOpen) break
                continue
            } catch (_: Throwable) {
                break
            } ?: break
            try {
                handshakeExecutor.execute { handleClient(client) }
            } catch (_: Exception) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(clientChannel: SocketChannel) {
        var upstreamChannel: SocketChannel? = null
        var handedOff = false
        try {
            clientChannel.configureBlocking(true)
            val clientSocket = clientChannel.socket()
            clientSocket.soTimeout = DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS
            runCatching { clientSocket.tcpNoDelay = true }
            val clientIn = clientSocket.getInputStream()
            val clientOut = clientSocket.getOutputStream()

            val headerRead = readConnectHeaders(clientIn) ?: return
            val parsed = DpiRelayProtocol.parseConnectTarget(headerRead.first)
            if (parsed == null) {
                writeStatus(clientOut, "HTTP/1.1 400 Bad Request\r\n\r\n")
                return
            }
            val (targetHost, targetPort) = parsed
            if (targetPort !in 1..65535 || !handler.isAllowedHost(targetHost)) {
                writeStatus(clientOut, "HTTP/1.1 403 Forbidden\r\n\r\n")
                return
            }

            val localPort = clientSocket.localPort
            val customProxy = handler.activeCustomProxy(localPort)
            if (customProxy != null) {
                if (customProxy.validationError(localPort) != null) {
                    writeStatus(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                    return
                }
                val connected = connectCustomProxyChannel(customProxy, targetHost, targetPort)
                if (connected == null) {
                    writeStatus(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                    return
                }
                upstreamChannel = connected.first
                val upstreamLeftover = connected.second
                val upstreamSocket = upstreamChannel.socket()
                clientOut.write(DpiRelayProtocol.CONNECT_OK_RESPONSE)
                if (upstreamLeftover.isNotEmpty()) {
                    clientOut.write(upstreamLeftover)
                }
                clientOut.flush()
                if (headerRead.second.isNotEmpty()) {
                    val upOut = upstreamSocket.getOutputStream()
                    upOut.write(headerRead.second)
                    upOut.flush()
                }
                clientSocket.soTimeout = 0
                upstreamSocket.soTimeout = 0
                runCatching { clientSocket.keepAlive = true }
                runCatching { upstreamSocket.keepAlive = true }
                clientChannel.configureBlocking(false)
                upstreamChannel.configureBlocking(false)
                handedOff = nioRelay.registerTunnel(clientChannel, upstreamChannel)
                return
            }

            val bypassActive = handler.isBypassActive()
            val resolvedIps = if (bypassActive) {
                handler.resolveTargetIps(targetHost, true)
            } else {
                PlatformSystemDns.resolve(targetHost)
            }
            val orderedIps = DpiRelayProtocol.orderCandidateIps(
                ips = resolvedIps,
                allowLoopback = handler.allowLoopbackTargetForTest()
            ) { handler.isIpOnCooldown(it) }
            if (orderedIps.isEmpty()) {
                writeStatus(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                return
            }
            val connected = connectFirstReachable(orderedIps, targetPort)
            if (connected == null) {
                writeStatus(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                return
            }
            upstreamChannel = connected.first
            val connectedIp = connected.second
            val upstreamSocket = upstreamChannel.socket()
            upstreamSocket.soTimeout = DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS
            clientOut.write(DpiRelayProtocol.CONNECT_OK_RESPONSE)
            clientOut.flush()

            val activeMode = handler.resolveMode(targetHost)
            val shouldDesync = bypassActive &&
                activeMode != IspBypassMode.DOH_ONLY &&
                handler.shouldApplyDesync(targetHost)

            if (shouldDesync) {
                val ok = forwardFirstPacketWithDesync(
                    clientIn = clientIn,
                    prefetched = headerRead.second,
                    upstreamSocket = upstreamSocket,
                    mode = activeMode
                )
                if (!ok) {
                    if (connectedIp.isNotEmpty()) handler.onUpstreamIpFailed(connectedIp)
                    return
                }
            } else if (headerRead.second.isNotEmpty()) {
                try {
                    val upOut = upstreamSocket.getOutputStream()
                    upOut.write(headerRead.second)
                    upOut.flush()
                } catch (ioe: IOException) {
                    if (connectedIp.isNotEmpty()) handler.onUpstreamIpFailed(connectedIp)
                    throw ioe
                }
            }

            clientSocket.soTimeout = 0
            upstreamSocket.soTimeout = 0
            runCatching { clientSocket.keepAlive = true }
            runCatching { upstreamSocket.keepAlive = true }
            clientChannel.configureBlocking(false)
            upstreamChannel.configureBlocking(false)
            handedOff = nioRelay.registerTunnel(clientChannel, upstreamChannel)
        } catch (_: Throwable) {
        } finally {
            if (!handedOff) {
                runCatching { upstreamChannel?.close() }
                runCatching { clientChannel.close() }
            }
        }
    }

    private fun readConnectHeaders(input: InputStream): Pair<String, ByteArray>? {
        val out = ByteArrayOutputStream(512)
        val chunk = ByteArray(2048)
        while (out.size() < DpiRelayProtocol.MAX_CONNECT_HEADER_BYTES) {
            val toRead = minOf(chunk.size, DpiRelayProtocol.MAX_CONNECT_HEADER_BYTES - out.size())
            val n = try {
                input.read(chunk, 0, toRead)
            } catch (_: IOException) {
                return null
            }
            if (n <= 0) return null
            out.write(chunk, 0, n)
            val bytes = out.toByteArray()
            val headerEnd = DpiRelayProtocol.findHeaderTerminatorEnd(bytes)
            if (headerEnd > 0) {
                val headerText = String(bytes, 0, headerEnd, Charsets.ISO_8859_1)
                val leftover = if (headerEnd < bytes.size) {
                    bytes.copyOfRange(headerEnd, bytes.size)
                } else {
                    ByteArray(0)
                }
                return headerText to leftover
            }
        }
        return null
    }

    private fun connectCustomProxyChannel(
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ): Pair<SocketChannel, ByteArray>? {
        val addresses = runCatching {
            InetAddress.getAllByName(proxy.normalizedHost).toList()
        }.getOrDefault(emptyList())
        for (addr in addresses) {
            val ch = try {
                SocketChannel.open()
            } catch (_: IOException) {
                continue
            }
            try {
                ch.configureBlocking(true)
                val sock = ch.socket()
                runCatching { sock.tcpNoDelay = true }
                runCatching { sock.keepAlive = true }
                sock.connect(InetSocketAddress(addr, proxy.port), DpiRelayProtocol.UPSTREAM_CONNECT_TIMEOUT_MS)
                sock.soTimeout = DpiRelayProtocol.HANDSHAKE_READ_TIMEOUT_MS
                val leftover = when (proxy.type) {
                    CustomProxyType.HTTP -> performHttpConnect(sock.getInputStream(), sock.getOutputStream(), proxy, targetHost, targetPort)
                    CustomProxyType.SOCKS5 -> {
                        performSocks5Connect(sock.getInputStream(), sock.getOutputStream(), proxy, targetHost, targetPort)
                        ByteArray(0)
                    }
                    CustomProxyType.NONE -> throw IOException("Proxy off")
                }
                return ch to leftover
            } catch (_: IOException) {
                runCatching { ch.close() }
            }
        }
        return null
    }

    private fun performHttpConnect(
        input: InputStream,
        output: OutputStream,
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ): ByteArray {
        val reqBytes = DpiRelayProtocol.buildUpstreamHttpConnectRequest(proxy, targetHost, targetPort)
        output.write(reqBytes)
        output.flush()
        val buf = ByteArrayOutputStream(512)
        val chunk = ByteArray(1024)
        while (buf.size() < DpiRelayProtocol.MAX_CONNECT_HEADER_BYTES) {
            val n = input.read(chunk, 0, minOf(chunk.size, DpiRelayProtocol.MAX_CONNECT_HEADER_BYTES - buf.size()))
            if (n <= 0) throw EOFException("Upstream HTTP proxy closed")
            buf.write(chunk, 0, n)
            val bytes = buf.toByteArray()
            val headerEnd = DpiRelayProtocol.findHeaderTerminatorEnd(bytes)
            if (headerEnd > 0) {
                val status = DpiRelayProtocol.parseUpstreamHttpConnectStatus(String(bytes, 0, headerEnd, Charsets.ISO_8859_1))
                if (status !in 200..299) throw IOException("Upstream HTTP proxy returned $status")
                return if (headerEnd < bytes.size) bytes.copyOfRange(headerEnd, bytes.size) else ByteArray(0)
            }
        }
        throw IOException("HTTP CONNECT header too large")
    }

    private fun performSocks5Connect(
        input: InputStream,
        output: OutputStream,
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ) {
        output.write(DpiRelayProtocol.buildSocks5Greeting(proxy.hasCredentials))
        output.flush()
        val reply = readExact(input, 2)
        if ((reply[0].toInt() and 0xFF) != 0x05) throw IOException("Bad SOCKS5 version")
        when (reply[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> {
                if (!proxy.hasCredentials) throw IOException("SOCKS5 requires credentials")
                val authPkt = DpiRelayProtocol.buildSocks5UserPassAuth(proxy.username, proxy.password)
                    ?: throw IOException("SOCKS5 credentials too long")
                output.write(authPkt)
                output.flush()
                val authReply = readExact(input, 2)
                if ((authReply[0].toInt() and 0xFF) != 0x01 || (authReply[1].toInt() and 0xFF) != 0x00) {
                    throw IOException("SOCKS5 auth failed")
                }
            }
            else -> throw IOException("SOCKS5 unsupported auth")
        }
        val req = DpiRelayProtocol.buildSocks5DomainConnectRequest(targetHost, targetPort)
            ?: throw IOException("Bad SOCKS5 target")
        output.write(req)
        output.flush()
        val head = readExact(input, 4)
        if ((head[0].toInt() and 0xFF) != 0x05 || (head[1].toInt() and 0xFF) != 0x00) {
            throw IOException("SOCKS5 connect rejected")
        }
        when (head[3].toInt() and 0xFF) {
            0x01 -> readExact(input, 6)
            0x03 -> {
                val len = readExact(input, 1)[0].toInt() and 0xFF
                readExact(input, len + 2)
            }
            0x04 -> readExact(input, 18)
            else -> throw IOException("Unsupported SOCKS5 ATYP")
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var pos = 0
        while (pos < count) {
            val n = input.read(out, pos, count - pos)
            if (n <= 0) throw EOFException("Unexpected EOF")
            pos += n
        }
        return out
    }

    private fun connectFirstReachable(ips: List<String>, port: Int): Pair<SocketChannel, String>? {
        for (idx in ips.indices) {
            val ip = ips[idx]
            val timeout = if (idx < ips.lastIndex) {
                DpiRelayProtocol.UPSTREAM_FAST_CONNECT_TIMEOUT_MS
            } else {
                DpiRelayProtocol.UPSTREAM_CONNECT_TIMEOUT_MS
            }
            val ch = try {
                SocketChannel.open()
            } catch (_: IOException) {
                continue
            }
            try {
                ch.configureBlocking(true)
                val sock = ch.socket()
                runCatching { sock.tcpNoDelay = true }
                runCatching { sock.keepAlive = true }
                sock.connect(InetSocketAddress(InetAddress.getByName(ip), port), timeout)
                handler.onUpstreamIpSucceeded(ip)
                return ch to ip
            } catch (_: IOException) {
                handler.onUpstreamIpFailed(ip)
                runCatching { ch.close() }
            }
        }
        return null
    }

    private fun forwardFirstPacketWithDesync(
        clientIn: InputStream,
        prefetched: ByteArray,
        upstreamSocket: Socket,
        mode: IspBypassMode
    ): Boolean {
        val buf = ByteArray(IspBypassPolicy.MAX_CLIENT_HELLO_BUFFER_BYTES)
        var totalRead = 0
        if (prefetched.isNotEmpty()) {
            val copyLen = prefetched.size.coerceAtMost(buf.size)
            prefetched.copyInto(buf, destinationOffset = 0, startIndex = 0, endIndex = copyLen)
            totalRead = copyLen
        } else {
            val first = try {
                clientIn.read(buf, 0, buf.size)
            } catch (_: IOException) {
                return false
            }
            if (first <= 0) return false
            totalRead = first
        }
        if (totalRead < 5 && (buf[0].toInt() and 0xFF) == 0x16) {
            while (totalRead < 5) {
                val n = try {
                    clientIn.read(buf, totalRead, 5 - totalRead)
                } catch (_: IOException) {
                    return false
                }
                if (n <= 0) return false
                totalRead += n
            }
        }
        if (TlsClientHelloDesync.isTlsHandshakeHeader(buf, totalRead)) {
            val recLen = TlsClientHelloDesync.readTlsRecordLength(buf)
            val fullRecordSize = 5 + recLen
            if (recLen > 0 && fullRecordSize <= buf.size) {
                while (totalRead < fullRecordSize) {
                    val n = try {
                        clientIn.read(buf, totalRead, fullRecordSize - totalRead)
                    } catch (_: IOException) {
                        return false
                    }
                    if (n <= 0) return false
                    totalRead += n
                }
            }
        }
        runCatching { upstreamSocket.tcpNoDelay = true }
        val upstreamOut = upstreamSocket.getOutputStream()
        val actions = DpiRelayProtocol.planDesyncActions(buf, totalRead, mode)
        for (action in actions) {
            when (action) {
                is DesyncAction.WriteSlice -> {
                    upstreamOut.write(action.data, action.offset, action.length)
                    upstreamOut.flush()
                }
                is DesyncAction.SleepMs -> {
                    try {
                        Thread.sleep(action.durationMs.toLong())
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                is DesyncAction.SendOob -> {
                    runCatching { upstreamSocket.sendUrgentData(action.byteValue) }
                    upstreamOut.flush()
                }
            }
        }
        return true
    }

    private fun writeStatus(out: OutputStream, status: String) {
        runCatching {
            out.write(status.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    private class JvmNioRelay {
        private class TunnelPair(val clientCh: SocketChannel, val upstreamCh: SocketChannel) {
            var clientKey: SelectionKey? = null
            var upstreamKey: SelectionKey? = null
            var pendingToUpstream: ByteBuffer? = null
            var pendingToClient: ByteBuffer? = null
            var clientEof: Boolean = false
            var upstreamEof: Boolean = false
            var halfClosedAtMs: Long = 0L
            var closed: Boolean = false
        }

        private class SideAttachment(val pair: TunnelPair, val isClient: Boolean)

        private val lock = Any()
        private val running = AtomicBoolean(false)
        private val permanentlyShutdown = AtomicBoolean(false)
        private val pending = ConcurrentLinkedQueue<TunnelPair>()
        private val closeAllFlag = AtomicBoolean(false)

        @Volatile
        private var selector: Selector? = null

        @Volatile
        private var relayThread: Thread? = null

        fun ensureStarted(): Boolean {
            if (permanentlyShutdown.get()) return false
            if (running.get() && selector?.isOpen == true) return true
            return synchronized(lock) {
                if (permanentlyShutdown.get()) return@synchronized false
                val existing = selector
                if (running.get() && existing != null && existing.isOpen) return@synchronized true
                val sel = Selector.open()
                selector = sel
                running.set(true)
                val t = Thread({ runSelectorLoop(sel) }, "meta-dpi-relay").apply { isDaemon = true }
                relayThread = t
                t.start()
                true
            }
        }

        fun registerTunnel(clientCh: SocketChannel, upstreamCh: SocketChannel): Boolean {
            if (permanentlyShutdown.get()) return false
            val selToWake = synchronized(lock) {
                if (permanentlyShutdown.get()) return@synchronized null
                val sel = selector
                if (!running.get() || sel == null || !sel.isOpen) return@synchronized null
                pending.add(TunnelPair(clientCh, upstreamCh))
                sel
            } ?: return false
            selToWake.wakeup()
            return true
        }

        fun closeAllTunnels() {
            closeAllFlag.set(true)
            selector?.wakeup()
        }

        fun shutdown() {
            closeAllFlag.set(true)
            val sel = synchronized(lock) {
                permanentlyShutdown.set(true)
                running.set(false)
                val s = selector
                selector = null
                relayThread?.interrupt()
                relayThread = null
                s
            }
            sel?.wakeup()
            runCatching { sel?.close() }
            while (true) {
                val p = pending.poll() ?: break
                closePair(p)
            }
        }

        private fun runSelectorLoop(sel: Selector) {
            val sharedBuf = ByteBuffer.allocate(65_536)
            val active = LinkedHashSet<TunnelPair>(32)
            var lastSweep = System.nanoTime() / 1_000_000L
            try {
                while (running.get() && sel.isOpen) {
                    if (closeAllFlag.compareAndSet(true, false)) {
                        for (p in active.toList()) closePair(p)
                        active.clear()
                        while (true) {
                            val p = pending.poll() ?: break
                            closePair(p)
                        }
                    }
                    while (true) {
                        val next = pending.poll() ?: break
                        try {
                            next.clientKey = next.clientCh.register(sel, SelectionKey.OP_READ, SideAttachment(next, true))
                            next.upstreamKey = next.upstreamCh.register(sel, SelectionKey.OP_READ, SideAttachment(next, false))
                            active.add(next)
                        } catch (_: Throwable) {
                            closePair(next)
                        }
                    }
                    val selected = try {
                        sel.select(1_000L)
                    } catch (_: IOException) {
                        if (!sel.isOpen) break
                        continue
                    } catch (_: Throwable) {
                        break
                    }
                    if (selected > 0) {
                        val iter = sel.selectedKeys().iterator()
                        while (iter.hasNext()) {
                            val key = iter.next()
                            iter.remove()
                            val att = key.attachment() as? SideAttachment ?: continue
                            val pair = att.pair
                            if (pair.closed || !key.isValid) {
                                active.remove(pair)
                                continue
                            }
                            try {
                                if (key.isWritable) handleWritable(pair, att.isClient)
                                if (!pair.closed && key.isValid && key.isReadable) {
                                    handleReadable(pair, att.isClient, sharedBuf)
                                }
                            } catch (_: CancelledKeyException) {
                                closePair(pair)
                            } catch (_: IOException) {
                                closePair(pair)
                            } catch (_: Throwable) {
                                closePair(pair)
                            }
                            if (pair.closed) active.remove(pair)
                        }
                    }
                    val now = System.nanoTime() / 1_000_000L
                    if (now - lastSweep >= 1_000L) {
                        lastSweep = now
                        val iter = active.iterator()
                        while (iter.hasNext()) {
                            val p = iter.next()
                            if (p.closed || !p.clientCh.isOpen || !p.upstreamCh.isOpen ||
                                (p.halfClosedAtMs > 0L && now - p.halfClosedAtMs >= 5_000L)
                            ) {
                                closePair(p)
                                iter.remove()
                            }
                        }
                    }
                }
            } finally {
                for (p in active) closePair(p)
                active.clear()
                while (true) {
                    val p = pending.poll() ?: break
                    closePair(p)
                }
                runCatching { sel.close() }
            }
        }

        private fun handleReadable(pair: TunnelPair, fromClient: Boolean, sharedBuf: ByteBuffer) {
            val srcCh = if (fromClient) pair.clientCh else pair.upstreamCh
            val dstCh = if (fromClient) pair.upstreamCh else pair.clientCh
            val srcKey = if (fromClient) pair.clientKey else pair.upstreamKey
            val dstKey = if (fromClient) pair.upstreamKey else pair.clientKey
            val now = System.nanoTime() / 1_000_000L
            sharedBuf.clear()
            val n = srcCh.read(sharedBuf)
            if (n < 0) {
                if (fromClient) pair.clientEof = true else pair.upstreamEof = true
                if (srcKey != null && srcKey.isValid) {
                    srcKey.interestOps(srcKey.interestOps() and SelectionKey.OP_READ.inv())
                }
                val pendingBuf = if (fromClient) pair.pendingToUpstream else pair.pendingToClient
                if (pendingBuf == null) runCatching { dstCh.socket().shutdownOutput() }
                if (pair.clientEof && pair.upstreamEof && pair.pendingToUpstream == null && pair.pendingToClient == null) {
                    closePair(pair)
                } else if (pair.halfClosedAtMs == 0L) {
                    pair.halfClosedAtMs = now
                }
                return
            }
            if (n == 0) return
            sharedBuf.flip()
            dstCh.write(sharedBuf)
            if (sharedBuf.hasRemaining()) {
                val overflow = ByteBuffer.allocate(sharedBuf.remaining())
                overflow.put(sharedBuf)
                overflow.flip()
                if (fromClient) pair.pendingToUpstream = overflow else pair.pendingToClient = overflow
                if (srcKey != null && srcKey.isValid) srcKey.interestOps(srcKey.interestOps() and SelectionKey.OP_READ.inv())
                if (dstKey != null && dstKey.isValid) dstKey.interestOps(dstKey.interestOps() or SelectionKey.OP_WRITE)
            }
        }

        private fun handleWritable(pair: TunnelPair, dstIsClient: Boolean) {
            val dstCh = if (dstIsClient) pair.clientCh else pair.upstreamCh
            val dstKey = if (dstIsClient) pair.clientKey else pair.upstreamKey
            val srcKey = if (dstIsClient) pair.upstreamKey else pair.clientKey
            val buf = if (dstIsClient) pair.pendingToClient else pair.pendingToUpstream
            if (buf != null) {
                dstCh.write(buf)
                if (buf.hasRemaining()) return
                if (dstIsClient) pair.pendingToClient = null else pair.pendingToUpstream = null
            }
            if (dstKey != null && dstKey.isValid) dstKey.interestOps(dstKey.interestOps() and SelectionKey.OP_WRITE.inv())
            val srcEof = if (dstIsClient) pair.upstreamEof else pair.clientEof
            if (srcEof) {
                runCatching { dstCh.socket().shutdownOutput() }
                if (pair.clientEof && pair.upstreamEof && pair.pendingToUpstream == null && pair.pendingToClient == null) {
                    closePair(pair)
                }
            } else if (srcKey != null && srcKey.isValid) {
                srcKey.interestOps(srcKey.interestOps() or SelectionKey.OP_READ)
            }
        }

        private fun closePair(pair: TunnelPair) {
            if (pair.closed) return
            pair.closed = true
            pair.pendingToClient = null
            pair.pendingToUpstream = null
            runCatching { pair.clientKey?.cancel() }
            runCatching { pair.upstreamKey?.cancel() }
            runCatching { pair.clientCh.close() }
            runCatching { pair.upstreamCh.close() }
        }
    }
}
