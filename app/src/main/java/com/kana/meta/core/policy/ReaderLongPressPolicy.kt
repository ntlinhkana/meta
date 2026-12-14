package com.kana.meta.core.policy

enum class PageImageSourceKind(val badgeLabel: String) {
    LOCAL_FILE("Offline file"),
    DISK_CACHE("Cached / Online"),
    ONLINE_NETWORK("Cached / Online")
}

data class PageSourceResolution(
    val kind: PageImageSourceKind,
    val localFilePath: String?,
    val remoteUrl: String?
) {
    val badgeLabel: String
        get() = kind.badgeLabel
}

object ReaderLongPressPolicy {

    fun shouldCancelLongPress(
        pointerCount: Int,
        displacementPx: Float,
        touchSlopPx: Float,
        isTransformActive: Boolean
    ): Boolean {
        if (pointerCount >= 2) return true
        if (isTransformActive) return true
        return displacementPx > touchSlopPx.coerceAtLeast(0f)
    }

    fun resolveSourcePriority(
        localFileExists: Boolean,
        localPath: String?,
        inDiskCache: Boolean,
        remoteUrl: String?
    ): PageSourceResolution {
        val cleanLocal = localPath?.takeIf { it.isNotBlank() }
        val cleanRemote = remoteUrl?.takeIf { it.isNotBlank() }
        if (localFileExists && cleanLocal != null) {
            return PageSourceResolution(
                kind = PageImageSourceKind.LOCAL_FILE,
                localFilePath = cleanLocal,
                remoteUrl = cleanRemote
            )
        }
        if (inDiskCache && cleanRemote != null) {
            return PageSourceResolution(
                kind = PageImageSourceKind.DISK_CACHE,
                localFilePath = null,
                remoteUrl = cleanRemote
            )
        }
        return PageSourceResolution(
            kind = PageImageSourceKind.ONLINE_NETWORK,
            localFilePath = null,
            remoteUrl = cleanRemote
        )
    }

    fun sniffImageExtension(header: ByteArray?, length: Int): String? {
        if (header == null || length < 4) return null
        if (length >= 3 &&
            header[0] == 0xFF.toByte() &&
            header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
        ) {
            return "jpg"
        }
        if (length >= 8 &&
            header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() &&
            header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() &&
            header[7] == 0x0A.toByte()
        ) {
            return "png"
        }
        if (length >= 6 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == '8'.code.toByte() &&
            (header[4] == '7'.code.toByte() || header[4] == '9'.code.toByte()) &&
            header[5] == 'a'.code.toByte()
        ) {
            return "gif"
        }
        if (length >= 12 &&
            header[0] == 'R'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() &&
            header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() &&
            header[11] == 'P'.code.toByte()
        ) {
            return "webp"
        }
        return null
    }

    fun resolveExtensionAndMime(
        localPath: String?,
        remoteUrl: String?,
        headerBytes: ByteArray? = null,
        headerLength: Int = headerBytes?.size ?: 0
    ): Pair<String, String> {
        val ext = sniffImageExtension(headerBytes, headerLength)
            ?: SavedImageConfig.normalizeExtension(localPath?.takeIf { it.isNotBlank() } ?: remoteUrl)
        val normalizedExt = if (ext == "jpeg") "jpg" else ext
        return normalizedExt to SavedImageConfig.mimeTypeForExtension(normalizedExt)
    }
}
