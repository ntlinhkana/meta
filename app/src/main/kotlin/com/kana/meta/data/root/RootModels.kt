package com.kana.meta.data.root

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class PrivilegeTier(val storageKey: Int, val label: String) {
    NONE(0, "Standard (Non-Root)"),
    SHIZUKU(1, "Shizuku / Sui (uid=2000)"),
    ROOT(2, "Root (uid=0)")
}

enum class RootBackendKind(val label: String) {
    NONE("None"),
    SHIZUKU("Shizuku / Sui"),
    MAGISK("Magisk"),
    KERNELSU("KernelSU"),
    APATCH("APatch"),
    GENERIC_SU("Root (su)")
}

enum class NfqueueDesyncMode(val wireCode: Byte, val storageKey: Int, val label: String) {
    SPLIT_SNI(1, 1, "Split SNI"),
    FAKE_BADSUM(2, 2, "Fake Bad Checksum"),
    FAKE_TTL(3, 3, "Fake Low TTL"),
    DISORDER(4, 4, "TCP Disorder"),
    QUIC_SPLIT(5, 5, "QUIC + TLS Split");

    companion object {
        fun fromStorageKey(key: Int): NfqueueDesyncMode {
            return entries.firstOrNull { it.storageKey == key } ?: SPLIT_SNI
        }
    }
}

object RootCapability {
    const val FUSE_BYPASS: Long = 1L shl 0
    const val SCM_RIGHTS_FD: Long = 1L shl 1
    const val IOPRIO_RT: Long = 1L shl 2
    const val ART_COMPILE: Long = 1L shl 3
    const val SILENT_OTA: Long = 1L shl 4
    const val DOZE_WHITELIST: Long = 1L shl 5
    const val OOM_ADJ: Long = 1L shl 6
    const val DATA_MIGRATION: Long = 1L shl 7
    const val TMPFS: Long = 1L shl 8
    const val MLOCK: Long = 1L shl 9
    const val F2FS_COMPRESS: Long = 1L shl 10
    const val FSTRIM: Long = 1L shl 11
    const val NFQUEUE_DPI: Long = 1L shl 12
    const val TCP_BBR: Long = 1L shl 13
    const val TCP_FASTOPEN: Long = 1L shl 14
    const val REFRESH_RATE: Long = 1L shl 15

    const val TOTAL_CAPABILITY_COUNT: Int = 16

    const val SHIZUKU_CAP_MASK: Long =
        ART_COMPILE or SILENT_OTA or DOZE_WHITELIST or REFRESH_RATE

    fun has(mask: Long, flag: Long): Boolean = (mask and flag) == flag

    fun countSupported(mask: Long): Int = java.lang.Long.bitCount(mask and 0xFFFFL)
}

data class RootKernelInfo(
    val memTotalMb: Int = 0,
    val f2fsSupported: Boolean = false,
    val nfqueueSupported: Boolean = false,
    val bbrSupported: Boolean = false,
    val tcpFastOpenSupported: Boolean = false
)

data class RootStatusSnapshot(
    val enabled: Boolean = false,
    val tier: PrivilegeTier = PrivilegeTier.NONE,
    val backend: RootBackendKind = RootBackendKind.NONE,
    val daemonRunning: Boolean = false,
    val daemonPid: Int = 0,
    val capabilityMask: Long = 0L,
    val kernelInfo: RootKernelInfo = RootKernelInfo(),
    val tmpfsActive: Boolean = false,
    val mlockActive: Boolean = false,
    val nfqueueActive: Boolean = false,
    val oomAdjApplied: Int = 0,
    val refreshRateLockedHz: Float = 0f,
    val lastError: String = "",
    val probedAtMs: Long = 0L
) {
    fun supports(capFlag: Long): Boolean = enabled && RootCapability.has(capabilityMask, capFlag)

    val supportedCount: Int
        get() = RootCapability.countSupported(capabilityMask)
}

sealed class RootOpResult<out T> {
    data class Ok<T>(val value: T) : RootOpResult<T>()
    data class Err(val code: Int, val message: String) : RootOpResult<Nothing>()

    val isOk: Boolean get() = this is Ok
    fun getOrNull(): T? = (this as? Ok)?.value
}

