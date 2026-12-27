package com.kana.meta.data.root

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileDescriptor
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

class RootDaemonClient(
    private val appContext: Context,
    private val shellSession: RootShellSession,
    private val allowedRootsProvider: () -> List<String>
) {
    private val ioMutex = Mutex()
    private val reqIdGen = AtomicInteger(1)
    private val rng = SecureRandom()

    @Volatile
    private var socket: LocalSocket? = null

    @Volatile
    private var closed: Boolean = true

    @Volatile
    private var activeSockName: String = ""

    @Volatile
    private var daemonPid: Int = 0

    @Volatile
    private var lastLaunchAttemptMs: Long = 0L

    private fun isConnectedLocked(): Boolean {
        val s = socket ?: return false
        if (closed) return false
        return try {
            s.isConnected && s.fileDescriptor?.valid() == true
        } catch (_: Throwable) {
            false
        }
    }

    fun isConnected(): Boolean = isConnectedLocked()

    fun currentDaemonPid(): Int = daemonPid

    suspend fun ensureStarted(): RootOpResult<RootdPingResponse> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                if (isConnectedLocked()) {
                    val ping = pingLocked()
                    if (ping is RootOpResult.Ok) {
                        return@runSuspendCatching ping
                    }
                    closeSocketLocked()
                }

                val now = System.currentTimeMillis()
                if (now - lastLaunchAttemptMs < 1_000L) {
                    delay(500L)
                }
                lastLaunchAttemptMs = System.currentTimeMillis()

                val stagedPath = stageDaemonBinaryLocked()
                    ?: return@runSuspendCatching RootOpResult.Err(-2, "meta_rootd binary unavailable or SHA-256 mismatch")

                val uid = Process.myUid()
                val pid = Process.myPid()
                val nonceBytes = ByteArray(8).also { rng.nextBytes(it) }
                val nonceHex = nonceBytes.joinToString("") { "%02x".format(it) }
                val sockName = "meta_rootd_${uid}_${nonceHex}"
                if (!RootCommandPolicy.isValidSocketName(sockName)) {
                    return@runSuspendCatching RootOpResult.Err(-22, "Invalid socket name")
                }

                val args = ArrayList<String>(24).apply {
                    add(stagedPath)
                    add("--uid"); add(uid.toString())
                    add("--gid"); add(uid.toString())
                    add("--pid"); add(pid.toString())
                    add("--sock"); add(sockName)
                    add("--cache"); add(appContext.cacheDir.absolutePath)
                    add("--files"); add(appContext.filesDir.absolutePath)
                }
                val roots = allowedRootsProvider()
                    .mapNotNull { root ->
                        val clean = root.trimEnd('/')
                        if (RootCommandPolicy.isValidCleanAbsolutePath(clean)) {
                            listOfNotNull(clean, RootCommandPolicy.mapEmulatedToFuseBypassPath(clean))
                        } else {
                            null
                        }
                    }
                    .flatten()
                    .distinct()
                    .take(16)
                for (r in roots) {
                    args.add("--allow-root")
                    args.add(r)
                }

                val quotedCmd = RootCommandPolicy.buildQuotedCommand(args)
                    ?: return@runSuspendCatching RootOpResult.Err(-22, "Daemon launch args rejected")
                val launchRes = shellSession.execAllowlistedPipeline(
                    commandLine = "nohup $quotedCmd </dev/null >/dev/null 2>&1 &",
                    timeoutMs = 8_000L
                )
                if (launchRes !is RootOpResult.Ok) {
                    return@runSuspendCatching RootOpResult.Err(-5, "Failed to launch meta_rootd")
                }

                var connected = false
                for (attempt in 0 until 20) {
                    delay(50L + attempt * 25L)
                    if (connectSocketLocked(sockName)) {
                        activeSockName = sockName
                        connected = true
                        break
                    }
                }
                if (!connected) {
                    return@runSuspendCatching RootOpResult.Err(-111, "Could not connect to meta_rootd socket")
                }

                val ping = pingLocked()
                if (ping is RootOpResult.Ok) {
                    daemonPid = ping.value.daemonPid
                } else {
                    closeSocketLocked()
                }
                ping
            }.getOrElse { err ->
                closeSocketLocked()
                MetaLog.w("RootDaemonClient.ensureStarted failed: ${err.javaClass.simpleName}: ${err.message}")
                RootOpResult.Err(-5, err.message ?: "Daemon startup failed")
            }
        }
    }

    suspend fun ping(): RootOpResult<RootdPingResponse> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                if (!ensureConnectedLocked()) return@runSuspendCatching RootOpResult.Err(-107, "Daemon not connected")
                pingLocked()
            }.getOrElse { err ->
                closeSocketLocked()
                MetaLog.w("RootDaemonClient.ping failed: ${err.javaClass.simpleName}: ${err.message}")
                RootOpResult.Err(-5, err.message ?: "Daemon ping failed")
            }
        }
    }

    suspend fun shutdown(): Unit = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                if (ensureConnectedLocked()) {
                    transactLocked(RootdOpcodes.OP_SHUTDOWN, ByteArray(0), expectFd = false)
                }
            }
            closeSocketLocked()
            daemonPid = 0
            activeSockName = ""
        }
    }

    suspend fun listRootDirsRaw(fuseBypassDirPath: String): RootOpResult<ByteArray> =
        callSimplePath(RootdOpcodes.OP_LIST_ROOT_DIRS, fuseBypassDirPath) { payload ->
            if (payload.size < 8) return@callSimplePath RootOpResult.Err(-71, "Short dir probe payload")
            val status = ByteBuffer.wrap(payload, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (status != 0) return@callSimplePath RootOpResult.Err(status, "listRootDirs failed ($status)")
            /* Strip leading 4-byte MRD status so buffer matches Pascal/LocalLibraryScanner decode format */
            RootOpResult.Ok(payload.copyOfRange(4, payload.size))
        }

    suspend fun scanGalleryBatch(fuseBypassDirs: List<String>): RootOpResult<List<RootdScannedGalleryRaw>> {
        if (fuseBypassDirs.isEmpty()) return RootOpResult.Ok(emptyList())
        val reqBytes = runSuspendCatching {
            val utf8List = fuseBypassDirs.map { it.toByteArray(Charsets.UTF_8) }
            val totalBytes = 4 + utf8List.sumOf { 2 + it.size }
            if (totalBytes > RootdOpcodes.MAX_PAYLOAD_BYTES) {
                return RootOpResult.Err(-22, "Batch payload exceeds 16 MiB cap")
            }
            val req = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN)
            req.putInt(utf8List.size)
            for (b in utf8List) {
                req.putShort(b.size.toShort())
                req.put(b)
            }
            req.array()
        }.getOrElse { err ->
            MetaLog.w("RootDaemonClient.scanGalleryBatch encode failed: ${err.message}")
            return RootOpResult.Err(-22, err.message ?: "Invalid scan batch")
        }
        return callSimple(RootdOpcodes.OP_SCAN_GALLERY_BATCH, reqBytes) { payload ->
            parseScanBatchResponse(payload)
        }
    }

    suspend fun openFileDescriptorReadOnly(fuseBypassFilePath: String): RootOpResult<ParcelFileDescriptor> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                val reqPayload = RootdFrameCodec.encodePathPayload(fuseBypassFilePath)
                val res = transactWithReconnectLocked(
                    opcode = RootdOpcodes.OP_OPEN_FD_RO,
                    payload = reqPayload,
                    expectFd = true
                ) ?: return@runSuspendCatching RootOpResult.Err(-107, "SCM_RIGHTS transaction failed")
                val (frame, fd) = res
                if (frame.payload.size < 4) {
                    if (fd != null) closeRawFileDescriptor(fd)
                    return@runSuspendCatching RootOpResult.Err(-71, "Short openFd response")
                }
                val status = ByteBuffer.wrap(frame.payload, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (status != 0 || fd == null) {
                    if (fd != null) closeRawFileDescriptor(fd)
                    return@runSuspendCatching RootOpResult.Err(if (status != 0) status else -9, "openFd failed ($status)")
                }
                val pfd = runCatching { ParcelFileDescriptor.dup(fd) }.getOrNull()
                closeRawFileDescriptor(fd)
                if (pfd == null) {
                    RootOpResult.Err(-9, "Failed to wrap passed FD")
                } else {
                    RootOpResult.Ok(pfd)
                }
            }.getOrElse { err ->
                closeSocketLocked()
                MetaLog.w("RootDaemonClient.openFileDescriptorReadOnly failed: ${err.javaClass.simpleName}: ${err.message}")
                RootOpResult.Err(-5, err.message ?: "SCM_RIGHTS open failed")
            }
        }
    }

    suspend fun deleteTree(targetPath: String): RootOpResult<Unit> =
        callStatusOnlyPath(RootdOpcodes.OP_DELETE_TREE, targetPath)

    suspend fun fixOwnership(targetPath: String): RootOpResult<Unit> =
        callStatusOnlyPath(RootdOpcodes.OP_FIX_OWNERSHIP, targetPath)

    suspend fun setIoprio(tid: Int, ioprioValue: Int): RootOpResult<Unit> {
        val req = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(tid)
            .putInt(ioprioValue)
            .array()
        return callStatusOnly(RootdOpcodes.OP_SET_IOPRIO, req)
    }

    suspend fun setOomScoreAdj(score: Int): RootOpResult<Unit> {
        if (!RootCommandPolicy.isValidOomScoreAdj(score)) {
            return RootOpResult.Err(-22, "oom_score_adj out of safe clamp [-100..0]")
        }
        val req = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(score).array()
        return callStatusOnly(RootdOpcodes.OP_SET_OOM_ADJ, req)
    }

    suspend fun mountTmpfs(sizeMb: Int): RootOpResult<Unit> {
        val clamped = RootCommandPolicy.clampTmpfsSizeMb(sizeMb)
        val req = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(clamped).array()
        return callStatusOnly(RootdOpcodes.OP_MOUNT_TMPFS, req)
    }

    suspend fun umountTmpfs(): RootOpResult<Unit> =
        callStatusOnly(RootdOpcodes.OP_UMOUNT_TMPFS, ByteArray(0))

    suspend fun setF2fsCompression(path: String): RootOpResult<Unit> =
        callStatusOnlyPath(RootdOpcodes.OP_F2FS_COMPRESS, path)

    suspend fun mlockFile(path: String): RootOpResult<Unit> =
        callStatusOnlyPath(RootdOpcodes.OP_MLOCK_FILE, path)

    suspend fun munlockAll(): RootOpResult<Unit> =
        callStatusOnly(RootdOpcodes.OP_MUNLOCK_ALL, ByteArray(0))

    suspend fun startNfqueue(
        mode: NfqueueDesyncMode,
        fakeTtl: Int,
        includeQuic: Boolean,
        enableIpv6: Boolean
    ): RootOpResult<Unit> {
        val req = byteArrayOf(
            mode.wireCode,
            fakeTtl.coerceIn(3, 8).toByte(),
            if (includeQuic) 1 else 0,
            if (enableIpv6) 1 else 0
        )
        return callStatusOnly(RootdOpcodes.OP_NFQUEUE_START, req)
    }

    suspend fun stopNfqueue(): RootOpResult<Unit> =
        callStatusOnly(RootdOpcodes.OP_NFQUEUE_STOP, ByteArray(0))

    suspend fun queryNfqueueStatus(): RootOpResult<RootdNfqueueStatus> =
        callSimple(RootdOpcodes.OP_NFQUEUE_STATUS, ByteArray(0)) { payload ->
            if (payload.size < 24) return@callSimple RootOpResult.Err(-71, "Short NFQUEUE status")
            val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            val status = buf.int
            if (status != 0) return@callSimple RootOpResult.Err(status, "NFQUEUE status error $status")
            val running = buf.get().toInt() != 0
            val modeCode = buf.get().toInt() and 0xFF
            val ttl = buf.get().toInt() and 0xFF
            val includeQuic = buf.get().toInt() != 0
            val seen = buf.long
            val desynced = buf.long
            RootOpResult.Ok(
                RootdNfqueueStatus(
                    running = running,
                    modeCode = modeCode,
                    ttl = ttl,
                    includeQuic = includeQuic,
                    packetsSeen = seen,
                    packetsDesynced = desynced
                )
            )
        }

    suspend fun copyLegacyNclientData(): RootOpResult<RootdLegacyCopyResult> =
        callSimple(RootdOpcodes.OP_COPY_LEGACY_DATA, ByteArray(0)) { payload ->
            if (payload.size < 10) return@callSimple RootOpResult.Err(-71, "Short legacy copy response")
            val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            val status = buf.int
            if (status != 0) return@callSimple RootOpResult.Err(status, "Legacy NClientV3 data unavailable ($status)")
            val mask = buf.int
            val pathLen = buf.short.toInt() and 0xFFFF
            if (pathLen <= 0 || buf.remaining() < pathLen) {
                return@callSimple RootOpResult.Err(-71, "Corrupt legacy stage path")
            }
            val pathBytes = ByteArray(pathLen)
            buf.get(pathBytes)
            RootOpResult.Ok(
                RootdLegacyCopyResult(
                    copiedMask = mask,
                    stageDirPath = String(pathBytes, Charsets.UTF_8)
                )
            )
        }

    private suspend fun callStatusOnlyPath(opcode: Int, path: String): RootOpResult<Unit> {
        val encoded = runSuspendCatching { RootdFrameCodec.encodePathPayload(path) }.getOrElse { err ->
            MetaLog.w("RootDaemonClient path encode failed (op=0x${opcode.toString(16)}): ${err.message}")
            return RootOpResult.Err(-22, err.message ?: "Invalid path")
        }
        return callStatusOnly(opcode, encoded)
    }

    private suspend fun <T> callSimplePath(
        opcode: Int,
        path: String,
        parser: (ByteArray) -> RootOpResult<T>
    ): RootOpResult<T> {
        val encoded = runSuspendCatching { RootdFrameCodec.encodePathPayload(path) }.getOrElse { err ->
            MetaLog.w("RootDaemonClient path encode failed (op=0x${opcode.toString(16)}): ${err.message}")
            return RootOpResult.Err(-22, err.message ?: "Invalid path")
        }
        return callSimple(opcode, encoded, parser)
    }

    private suspend fun callStatusOnly(opcode: Int, payload: ByteArray): RootOpResult<Unit> =
        callSimple(opcode, payload) { resp ->
            if (resp.size < 4) return@callSimple RootOpResult.Err(-71, "Short status response")
            val status = ByteBuffer.wrap(resp, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (status == 0) RootOpResult.Ok(Unit)
            else RootOpResult.Err(status, "Daemon op 0x${opcode.toString(16)} failed ($status)")
        }

    private suspend fun <T> callSimple(
        opcode: Int,
        payload: ByteArray,
        parser: (ByteArray) -> RootOpResult<T>
    ): RootOpResult<T> = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                val res = transactWithReconnectLocked(opcode, payload, expectFd = false)
                    ?: return@runSuspendCatching RootOpResult.Err(-107, "Daemon IPC failure")
                parser(res.first.payload)
            }.getOrElse { err ->
                closeSocketLocked()
                MetaLog.w("RootDaemonClient op 0x${opcode.toString(16)} failed: ${err.javaClass.simpleName}: ${err.message}")
                RootOpResult.Err(-5, err.message ?: "Daemon IPC error")
            }
        }
    }

    private fun connectSocketLocked(sockName: String): Boolean {
        closeSocketLocked()
        val sock = LocalSocket(LocalSocket.SOCKET_STREAM)
        val ok = try {
            sock.connect(LocalSocketAddress(sockName, LocalSocketAddress.Namespace.ABSTRACT))
            sock.soTimeout = 15_000
            true
        } catch (_: Throwable) {
            false
        }
        if (ok) {
            socket = sock
            closed = false
            return true
        }
        try {
            sock.close()
        } catch (_: Throwable) {
        }
        closed = true
        return false
    }

    private fun ensureConnectedLocked(): Boolean {
        if (isConnectedLocked()) return true
        val sockName = activeSockName
        if (sockName.isEmpty()) return false
        return connectSocketLocked(sockName)
    }

    private fun transactWithReconnectLocked(
        opcode: Int,
        payload: ByteArray,
        expectFd: Boolean
    ): Pair<RootdFrame, FileDescriptor?>? {
        if (!ensureConnectedLocked()) return null
        val first = transactLocked(opcode, payload, expectFd)
        if (first != null) return first
        if (!ensureConnectedLocked()) return null
        return transactLocked(opcode, payload, expectFd)
    }

    private fun pingLocked(): RootOpResult<RootdPingResponse> {
        val res = transactLocked(RootdOpcodes.OP_PING, ByteArray(0), expectFd = false)
            ?: return RootOpResult.Err(-5, "Ping failed")
        val p = res.first.payload
        if (p.size < 28) return RootOpResult.Err(-71, "Short ping payload")
        val buf = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
        val status = buf.int
        if (status != 0) return RootOpResult.Err(status, "Ping returned $status")
        val version = buf.int
        val pid = buf.int
        val caps = buf.long
        val memMb = buf.int
        val f2fs = buf.get().toInt() != 0
        val nfq = buf.get().toInt() != 0
        val bbr = buf.get().toInt() != 0
        val tfo = buf.get().toInt() != 0
        return RootOpResult.Ok(
            RootdPingResponse(
                daemonVersion = version,
                daemonPid = pid,
                capabilityMask = caps,
                kernelInfo = RootKernelInfo(
                    memTotalMb = memMb,
                    f2fsSupported = f2fs,
                    nfqueueSupported = nfq,
                    bbrSupported = bbr,
                    tcpFastOpenSupported = tfo
                )
            )
        )
    }

    private fun transactLocked(
        opcode: Int,
        payload: ByteArray,
        expectFd: Boolean
    ): Pair<RootdFrame, FileDescriptor?>? {
        val s = socket ?: return null
        val reqId = reqIdGen.getAndIncrement()
        var passedFd: FileDescriptor? = null
        return try {
            val frame = RootdFrameCodec.encodeFrame(opcode, reqId, payload)
            s.outputStream.write(frame)
            s.outputStream.flush()

            val hdrBytes = readExactStream(s.inputStream, RootdOpcodes.HEADER_SIZE) ?: run {
                closeSocketLocked()
                return null
            }
            val ancFds = runCatching { s.ancillaryFileDescriptors }.getOrNull()
            if (ancFds != null && ancFds.isNotEmpty()) {
                if (expectFd) {
                    passedFd = ancFds[0]
                    for (i in 1 until ancFds.size) {
                        runCatching { closeRawFileDescriptor(ancFds[i]) }
                    }
                } else {
                    for (extraFd in ancFds) {
                        runCatching { closeRawFileDescriptor(extraFd) }
                    }
                }
            }
            val hdr = RootdFrameCodec.decodeHeader(hdrBytes)
            if (hdr == null || hdr.reqId != reqId || hdr.opcode != opcode) {
                if (passedFd != null) runCatching { closeRawFileDescriptor(passedFd) }
                closeSocketLocked()
                return null
            }
            val respPayload = if (hdr.payloadLen == 0) {
                ByteArray(0)
            } else {
                readExactStream(s.inputStream, hdr.payloadLen) ?: run {
                    if (passedFd != null) runCatching { closeRawFileDescriptor(passedFd) }
                    closeSocketLocked()
                    return null
                }
            }
            RootdFrame(hdr.opcode, hdr.reqId, respPayload) to passedFd
        } catch (e: CancellationException) {
            if (passedFd != null) closeRawFileDescriptor(passedFd)
            throw e
        } catch (t: Throwable) {
            if (passedFd != null) closeRawFileDescriptor(passedFd)
            MetaLog.w("RootDaemonClient.transactLocked op 0x${opcode.toString(16)} failed: ${t.javaClass.simpleName}: ${t.message}")
            closeSocketLocked()
            null
        }
    }

    private fun readExactStream(input: InputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(out, off, count - off)
            if (n <= 0) return null
            off += n
        }
        return out
    }

    private fun parseScanBatchResponse(payload: ByteArray): RootOpResult<List<RootdScannedGalleryRaw>> {
        if (payload.size < 8) return RootOpResult.Err(-71, "Short scan batch response")
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val status = buf.int
        if (status != 0) return RootOpResult.Err(status, "Batch scan error $status")
        val count = buf.int
        if (count < 0 || count > 4096) return RootOpResult.Err(-71, "Invalid batch count $count")
        val results = ArrayList<RootdScannedGalleryRaw>(count)
        for (i in 0 until count) {
            if (buf.remaining() < 1) return RootOpResult.Err(-71, "Truncated batch entry")
            val exists = buf.get().toInt() != 0
            if (!exists) {
                results.add(
                    RootdScannedGalleryRaw(
                        exists = false,
                        dirMtimeSec = 0L,
                        dotGalleryId = -1,
                        totalBytes = 0L,
                        nomediaBytes = ByteArray(0),
                        pageNames = emptyList(),
                        pageSizes = LongArray(0)
                    )
                )
                continue
            }
            if (buf.remaining() < 28) return RootOpResult.Err(-71, "Truncated gallery header")
            val mtime = buf.long
            val dotId = buf.int
            val totalBytes = buf.long
            val nomediaLen = buf.int
            if (nomediaLen < 0 || nomediaLen > 65536 || buf.remaining() < nomediaLen + 4) {
                return RootOpResult.Err(-71, "Corrupt .nomedia length")
            }
            val nomediaBytes = ByteArray(nomediaLen)
            if (nomediaLen > 0) buf.get(nomediaBytes)
            val pageCount = buf.int
            if (pageCount < 0 || pageCount > 65535) return RootOpResult.Err(-71, "Corrupt page count")
            val names = ArrayList<String>(pageCount)
            val sizes = LongArray(pageCount)
            for (p in 0 until pageCount) {
                if (buf.remaining() < 2) return RootOpResult.Err(-71, "Truncated page name len")
                val nlen = buf.short.toInt() and 0xFFFF
                if (buf.remaining() < nlen + 8) return RootOpResult.Err(-71, "Truncated page entry")
                val nb = ByteArray(nlen)
                buf.get(nb)
                names.add(String(nb, Charsets.UTF_8))
                sizes[p] = buf.long
            }
            results.add(
                RootdScannedGalleryRaw(
                    exists = true,
                    dirMtimeSec = mtime,
                    dotGalleryId = dotId,
                    totalBytes = totalBytes,
                    nomediaBytes = nomediaBytes,
                    pageNames = names,
                    pageSizes = sizes
                )
            )
        }
        return RootOpResult.Ok(results)
    }

    private suspend fun stageDaemonBinaryLocked(): String? {
        val abi = resolvePreferredAbi() ?: return null
        val expectedSha = if (abi == "arm64-v8a") {
            RootdBinaryManifest.ARM64_SHA256
        } else {
            RootdBinaryManifest.ARMV7_SHA256
        }
        if (expectedSha.length != 64) return null

        val assetPath = "bin/$abi/meta_rootd"
        val assetBytes = runCatching {
            appContext.assets.open(assetPath).use { it.readBytes() }
        }.getOrNull() ?: return null

        val actualSha = sha256Hex(assetBytes)
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            return null
        }

        val tempExtract = File(appContext.noBackupFilesDir, "meta_rootd_${abi}.bin")
        val needsWrite = !tempExtract.isFile ||
            tempExtract.length() != assetBytes.size.toLong() ||
            !sha256Hex(tempExtract.readBytes()).equals(expectedSha, ignoreCase = true)
        if (needsWrite) {
            tempExtract.writeBytes(assetBytes)
        }

        val uid = Process.myUid()
        val candidateDirs = listOf("/data/local/tmp", "/dev")
        val targetDir = pickExecutableStageDir(candidateDirs) ?: "/data/local/tmp"
        val privateDir = "$targetDir/.meta_rootd_$uid"
        val tmpPath = "$privateDir/meta_rootd.tmp.${Process.myPid()}"
        val finalPath = "$privateDir/meta_rootd"

        val mkdirCmd = RootCommandPolicy.buildQuotedCommand(listOf("mkdir", "-p", privateDir)) ?: return null
        val chownDirCmd = RootCommandPolicy.buildQuotedCommand(listOf("chown", "0:0", privateDir)) ?: return null
        val chmodDirCmd = RootCommandPolicy.buildQuotedCommand(listOf("chmod", "0700", privateDir)) ?: return null
        val rmTmpCmd = RootCommandPolicy.buildQuotedCommand(listOf("rm", "-f", tmpPath)) ?: return null
        val cpCmd = RootCommandPolicy.buildQuotedCommand(listOf("cp", tempExtract.absolutePath, tmpPath)) ?: return null
        val chownCmd = RootCommandPolicy.buildQuotedCommand(listOf("chown", "0:0", tmpPath)) ?: return null
        val chmodCmd = RootCommandPolicy.buildQuotedCommand(listOf("chmod", "0700", tmpPath)) ?: return null
        val mvCmd = RootCommandPolicy.buildQuotedCommand(listOf("mv", "-f", tmpPath, finalPath)) ?: return null
        val stageRes = shellSession.execAllowlistedPipeline(
            commandLine = "$mkdirCmd && $chownDirCmd && $chmodDirCmd && $rmTmpCmd && $cpCmd && $chownCmd && $chmodCmd && $mvCmd",
            timeoutMs = 8_000L
        )
        if (stageRes !is RootOpResult.Ok || stageRes.value.exitCode != 0) {
            return null
        }
        return finalPath
    }

    private fun pickExecutableStageDir(candidates: List<String>): String? {
        val mountsText = runCatching { File("/proc/mounts").readText() }.getOrDefault("")
        for (dir in candidates) {
            val noexec = mountsText.lineSequence().any { line ->
                val parts = line.split(' ')
                parts.size >= 4 && parts[1] == dir && parts[3].split(',').contains("noexec")
            }
            if (!noexec) return dir
        }
        return null
    }

    private fun resolvePreferredAbi(): String? {
        for (abi in Build.SUPPORTED_ABIS) {
            if (abi == "arm64-v8a" || abi == "armeabi-v7a") {
                return abi
            }
        }
        return null
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append("%02x".format(b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun closeRawFileDescriptor(fd: FileDescriptor) {
        try {
            android.system.Os.close(fd)
        } catch (_: Throwable) {
        }
    }

    private fun closeSocketLocked() {
        val prev = socket
        closed = true
        socket = null
        if (prev != null) {
            try {
                prev.close()
            } catch (_: Throwable) {
            }
        }
    }
}