data class RootPowerSettings(
    val masterEnabled: Boolean = false,
    val preferShizukuFirst: Boolean = true,
    val fuseBypassEnabled: Boolean = false,
    val scmRightsFdEnabled: Boolean = false,
    val ioprioSeparationEnabled: Boolean = false,
    val autoArtCompileAfterOta: Boolean = false,
    val artUseFullSpeed: Boolean = false,
    val silentOtaInstallEnabled: Boolean = false,
    val silentOtaAllowDowngrade: Boolean = false,
    val dozeExemptEnabled: Boolean = false,
    val activeOomProtectEnabled: Boolean = false,
    val tmpfsScratchEnabled: Boolean = false,
    val tmpfsSizeMb: Int = 128,
    val mlockIndexEnabled: Boolean = false,
    val f2fsCompressEnabled: Boolean = false,
    val tcpTuningEnabled: Boolean = false,
    val savedTcpCongestion: String = "",
    val savedTcpFastOpen: String = "",
    val savedTcpSlowStart: String = "",
    val nfqueueDpiEnabled: Boolean = false,
    val nfqueueDesyncMode: NfqueueDesyncMode = NfqueueDesyncMode.SPLIT_SNI,
    val nfqueueFakeTtl: Int = 5,
    val nfqueueIncludeQuic: Boolean = false,
    val lockMaxRefreshRateEnabled: Boolean = false,
    val savedMinRefreshRate: String = "",
    val savedPeakRefreshRate: String = "",
    val lastArtCompiledStamp: String = ""
)

data class RootdHeader(
    val magic: Int,
    val version: Int,
    val opcode: Int,
    val reqId: Int,
    val payloadLen: Int
)

data class RootdFrame(
    val opcode: Int,
    val reqId: Int,
    val payload: ByteArray
)

data class RootdPingResponse(
    val daemonVersion: Int,
    val daemonPid: Int,
    val capabilityMask: Long,
    val kernelInfo: RootKernelInfo
)

data class RootdNfqueueStatus(
    val running: Boolean,
    val modeCode: Int,
    val ttl: Int,
    val includeQuic: Boolean,
    val packetsSeen: Long,
    val packetsDesynced: Long
)

data class RootdLegacyCopyResult(
    val copiedMask: Int,
    val stageDirPath: String
)

data class RootdScannedGalleryRaw(
    val exists: Boolean,
    val dirMtimeSec: Long,
    val dotGalleryId: Int,
    val totalBytes: Long,
    val nomediaBytes: ByteArray,
    val pageNames: List<String>,
    val pageSizes: LongArray
)

object RootdOpcodes {
    const val MAGIC: Int = 0x4D524431
    const val VERSION: Int = 1
    const val HEADER_SIZE: Int = 16
    const val MAX_PAYLOAD_BYTES: Int = 16 * 1024 * 1024

    const val OP_PING: Int = 0x0001
    const val OP_SHUTDOWN: Int = 0x0002
    const val OP_LIST_ROOT_DIRS: Int = 0x0010
    const val OP_SCAN_GALLERY_BATCH: Int = 0x0011
    const val OP_OPEN_FD_RO: Int = 0x0012
    const val OP_DELETE_TREE: Int = 0x0013
    const val OP_FIX_OWNERSHIP: Int = 0x0014
    const val OP_SET_IOPRIO: Int = 0x0020
    const val OP_SET_OOM_ADJ: Int = 0x0021
    const val OP_MOUNT_TMPFS: Int = 0x0030
    const val OP_UMOUNT_TMPFS: Int = 0x0031
    const val OP_F2FS_COMPRESS: Int = 0x0032
    const val OP_MLOCK_FILE: Int = 0x0033
    const val OP_MUNLOCK_ALL: Int = 0x0034
    const val OP_NFQUEUE_START: Int = 0x0040
    const val OP_NFQUEUE_STOP: Int = 0x0041
    const val OP_NFQUEUE_STATUS: Int = 0x0042
    const val OP_COPY_LEGACY_DATA: Int = 0x0050

    const val IOPRIO_CLASS_RT: Int = 1
    const val IOPRIO_CLASS_BE: Int = 2
    const val IOPRIO_CLASS_IDLE: Int = 3

    fun ioprioValue(ioClass: Int, data: Int): Int {
        return ((ioClass and 0x7) shl 13) or (data and 0x1FFF)
    }
}

object RootdFrameCodec {
    fun encodeHeader(opcode: Int, reqId: Int, payloadLen: Int): ByteArray {
        require(payloadLen in 0..RootdOpcodes.MAX_PAYLOAD_BYTES) {
            "Payload length out of bounds: $payloadLen"
        }
        val buf = ByteBuffer.allocate(RootdOpcodes.HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(RootdOpcodes.MAGIC)
        buf.putShort(RootdOpcodes.VERSION.toShort())
        buf.putShort(opcode.toShort())
        buf.putInt(reqId)
        buf.putInt(payloadLen)
        return buf.array()
    }

    fun decodeHeader(bytes: ByteArray): RootdHeader? {
        if (bytes.size < RootdOpcodes.HEADER_SIZE) return null
        val buf = ByteBuffer.wrap(bytes, 0, RootdOpcodes.HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        val version = buf.short.toInt() and 0xFFFF
        val opcode = buf.short.toInt() and 0xFFFF
        val reqId = buf.int
        val payloadLen = buf.int
        if (magic != RootdOpcodes.MAGIC || version != RootdOpcodes.VERSION) {
            return null
        }
        if (payloadLen < 0 || payloadLen > RootdOpcodes.MAX_PAYLOAD_BYTES) {
            return null
        }
        return RootdHeader(
            magic = magic,
            version = version,
            opcode = opcode,
            reqId = reqId,
            payloadLen = payloadLen
        )
    }

    fun encodeFrame(opcode: Int, reqId: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= RootdOpcodes.MAX_PAYLOAD_BYTES) {
            "Payload length exceeds 16 MiB cap: ${payload.size}"
        }
        val out = ByteArray(RootdOpcodes.HEADER_SIZE + payload.size)
        val hdr = encodeHeader(opcode, reqId, payload.size)
        System.arraycopy(hdr, 0, out, 0, RootdOpcodes.HEADER_SIZE)
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, out, RootdOpcodes.HEADER_SIZE, payload.size)
        }
        return out
    }

    fun decodeFrame(bytes: ByteArray): RootdFrame? {
        val hdr = decodeHeader(bytes) ?: return null
        if (bytes.size != RootdOpcodes.HEADER_SIZE + hdr.payloadLen) return null
        val payload = if (hdr.payloadLen == 0) {
            ByteArray(0)
        } else {
            bytes.copyOfRange(RootdOpcodes.HEADER_SIZE, bytes.size)
        }
        return RootdFrame(opcode = hdr.opcode, reqId = hdr.reqId, payload = payload)
    }

    fun encodePathPayload(path: String): ByteArray {
        val utf8 = path.toByteArray(Charsets.UTF_8)
        require(utf8.isNotEmpty() && utf8.size <= 4095) { "Invalid path byte length" }
        val buf = ByteBuffer.allocate(2 + utf8.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(utf8.size.toShort())
        buf.put(utf8)
        return buf.array()
    }
}

object RootCommandPolicy {
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    private val ART_MODES = setOf("speed-profile", "speed")
    private val REFRESH_RATE_VALUE_REGEX = Regex("^(0(\\.0+)?|\\d{2,3}(\\.\\d{1,6})?|null|delete)$")
    private val TCP_CONGESTION_REGEX = Regex("^[a-z0-9_]{2,24}$")
    private val SOCK_NAME_REGEX = Regex("^[a-zA-Z0-9_.-]{8,96}$")
    private val SHELL_METACHAR_REGEX = Regex("[;&|`\$<>\\r\\n\\u0000]")
    private val ALLOWED_F2FS_EXTENSIONS = setOf("db", "json", "xml")
    private val FORBIDDEN_MEDIA_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "cbz", "zip", "pdf", "lz4")

    fun isSafeControlFree(value: String): Boolean {
        if (value.isEmpty()) return false
        for (ch in value) {
            val code = ch.code
            if (code < 0x20 || code == 0x7F) return false
        }
        return true
    }

    fun isValidCleanAbsolutePath(path: String): Boolean {
        if (path.isEmpty() || !path.startsWith("/") || path.length >= 4096) return false
        if (!isSafeControlFree(path)) return false
        if (SHELL_METACHAR_REGEX.containsMatchIn(path)) return false
        val parts = path.split('/')
        for (segment in parts) {
            if (segment == "..") return false
        }
        return true
    }

    fun isPathUnderPrefix(path: String, prefix: String, strictChild: Boolean): Boolean {
        if (!isValidCleanAbsolutePath(path) || !isValidCleanAbsolutePath(prefix)) return false
        val normPath = path.trimEnd('/').ifEmpty { "/" }
        val normPrefix = prefix.trimEnd('/').ifEmpty { "/" }
        if (normPath == normPrefix) return !strictChild
        if (normPrefix == "/") return normPath.startsWith("/") && normPath.length > 1
        return normPath.startsWith("$normPrefix/")
    }

    fun isStrictChildOfAnyAllowedRoot(path: String, allowedRoots: Collection<String>): Boolean {
        if (!isValidCleanAbsolutePath(path)) return false
        val norm = path.trimEnd('/').ifEmpty { "/" }
        if (norm == "/" || norm == "/data" || norm == "/data/media" || norm == "/data/media/0") {
            return false
        }
        return allowedRoots.any { root ->
            isPathUnderPrefix(norm, root, strictChild = true)
        }
    }

    fun mapEmulatedToFuseBypassPath(path: String): String? {
        if (!isValidCleanAbsolutePath(path)) return null
        val prefix = "/storage/emulated/"
        if (!path.startsWith(prefix)) return null
        val rest = path.substring(prefix.length)
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val userPart = rest.substring(0, slash)
        if (!userPart.all { it.isDigit() }) return null
        return "/data/media/$rest"
    }

    fun isValidPackageName(pkg: String): Boolean {
        return pkg.length in 3..128 && PACKAGE_NAME_REGEX.matches(pkg)
    }

    fun isValidArtMode(mode: String): Boolean {
        return mode in ART_MODES
    }

    fun isValidOomScoreAdj(score: Int): Boolean {
        return score in -100..0
    }

    fun clampTmpfsSizeMb(sizeMb: Int): Int {
        return sizeMb.coerceIn(64, 256)
    }

    fun isValidRefreshRateToken(token: String): Boolean {
        return REFRESH_RATE_VALUE_REGEX.matches(token)
    }

    fun isValidTcpCongestionToken(token: String): Boolean {
        return TCP_CONGESTION_REGEX.matches(token)
    }

    fun isValidSocketName(name: String): Boolean {
        return SOCK_NAME_REGEX.matches(name)
    }

    fun isAllowedF2fsMetadataPath(path: String, appDataDir: String): Boolean {
        if (!isPathUnderPrefix(path, appDataDir, strictChild = true)) return false
        val dot = path.lastIndexOf('.')
        if (dot <= 0 || dot >= path.length - 1) return false
        val ext = path.substring(dot + 1).lowercase()
        if (ext in FORBIDDEN_MEDIA_EXTENSIONS) return false
        return ext in ALLOWED_F2FS_EXTENSIONS
    }

    fun isAllowedApkPath(apkPath: String, appCacheDir: String, appFilesDir: String): Boolean {
        if (!isValidCleanAbsolutePath(apkPath)) return false
        if (!apkPath.endsWith(".apk", ignoreCase = true)) return false
        return isPathUnderPrefix(apkPath, appCacheDir, strictChild = true) ||
            isPathUnderPrefix(apkPath, appFilesDir, strictChild = true)
    }

    fun isDenylistedBackupPrefKey(key: String): Boolean {
        return key.startsWith("meta_root_") || key.startsWith("meta_shizuku_")
    }

    fun shellQuoteStrict(arg: String): String? {
        if (!isSafeControlFree(arg)) return null
        if (SHELL_METACHAR_REGEX.containsMatchIn(arg)) return null
        return "'" + arg.replace("'", "'\\''") + "'"
    }

    fun buildQuotedCommand(tokens: List<String>): String? {
        if (tokens.isEmpty()) return null
        val sb = StringBuilder()
        for (i in tokens.indices) {
            val quoted = shellQuoteStrict(tokens[i]) ?: return null
            if (i > 0) sb.append(' ')
            sb.append(quoted)
        }
        return sb.toString()
    }
}
