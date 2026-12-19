package com.kana.meta.data.storage

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.concurrent.Volatile

enum class DownloadRootStatus(val code: Int) {
    OK_WITH_ENTRIES(1),
    OK_EMPTY(2),
    MISSING(3),
    ACCESS_DENIED(4);

    companion object {
        fun fromNativeCode(code: Int): DownloadRootStatus = when (code) {
            1 -> OK_WITH_ENTRIES
            2 -> OK_EMPTY
            3 -> MISSING
            else -> ACCESS_DENIED
        }

        fun formatErrno(errno: Int): String = when (errno) {
            0 -> "OK"
            1 -> "EPERM (1)"
            2 -> "ENOENT (2)"
            5 -> "EIO (5)"
            13 -> "EACCES (13)"
            16 -> "EBUSY (16)"
            20 -> "ENOTDIR (20)"
            30 -> "EROFS (30)"
            57, 107 -> "ENOTCONN ($errno)"
            else -> "ERRNO ($errno)"
        }
    }
}

data class RootSubdirFingerprint(
    val dirPath: String,
    val dirName: String,
    val mtimeSec: Long,
    val fileSizeBytes: Long = 0L
)

data class RootDirProbeResult(
    val rootPath: String,
    val status: DownloadRootStatus,
    val errno: Int,
    val subdirs: List<RootSubdirFingerprint>
)

data class ScannedLocalFolder(
    val item: LocalGalleryItem,
    val snapshot: LocalLibrarySnapshotEntry
)

data class IncrementalScanResult(
    val entries: List<LocalLibrarySnapshotEntry>,
    val items: List<LocalGalleryItem>,
    val mutated: Boolean,
    val scannedFolderCount: Int,
    val rootProbes: List<RootDirProbeResult> = emptyList(),
    val hadAccessDeniedError: Boolean = false,
    val preservedUnreadableCount: Int = 0
)

class LocalLibraryScanner(
    private val storageTree: StorageTree? = null,
    private val fs: FileSystem = PlatformFs.fileSystem,
    private val archiveCoverRootDirProvider: () -> Path = { PlatformPaths.appSupportDir }
) {
    private val noXmlSentinelsLock = PlatformLock()
    private val noXmlSentinels = LinkedHashMap<String, Long>(256)
    private data class FolderCacheKey(
        val folderPath: String,
        val preferredTitle: TitleType
    )

    private class CachedFolderEntry(
        val folderMtime: Long,
        val nomediaMtime: Long,
        val nomediaLength: Long,
        val item: LocalGalleryItem,
        val snapshot: LocalLibrarySnapshotEntry
    )

    private val cacheLock = PlatformLock()
    private val folderCache = LinkedHashMap<FolderCacheKey, CachedFolderEntry>(512)

    fun invalidateCache(folderPath: String? = null) {
        cacheLock.withLock {
            if (folderPath == null) {
                folderCache.clear()
            } else {
                val iter = folderCache.entries.iterator()
                while (iter.hasNext()) {
                    if (iter.next().key.folderPath == folderPath) {
                        iter.remove()
                    }
                }
            }
        }
    }

    private fun putCachedLocked(key: FolderCacheKey, entry: CachedFolderEntry) {
        folderCache.remove(key)
        folderCache[key] = entry
        while (folderCache.size > MAX_CACHED_FOLDERS) {
            val eldest = folderCache.keys.firstOrNull() ?: break
            folderCache.remove(eldest)
        }
    }

    fun probeRootSubdirs(rootDir: Path): RootDirProbeResult {
        val cleanRoot = rootDir.toString().trimEnd('/', '\\')
        if (PascalEngine.isAvailable && cleanRoot.isNotEmpty()) {
            val raw = PascalEngine.listDownloadRootDirs(cleanRoot.encodeToByteArray())
            if (raw != null && raw.size >= 12) {
                val parsed = decodeRootProbeBuffer(raw, cleanRoot)
                if (parsed != null) {
                    return parsed
                }
            }
        }
        return probeRootSubdirsOkio(rootDir, cleanRoot)
    }

    private fun probeRootSubdirsOkio(rootDir: Path, cleanRoot: String): RootDirProbeResult {
        val rootMeta = try {
            fs.metadataOrNull(rootDir)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: okio.FileNotFoundException) {
            null
        } catch (ioe: okio.IOException) {
            return RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(ioe, 13), emptyList())
        }
        if (rootMeta == null) {
            return RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList())
        }
        if (!rootMeta.isDirectory) {
            return RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 20, emptyList())
        }
        val children = try {
            fs.list(rootDir)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: okio.FileNotFoundException) {
            return RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList())
        } catch (ioe: okio.IOException) {
            return RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(ioe, 13), emptyList())
        }
        val out = ArrayList<RootSubdirFingerprint>(children.size)
        for (child in children) {
            if (child.name.startsWith(".")) continue
            val meta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
            if (!meta.isDirectory) continue
            val mtimeMs = PlatformFs.lastModifiedMillis(child)
            val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L
            val normName = PlatformFs.normalizeUnicodeNfc(child.name)
            val normPath = PlatformFs.normalizeUnicodeNfc(child.toString())
            out.add(
                RootSubdirFingerprint(
                    dirPath = normPath,
                    dirName = normName,
                    mtimeSec = mtimeSec
                )
            )
        }
        return RootDirProbeResult(
            rootPath = cleanRoot,
            status = if (out.isNotEmpty()) DownloadRootStatus.OK_WITH_ENTRIES else DownloadRootStatus.OK_EMPTY,
            errno = 0,
            subdirs = out
        )
    }

    fun listRootSubdirsFast(rootDir: Path): List<RootSubdirFingerprint> {
        return probeRootSubdirs(rootDir).subdirs
    }

    private fun listArchiveFilesInDirs(
        dirs: List<Path>,
        probedRootPaths: MutableSet<String>,
        rootProbesOut: MutableList<RootDirProbeResult>,
        deniedRootPrefixesOut: MutableList<String>
    ): Pair<List<RootSubdirFingerprint>, Boolean> {
        if (dirs.isEmpty()) return emptyList<RootSubdirFingerprint>() to false
        val seenPaths = LinkedHashSet<String>()
        val seenDirs = HashSet<String>(dirs.size * 2)
        val out = ArrayList<RootSubdirFingerprint>()
        var sawDenied = false
        for (dir in dirs) {
            val cleanRoot = dir.toString().trimEnd('/', '\\')
            val canonRoot = runCatching { fs.canonicalize(dir).toString() }.getOrDefault(cleanRoot).trimEnd('/', '\\')
            if (!seenDirs.add(canonRoot)) continue
            val alreadyProbed = cleanRoot in probedRootPaths
            val rootMeta = try {
                fs.metadataOrNull(dir)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: okio.FileNotFoundException) {
                null
            } catch (ioe: okio.IOException) {
                sawDenied = true
                if (cleanRoot.isNotEmpty() && cleanRoot !in deniedRootPrefixesOut) {
                    deniedRootPrefixesOut.add(cleanRoot)
                }
                if (canonRoot.isNotEmpty() && canonRoot != cleanRoot && canonRoot !in deniedRootPrefixesOut) {
                    deniedRootPrefixesOut.add(canonRoot)
                }
                val errCode = classifyFsErrno(ioe, 13)
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, errCode, emptyList()))
                } else {
                    val idx = rootProbesOut.indexOfFirst { it.rootPath.trimEnd('/', '\\') == cleanRoot }
                    if (idx >= 0) {
                        rootProbesOut[idx] = rootProbesOut[idx].copy(status = DownloadRootStatus.ACCESS_DENIED, errno = errCode)
                    }
                }
                continue
            }
            if (rootMeta == null) {
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList()))
                }
                continue
            }
            if (!rootMeta.isDirectory) {
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 20, emptyList()))
                }
                continue
            }
            val children = try {
                fs.list(dir)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                sawDenied = true
                if (cleanRoot.isNotEmpty() && cleanRoot !in deniedRootPrefixesOut) {
                    deniedRootPrefixesOut.add(cleanRoot)
                }
                if (canonRoot.isNotEmpty() && canonRoot != cleanRoot && canonRoot !in deniedRootPrefixesOut) {
                    deniedRootPrefixesOut.add(canonRoot)
                }
                val errCode = classifyFsErrno(t, 13)
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, errCode, emptyList()))
                } else {
                    val idx = rootProbesOut.indexOfFirst { it.rootPath.trimEnd('/', '\\') == cleanRoot }
                    if (idx >= 0) {
                        rootProbesOut[idx] = rootProbesOut[idx].copy(status = DownloadRootStatus.ACCESS_DENIED, errno = errCode)
                    }
                }
                continue
            }
            val dirArchives = ArrayList<RootSubdirFingerprint>()
            for (child in children) {
                val childMeta = runCatching { fs.metadataOrNull(child) }.getOrNull() ?: continue
                if (!childMeta.isRegularFile) continue
                val name = child.name
                if (name.startsWith(".") || name.endsWith(".part", ignoreCase = true) || name.endsWith(".tmp", ignoreCase = true)) continue
                if (!ArchiveDocumentEngine.isSupportedArchiveFileName(name)) continue
                val absPath = PlatformFs.normalizeUnicodeNfc(child.toString())
                val normName = PlatformFs.normalizeUnicodeNfc(name)
                if (seenPaths.add(absPath)) {
                    val mtimeMs = PlatformFs.lastModifiedMillis(child)
                    val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L
                    val fp = RootSubdirFingerprint(
                        dirPath = absPath,
                        dirName = normName,
                        mtimeSec = mtimeSec,
                        fileSizeBytes = (childMeta.size ?: 0L).coerceAtLeast(0L)
                    )
                    out.add(fp)
                    dirArchives.add(fp)
                }
            }
            if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                rootProbesOut.add(
                    RootDirProbeResult(
                        rootPath = cleanRoot,
                        status = if (dirArchives.isNotEmpty()) DownloadRootStatus.OK_WITH_ENTRIES else DownloadRootStatus.OK_EMPTY,
                        errno = 0,
                        subdirs = dirArchives
                    )
                )
            } else if (dirArchives.isNotEmpty()) {
                val idx = rootProbesOut.indexOfFirst { it.rootPath.trimEnd('/', '\\') == cleanRoot }
                if (idx >= 0 && rootProbesOut[idx].status == DownloadRootStatus.OK_EMPTY) {
                    rootProbesOut[idx] = rootProbesOut[idx].copy(status = DownloadRootStatus.OK_WITH_ENTRIES)
                }
            }
        }
        return out to sawDenied
    }

    private fun classifyFsErrno(err: Throwable, defaultErrno: Int = 13): Int {
        val msg = err.message.orEmpty().lowercase()
        return when {
            "permission denied" in msg || "eacces" in msg -> 13
            "operation not permitted" in msg || "eperm" in msg -> 1
            "not connected" in msg || "enotconn" in msg -> 57
            "no such file" in msg || "enoent" in msg -> 2
            "i/o error" in msg || "eio" in msg -> 5
            else -> defaultErrno
        }
    }

    suspend fun scanIncremental(
        downloadDirs: List<Path>,
        existingByPath: Map<String, LocalLibrarySnapshotEntry>,
        preferredTitle: TitleType = TitleType.PRETTY,
        forceFullVerify: Boolean = false,
        skipUnchangedMaterialization: Boolean = false,
        batchSize: Int = PROGRESSIVE_BATCH_SIZE,
        extraArchiveDirs: List<Path> = storageTree?.resolveArchiveCandidateDirs().orEmpty(),
        onBatchProgress: ((List<LocalGalleryItem>, List<LocalLibrarySnapshotEntry>) -> Unit)? = null
    ): IncrementalScanResult = withContext(Dispatchers.IO) {
        val liveFingerprints = ArrayList<RootSubdirFingerprint>(maxOf(existingByPath.size, 64))
        val seenDirPaths = LinkedHashSet<String>()
        val rootProbes = ArrayList<RootDirProbeResult>(downloadDirs.size + extraArchiveDirs.size)
        val deniedRootPrefixes = ArrayList<String>()
        var hadAccessDenied = false
        val probedRootPaths = HashSet<String>(downloadDirs.size + extraArchiveDirs.size + 4)

        for (rootDir in downloadDirs) {
            val probe = probeRootSubdirs(rootDir)
            rootProbes.add(probe)
            val cleanRoot = probe.rootPath.trimEnd('/', '\\')
            probedRootPaths.add(cleanRoot)
            if (probe.status == DownloadRootStatus.ACCESS_DENIED) {
                hadAccessDenied = true
                if (cleanRoot.isNotEmpty() && cleanRoot !in deniedRootPrefixes) {
                    deniedRootPrefixes.add(cleanRoot)
                }
                val canonRoot = runCatching { fs.canonicalize(rootDir).toString() }.getOrDefault(cleanRoot).trimEnd('/', '\\')
                if (canonRoot.isNotEmpty() && canonRoot != cleanRoot && canonRoot !in deniedRootPrefixes) {
                    deniedRootPrefixes.add(canonRoot)
                }
            }
            for (fp in probe.subdirs) {
                if (seenDirPaths.add(fp.dirPath)) {
                    liveFingerprints.add(fp)
                }
            }
        }

        val archiveCandidateDirs = ArrayList<Path>(downloadDirs.size + extraArchiveDirs.size).apply {
            addAll(downloadDirs)
            addAll(extraArchiveDirs)
        }
        val (liveArchiveFingerprints, archiveDenied) = listArchiveFilesInDirs(
            dirs = archiveCandidateDirs,
            probedRootPaths = probedRootPaths,
            rootProbesOut = rootProbes,
            deniedRootPrefixesOut = deniedRootPrefixes
        )
        if (archiveDenied) {
            hadAccessDenied = true
        }

        val livePathSet = HashSet<String>((liveFingerprints.size + liveArchiveFingerprints.size) * 2)
        for (fp in liveFingerprints) {
            livePathSet.add(fp.dirPath)
        }
        for (afp in liveArchiveFingerprints) {
            livePathSet.add(afp.dirPath)
        }

        val unchangedEntries = ArrayList<LocalLibrarySnapshotEntry>(
            maxOf(liveFingerprints.size + liveArchiveFingerprints.size, existingByPath.size)
        )
        val toScanPaths = ArrayList<String>()
        val toScanArchivePaths = ArrayList<String>()
        var preservedUnreadable = 0

        if (deniedRootPrefixes.isNotEmpty() && existingByPath.isNotEmpty()) {
            for ((prevPath, prevEntry) in existingByPath) {
                if (prevPath in livePathSet) continue
                val underDeniedRoot = deniedRootPrefixes.any { prefix ->
                    prevPath.startsWith("$prefix/") || prevPath.startsWith("$prefix\\")
                }
                if (underDeniedRoot) {
                    unchangedEntries.add(prevEntry)
                    livePathSet.add(prevPath)
                    preservedUnreadable++
                }
            }
        }

        var mutated = existingByPath.size != (liveFingerprints.size + liveArchiveFingerprints.size + preservedUnreadable)
        if (!mutated) {
            for (prevPath in existingByPath.keys) {
                if (prevPath !in livePathSet) {
                    mutated = true
                    break
                }
            }
        }

        for (fp in liveFingerprints) {
            val prev = existingByPath[fp.dirPath]
            if (prev != null &&
                !forceFullVerify &&
                prev.dirMtimeSec > 0L &&
                fp.mtimeSec > 0L &&
                prev.dirMtimeSec == fp.mtimeSec &&
                prev.pageRelativeNames.isNotEmpty()
            ) {
                unchangedEntries.add(prev)
            } else {
                toScanPaths.add(fp.dirPath)
                mutated = true
            }
        }

        for (afp in liveArchiveFingerprints) {
            val prev = existingByPath[afp.dirPath]
            val coverOk = prev != null && prev.coverRelativeName.isNotEmpty() && run {
                val cMeta = runCatching { fs.metadataOrNull(prev.coverRelativeName.toPath()) }.getOrNull()
                cMeta?.isRegularFile == true && (cMeta.size ?: 0L) > 0L
            }
            val sizeOk = prev != null && (afp.fileSizeBytes <= 0L || prev.totalSizeBytes == afp.fileSizeBytes)
            if (prev != null &&
                !forceFullVerify &&
                coverOk &&
                sizeOk &&
                prev.dirMtimeSec > 0L &&
                afp.mtimeSec > 0L &&
                prev.dirMtimeSec == afp.mtimeSec &&
                prev.pageRelativeNames.isNotEmpty()
            ) {
                unchangedEntries.add(prev)
            } else {
                toScanArchivePaths.add(afp.dirPath)
                mutated = true
            }
        }

        if (toScanPaths.isEmpty() && toScanArchivePaths.isEmpty()) {
            if (skipUnchangedMaterialization && !mutated && !forceFullVerify) {
                return@withContext IncrementalScanResult(
                    entries = unchangedEntries,
                    items = emptyList(),
                    mutated = false,
                    scannedFolderCount = 0,
                    rootProbes = rootProbes,
                    hadAccessDeniedError = hadAccessDenied,
                    preservedUnreadableCount = preservedUnreadable
                )
            }
            val retainedItems = ArrayList<LocalGalleryItem>(unchangedEntries.size)
            for (entry in unchangedEntries) {
                retainedItems.add(entry.toLocalGalleryItem(preferredTitle))
            }
            val dedup = deduplicateScanned(unchangedEntries, retainedItems)
            return@withContext IncrementalScanResult(
                entries = dedup.first,
                items = dedup.second,
                mutated = mutated,
                scannedFolderCount = 0,
                rootProbes = rootProbes,
                hadAccessDeniedError = hadAccessDenied,
                preservedUnreadableCount = preservedUnreadable
            )
        }

        val effectiveBatch = batchSize.coerceIn(16, 128)
        val probeHeaders = toScanPaths.size <= HEADER_PROBE_FOLDER_THRESHOLD
        val allEntries = ArrayList<LocalLibrarySnapshotEntry>(unchangedEntries.size + toScanPaths.size + toScanArchivePaths.size)
        val allItems = ArrayList<LocalGalleryItem>(unchangedEntries.size + toScanPaths.size + toScanArchivePaths.size)
        for (entry in unchangedEntries) {
            allEntries.add(entry)
            allItems.add(entry.toLocalGalleryItem(preferredTitle))
        }

        var offset = 0
        while (offset < toScanPaths.size) {
            val end = minOf(offset + effectiveBatch, toScanPaths.size)
            val chunkPaths = toScanPaths.subList(offset, end)
            val batchOutcome = scanGalleryDirsBatchInternal(chunkPaths, preferredTitle, probeHeaders = probeHeaders)
            for (rec in batchOutcome.scanned) {
                allEntries.add(rec.snapshot)
                allItems.add(rec.item)
            }
            if (batchOutcome.deniedDirPaths.isNotEmpty()) {
                hadAccessDenied = true
                for (deniedPath in batchOutcome.deniedDirPaths) {
                    val prev = existingByPath[deniedPath]
                    if (prev != null && allEntries.none { it.dirPath == deniedPath }) {
                        allEntries.add(prev)
                        allItems.add(prev.toLocalGalleryItem(preferredTitle))
                        preservedUnreadable++
                    }
                }
            }
            offset = end
            if (onBatchProgress != null && (offset < toScanPaths.size || toScanArchivePaths.isNotEmpty())) {
                val partial = deduplicateScanned(allEntries, allItems)
                onBatchProgress(partial.second, partial.first)
            }
        }

        if (toScanArchivePaths.isNotEmpty()) {
            val coverRoot = archiveCoverRootDirProvider()
            val localSentinels = HashMap<String, Long>(toScanArchivePaths.size * 2)
            noXmlSentinelsLock.withLock { localSentinels.putAll(noXmlSentinels) }
            for (idx in toScanArchivePaths.indices) {
                val archPathStr = toScanArchivePaths[idx]
                val scannedArchive = ArchiveDocumentEngine.scanArchiveFile(
                    archivePath = archPathStr.toPath(),
                    coverRootDir = coverRoot,
                    preferredTitle = preferredTitle,
                    noXmlSentinels = localSentinels,
                    fs = fs
                )
                if (scannedArchive != null) {
                    allItems.add(scannedArchive.first)
                    allEntries.add(scannedArchive.second)
                }
                if (onBatchProgress != null && ((idx + 1) % 16 == 0) && idx + 1 < toScanArchivePaths.size) {
                    val partial = deduplicateScanned(allEntries, allItems)
                    onBatchProgress(partial.second, partial.first)
                }
            }
            noXmlSentinelsLock.withLock {
                if (localSentinels.isNotEmpty()) {
                    noXmlSentinels.putAll(localSentinels)
                    while (noXmlSentinels.size > MAX_NO_XML_SENTINELS) {
                        val eldest = noXmlSentinels.keys.firstOrNull() ?: break
                        noXmlSentinels.remove(eldest)
                    }
                }
            }
        }

        val finalDedup = deduplicateScanned(allEntries, allItems)
        IncrementalScanResult(
            entries = finalDedup.first,
            items = finalDedup.second,
            mutated = true,
            scannedFolderCount = toScanPaths.size + toScanArchivePaths.size,
            rootProbes = rootProbes,
            hadAccessDeniedError = hadAccessDenied,
            preservedUnreadableCount = preservedUnreadable
        )
    }

    suspend fun scanGalleryDirsBatchFast(
        dirPaths: List<String>,
        preferredTitle: TitleType = TitleType.PRETTY,
        probeHeaders: Boolean = false
    ): List<ScannedLocalFolder> = scanGalleryDirsBatchInternal(dirPaths, preferredTitle, probeHeaders).scanned

    private suspend fun scanGalleryDirsBatchInternal(
        dirPaths: List<String>,
        preferredTitle: TitleType = TitleType.PRETTY,
        probeHeaders: Boolean = false
    ): BatchScanOutcome = withContext(Dispatchers.IO) {
        if (dirPaths.isEmpty()) return@withContext BatchScanOutcome(emptyList(), emptyList())
        if (PascalEngine.isAvailable) {
            val nativeParsed = scanGalleryDirsBatchNative(dirPaths, preferredTitle, probeHeaders)
            if (nativeParsed != null) {
                return@withContext nativeParsed
            }
        }
        val out = ArrayList<ScannedLocalFolder>(dirPaths.size)
        val workerCount = minOf(SCAN_WORKERS, dirPaths.size)
        if (workerCount <= 1) {
            for (path in dirPaths) {
                parseLocalFolderDetailed(path.toPath(), preferredTitle, probeHeaders)?.let { out.add(it) }
            }
            return@withContext BatchScanOutcome(out, emptyList())
        }
        val results = arrayOfNulls<ScannedLocalFolder>(dirPaths.size)
        val cursorLock = PlatformLock()
        var nextIdx = 0
        coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Job>(workerCount)
            repeat(workerCount) {
                jobs.add(
                    launch {
                        while (true) {
                            val idx = cursorLock.withLock {
                                val current = nextIdx
                                if (current < dirPaths.size) nextIdx = current + 1
                                current
                            }
                            if (idx >= dirPaths.size) break
                            results[idx] = parseLocalFolderDetailed(dirPaths[idx].toPath(), preferredTitle, probeHeaders)
                        }
                    }
                )
            }
            jobs.joinAll()
        }
        for (res in results) {
            if (res != null) out.add(res)
        }
        BatchScanOutcome(out, emptyList())
    }

    private fun scanGalleryDirsBatchNative(
        dirPaths: List<String>,
        preferredTitle: TitleType,
        probeHeaders: Boolean
    ): BatchScanOutcome? {
        return try {
            val count = dirPaths.size
            val offsets = IntArray(count + 1)
            val buffer = Buffer()
            for (i in 0 until count) {
                offsets[i] = buffer.size.toInt()
                buffer.write(dirPaths[i].encodeToByteArray())
            }
            offsets[count] = buffer.size.toInt()
            val raw = PascalEngine.scanGalleryDirsBatch(
                pathsConcatUtf8 = buffer.readByteArray(),
                pathOffsets = offsets,
                batchCount = count,
                probeHeaders = probeHeaders
            ) ?: return null
            if (raw.size < 4) return null

            val cursor = BinaryReader(raw)
            val batchCount = cursor.readIntLe()
            if (batchCount != count) return null

            val out = ArrayList<ScannedLocalFolder>(count)
            val denied = ArrayList<String>()
            for (i in 0 until batchCount) {
                val flags = cursor.readByte()
                val dirMtimeSec = cursor.readLongLe()
                val nomediaMtimeSec = cursor.readLongLe()
                val totalSizeBytes = cursor.readLongLe().coerceAtLeast(0L)
                val detectedId = cursor.readIntLe()
                val coverNameLen = cursor.readU16Le()
                val explicitCoverName = if (coverNameLen > 0) cursor.readUtf8(coverNameLen) else ""
                val nomediaLen = cursor.readIntLe()
                val nomediaText = if (nomediaLen > 0) cursor.readUtf8(nomediaLen) else ""
                val pageCount = cursor.readIntLe()
                if (pageCount < 0 || pageCount > 32_768) return null

                val pageNums = IntArray(pageCount)
                val pageWidths = IntArray(pageCount)
                val pageHeights = IntArray(pageCount)
                val pageNames = ArrayList<String>(pageCount)
                for (p in 0 until pageCount) {
                    pageNums[p] = cursor.readIntLe()
                    pageWidths[p] = cursor.readU16Le()
                    pageHeights[p] = cursor.readU16Le()
                    val nameLen = cursor.readU16Le()
                    pageNames.add(cursor.readUtf8(nameLen))
                }

                val dirPath = dirPaths[i]
                if ((flags and FLAG_ACCESS_ERROR) != 0 && pageNames.isEmpty()) {
                    denied.add(dirPath)
                    continue
                }
                val validDir = (flags and FLAG_VALID_DIR) != 0
                if (!validDir || pageNames.isEmpty()) continue

                val built = buildScannedFromRaw(
                    dirPath = dirPath,
                    dirMtimeSec = dirMtimeSec,
                    nomediaMtimeSec = nomediaMtimeSec,
                    totalSizeBytes = totalSizeBytes,
                    detectedId = detectedId,
                    explicitCoverName = explicitCoverName,
                    nomediaText = nomediaText,
                    pageNums = pageNums,
                    pageWidths = pageWidths,
                    pageHeights = pageHeights,
                    pageRelativeNames = pageNames,
                    preferredTitle = preferredTitle,
                    nomediaByteLength = nomediaLen.coerceAtLeast(0).toLong()
                )
                out.add(built)
            }
            BatchScanOutcome(out, denied)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildScannedFromRaw(
        dirPath: String,
        dirMtimeSec: Long,
        nomediaMtimeSec: Long,
        totalSizeBytes: Long,
        detectedId: Int,
        explicitCoverName: String,
        nomediaText: String,
        pageNums: IntArray,
        pageWidths: IntArray,
        pageHeights: IntArray,
        pageRelativeNames: List<String>,
        preferredTitle: TitleType,
        nomediaByteLength: Long = nomediaText.encodeToByteArray().size.toLong()
    ): ScannedLocalFolder {
        val folderName = extractFileName(dirPath)
        var metaId = detectedId
        var mediaId = 0
        var uploadMillis = 0L
        var favCount = 0
        var nomediaNumPages = 0
        var titlePretty = folderName
        var titleEnglish = folderName
        var titleJapanese = ""
        var tags = TagList()
        var hasNomedia = false

        val trimmedJson = nomediaText.trim()
        if (trimmedJson.length > 2 && trimmedJson.startsWith("{")) {
            runCatching {
                val json = MetaJson.parseObjectOrNull(trimmedJson)
                if (json != null) {
                    val jsonId = json.optInt("id", -1)
                    if (jsonId > 0) metaId = jsonId
                    mediaId = json.optString("media_id").toIntOrNull() ?: json.optInt("media_id", 0)
                    val rawUpload = json.optLong("upload_date", 0L)
                    uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
                    favCount = json.optInt("num_favorites", 0)
                    nomediaNumPages = json.optInt("num_pages", 0)
                    val imagesPagesArr = json.optObject("images")?.optArray("pages")
                    if (nomediaNumPages <= 0) {
                        nomediaNumPages = imagesPagesArr?.size ?: 0
                    }
                    if (imagesPagesArr != null && imagesPagesArr.isNotEmpty()) {
                        for (idx in pageNums.indices) {
                            if (idx < pageWidths.size && idx < pageHeights.size && (pageWidths[idx] <= 0 || pageHeights[idx] <= 0)) {
                                val jsonIdx = pageNums[idx] - 1
                                if (jsonIdx in 0 until imagesPagesArr.size) {
                                    val pageObj = imagesPagesArr.optObject(jsonIdx)
                                    if (pageObj != null) {
                                        val jw = pageObj.optInt("w", 0)
                                        val jh = pageObj.optInt("h", 0)
                                        if (jw in 1..65535 && jh in 1..65535) {
                                            pageWidths[idx] = jw
                                            pageHeights[idx] = jh
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val titleObj = json.optObject("title")
                    if (titleObj != null) {
                        val p = titleObj.optString("pretty").trim()
                        val e = titleObj.optString("english").trim()
                        val j = titleObj.optString("japanese").trim()
                        if (p.isNotEmpty()) titlePretty = p
                        if (e.isNotEmpty()) titleEnglish = e
                        if (j.isNotEmpty()) titleJapanese = j
                    }

                    val tagArr = json.optArray("tags")
                    if (tagArr != null && tagArr.isNotEmpty()) {
                        val parsedTags = ArrayList<Tag>(tagArr.size)
                        for (t in tagArr.indices) {
                            val obj = tagArr.optObject(t) ?: continue
                            val tid = obj.optInt("id", -1)
                            val tname = obj.optString("name").trim()
                            if (tname.isEmpty()) continue
                            val ttype = TagType.fromSingleName(obj.optString("type"))
                            val tcount = obj.optInt("count", 0)
                            parsedTags.add(Tag(tid, tname, tcount, ttype, TagStatus.DEFAULT))
                        }
                        tags = TagList.fromFlatList(parsedTags)
                    }
                    hasNomedia = true
                }
            }.onFailure { MetaLog.w("Failed parsing .nomedia in $folderName", it) }
        }

        val maxPageNum = if (pageNums.isNotEmpty()) pageNums[pageNums.size - 1] else 0
        val expectedTotal = maxOf(nomediaNumPages, maxPageNum, pageRelativeNames.size)
        val firstPageName = pageRelativeNames.firstOrNull().orEmpty()
        val coverRel = if (pageNums.isNotEmpty() && pageNums[0] == 1) {
            firstPageName
        } else if (explicitCoverName.isNotEmpty()) {
            explicitCoverName
        } else {
            firstPageName
        }

        val snapshot = LocalLibrarySnapshotEntry(
            dirPath = dirPath,
            dirMtimeSec = dirMtimeSec,
            nomediaMtimeSec = nomediaMtimeSec,
            galleryId = metaId,
            mediaId = mediaId,
            uploadDateMillis = uploadMillis,
            favoriteCount = favCount,
            expectedTotalPages = expectedTotal,
            hasNomediaMetadata = hasNomedia,
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            titleJapanese = titleJapanese,
            coverRelativeName = coverRel,
            pageNumbers = pageNums,
            pageRelativeNames = pageRelativeNames,
            tags = tags,
            totalSizeBytes = totalSizeBytes,
            pageWidths = pageWidths,
            pageHeights = pageHeights
        )
        val item = snapshot.toLocalGalleryItem(preferredTitle)
        if (dirMtimeSec > 0L) {
            val cacheKey = FolderCacheKey(dirPath, preferredTitle)
            cacheLock.withLock {
                putCachedLocked(
                    cacheKey,
                    CachedFolderEntry(
                        folderMtime = dirMtimeSec * 1000L,
                        nomediaMtime = nomediaMtimeSec * 1000L,
                        nomediaLength = nomediaByteLength,
                        item = item,
                        snapshot = snapshot
                    )
                )
            }
        }
        return ScannedLocalFolder(item = item, snapshot = snapshot)
    }

    suspend fun scanFolder(
        downloadDir: Path = requireNotNull(storageTree) { "StorageTree required for default downloadFolder" }.downloadFolder,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        if (runCatching { fs.metadataOrNull(downloadDir)?.isDirectory != true }.getOrDefault(true)) {
            return@withContext emptyList()
        }
        val subdirs = listRootSubdirsFast(downloadDir)
        if (subdirs.isEmpty()) return@withContext emptyList()
        val paths = ArrayList<String>(subdirs.size)
        for (fp in subdirs) paths.add(fp.dirPath)
        val out = ArrayList<LocalGalleryItem>(paths.size)
        var offset = 0
        while (offset < paths.size) {
            val end = minOf(offset + PROGRESSIVE_BATCH_SIZE, paths.size)
            val batch = scanGalleryDirsBatchFast(paths.subList(offset, end), preferredTitle)
            for (rec in batch) out.add(rec.item)
            offset = end
        }
        out
    }

    suspend fun scanDirectories(
        downloadDirs: List<Path>,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        val res = scanIncremental(
            downloadDirs = downloadDirs,
            existingByPath = emptyMap(),
            preferredTitle = preferredTitle,
            forceFullVerify = false
        )
        res.items
    }

    fun parseLocalFolder(folder: Path, preferredTitle: TitleType = TitleType.PRETTY): LocalGalleryItem? {
        return parseLocalFolderDetailed(folder, preferredTitle)?.item
    }

    fun parseLocalFolderDetailed(
        folder: Path,
        preferredTitle: TitleType = TitleType.PRETTY,
        probeHeaders: Boolean = false
    ): ScannedLocalFolder? {
        if (runCatching { fs.metadataOrNull(folder)?.isDirectory != true }.getOrDefault(true)) return null
        val folderPath = folder.toString()
        val folderMtime = PlatformFs.lastModifiedMillis(folder)
        val nomediaCandidate = folder / ".nomedia"
        val nomediaMeta = runCatching { fs.metadataOrNull(nomediaCandidate) }.getOrNull()
        val nomediaIsReg = nomediaMeta?.isRegularFile == true
        val nomediaMtime = if (nomediaIsReg) PlatformFs.lastModifiedMillis(nomediaCandidate) else 0L
        val nomediaLength = if (nomediaIsReg) (nomediaMeta?.size ?: 0L) else 0L
        val cacheKey = FolderCacheKey(folderPath, preferredTitle)
        if (!probeHeaders && folderMtime > 0L) {
            val cached = cacheLock.withLock { folderCache[cacheKey] }
            if (cached != null &&
                cached.folderMtime == folderMtime &&
                cached.nomediaMtime == nomediaMtime &&
                cached.nomediaLength == nomediaLength
            ) {
                return ScannedLocalFolder(item = cached.item, snapshot = cached.snapshot)
            }
        }

        val files = runCatching { fs.list(folder) }.getOrNull() ?: return null

        var detectedId = -1
        var nomediaFile: Path? = null
        var nomediaSize = 0L
        var explicitCoverName = ""
        var totalSizeBytes = 0L
        val pageNums = ArrayList<Int>(files.size)
        val pageNames = ArrayList<String>(files.size)
        val pagePaths = ArrayList<Path>(files.size)

        for (file in files) {
            val meta = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: continue
            if (meta.isDirectory) continue
            val name = file.name
            val size = meta.size ?: 0L
            if (name == ".nomedia") {
                nomediaFile = file
                nomediaSize = size
                continue
            }
            val parsedId = StorageTree.parseDotIdFileName(name)
            if (parsedId > 0) {
                detectedId = parsedId
                continue
            }
            val pageNum = parsePageFileNameFast(name)
            if (pageNum > 0 && size > 0L) {
                totalSizeBytes += size
                pageNums.add(pageNum)
                pageNames.add(name)
                pagePaths.add(file)
                continue
            }
            if (explicitCoverName.isEmpty() && isCoverName(name) && size > 0L) {
                explicitCoverName = name
            }
        }

        val count = pageNums.size
        if (count == 0) return null

        val order = IntArray(count) { it }
        sortPageIndices(order, pageNums)

        val sortedNums = IntArray(count)
        val sortedWidths = IntArray(count)
        val sortedHeights = IntArray(count)
        val sortedNames = ArrayList<String>(count)
        for (idx in 0 until count) {
            val origIdx = order[idx]
            sortedNums[idx] = pageNums[origIdx]
            sortedNames.add(pageNames[origIdx])
            if (probeHeaders && idx < 256) {
                val probed = ImageHeaderProber.probeFile(pagePaths[origIdx], fs = fs, verifyTail = false)
                if (probed != null && probed.hasValidDimensions) {
                    sortedWidths[idx] = probed.width.coerceAtMost(65535)
                    sortedHeights[idx] = probed.height.coerceAtMost(65535)
                }
            }
        }

        val nomediaText = if (nomediaFile != null && nomediaSize > 2L) {
            runCatching { fs.read(nomediaFile) { readUtf8() } }.getOrDefault("")
        } else {
            ""
        }

        val built = buildScannedFromRaw(
            dirPath = folderPath,
            dirMtimeSec = if (folderMtime > 0L) folderMtime / 1000L else 0L,
            nomediaMtimeSec = if (nomediaMtime > 0L) nomediaMtime / 1000L else 0L,
            totalSizeBytes = totalSizeBytes,
            detectedId = detectedId,
            explicitCoverName = explicitCoverName,
            nomediaText = nomediaText,
            pageNums = sortedNums,
            pageWidths = sortedWidths,
            pageHeights = sortedHeights,
            pageRelativeNames = sortedNames,
            preferredTitle = preferredTitle
        )
        if (folderMtime > 0L) {
            cacheLock.withLock {
                putCachedLocked(
                    cacheKey,
                    CachedFolderEntry(
                        folderMtime = folderMtime,
                        nomediaMtime = nomediaMtime,
                        nomediaLength = nomediaLength,
                        item = built.item,
                        snapshot = built.snapshot
                    )
                )
            }
        }
        return built
    }

    fun writeNomediaMetadata(folder: Path, detail: GalleryDetail) {
        runCatching {
            PlatformFs.atomicWriteBytes(folder / ".nomedia", encodeNomediaMetadataBytes(detail))
            if (detail.id > 0) {
                val marker = folder / ".${detail.id}"
                if (!fs.exists(marker)) {
                    fs.write(marker) { }
                }
            }
            invalidateCache(folder.toString())
            storageTree?.invalidateDirectoryCache()
        }.onFailure { MetaLog.w("Failed writing .nomedia metadata for ${detail.id}", it) }
    }

    fun countOnDiskPages(folder: Path?): Int {
        if (folder == null) return 0
        if (runCatching { fs.metadataOrNull(folder)?.isDirectory != true }.getOrDefault(true)) return 0
        var count = 0
        val children = runCatching { fs.list(folder) }.getOrDefault(emptyList())
        for (f in children) {
            val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
            if (!meta.isDirectory && (meta.size ?: 0L) > 0L && parsePageFileNameFast(f.name) > 0) {
                count++
            }
        }
        return count
    }

    private fun deduplicateScanned(
        entries: List<LocalLibrarySnapshotEntry>,
        items: List<LocalGalleryItem>
    ): Pair<List<LocalLibrarySnapshotEntry>, List<LocalGalleryItem>> {
        val outEntries = ArrayList<LocalLibrarySnapshotEntry>(entries.size)
        val outItems = ArrayList<LocalGalleryItem>(items.size)
        val seenPaths = HashSet<String>(entries.size * 2)
        val idToIndex = HashMap<Int, Int>(entries.size * 2)

        for (i in entries.indices) {
            val entry = entries[i]
            val item = items[i]
            if (!seenPaths.add(PlatformFs.normalizeUnicodeNfc(entry.dirPath))) continue
            if (item.id > 0) {
                val existingIdx = idToIndex[item.id]
                if (existingIdx != null) {
                    val existing = outItems[existingIdx]
                    if (item.pageFiles.size > existing.pageFiles.size ||
                        (item.pageFiles.size == existing.pageFiles.size && item.hasNomediaMetadata && !existing.hasNomediaMetadata)
                    ) {
                        outEntries[existingIdx] = entry
                        outItems[existingIdx] = item
                    }
                } else {
                    idToIndex[item.id] = outItems.size
                    outEntries.add(entry)
                    outItems.add(item)
                }
            } else {
                outEntries.add(entry)
                outItems.add(item)
            }
        }
        return outEntries to outItems
    }

    private fun decodeRootProbeBuffer(
        raw: ByteArray,
        cleanRoot: String
    ): RootDirProbeResult? {
        return try {
            val reader = BinaryReader(raw)
            val statusCode = reader.readIntLe()
            val errno = reader.readIntLe()
            val count = reader.readIntLe()
            if (statusCode !in 1..4 || count < 0 || count > 200_000) return null
            val out = ArrayList<RootSubdirFingerprint>(count)
            val basePath = cleanRoot.toPath()
            for (i in 0 until count) {
                val nameLen = reader.readU16Le()
                val name = PlatformFs.normalizeUnicodeNfc(reader.readUtf8(nameLen))
                val mtimeSec = reader.readLongLe()
                if (name.isNotEmpty()) {
                    out.add(
                        RootSubdirFingerprint(
                            dirPath = PlatformFs.normalizeUnicodeNfc((basePath / name).toString()),
                            dirName = name,
                            mtimeSec = mtimeSec
                        )
                    )
                }
            }
            RootDirProbeResult(
                rootPath = cleanRoot,
                status = DownloadRootStatus.fromNativeCode(statusCode),
                errno = errno,
                subdirs = out
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun sortPageIndices(order: IntArray, pageNums: ArrayList<Int>) {
        val n = order.size
        if (n <= 1) return
        var sorted = true
        for (i in 1 until n) {
            if (pageNums[order[i]] < pageNums[order[i - 1]]) {
                sorted = false
                break
            }
        }
        if (sorted) return
        if (n <= 32) {
            for (i in 1 until n) {
                val keyIdx = order[i]
                val keyVal = pageNums[keyIdx]
                var j = i - 1
                while (j >= 0 && pageNums[order[j]] > keyVal) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = keyIdx
            }
            return
        }
        val packed = LongArray(n) { i ->
            (pageNums[i].toLong() shl 32) or (i.toLong() and 0xFFFF_FFFFL)
        }
        packed.sort()
        for (i in 0 until n) {
            order[i] = (packed[i] and 0xFFFF_FFFFL).toInt()
        }
    }

    private class BinaryReader(private val buf: ByteArray) {
        private var pos: Int = 0

        fun readByte(): Int {
            if (pos >= buf.size) throw IllegalStateException("EOF")
            return buf[pos++].toInt() and 0xFF
        }

        fun readU16Le(): Int {
            if (pos + 2 > buf.size) throw IllegalStateException("EOF")
            val b0 = buf[pos].toInt() and 0xFF
            val b1 = buf[pos + 1].toInt() and 0xFF
            pos += 2
            return b0 or (b1 shl 8)
        }

        fun readIntLe(): Int {
            if (pos + 4 > buf.size) throw IllegalStateException("EOF")
            val b0 = buf[pos].toInt() and 0xFF
            val b1 = buf[pos + 1].toInt() and 0xFF
            val b2 = buf[pos + 2].toInt() and 0xFF
            val b3 = buf[pos + 3].toInt() and 0xFF
            pos += 4
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }

        fun readLongLe(): Long {
            if (pos + 8 > buf.size) throw IllegalStateException("EOF")
            var acc = 0L
            for (i in 0 until 8) {
                acc = acc or ((buf[pos + i].toLong() and 0xFFL) shl (i * 8))
            }
            pos += 8
            return acc
        }

        fun readUtf8(len: Int): String {
            if (len == 0) return ""
            if (len < 0 || pos + len > buf.size) throw IllegalStateException("EOF")
            val s = buf.decodeToString(startIndex = pos, endIndex = pos + len)
            pos += len
            return s
        }
    }

    private data class BatchScanOutcome(
        val scanned: List<ScannedLocalFolder>,
        val deniedDirPaths: List<String>
    )

    companion object {
        private const val SCAN_WORKERS = 4
        private const val MAX_CACHED_FOLDERS = 4096
        private const val PROGRESSIVE_BATCH_SIZE = 48
        private const val HEADER_PROBE_FOLDER_THRESHOLD = 64
        private const val MAX_NO_XML_SENTINELS = 4096
        private const val FLAG_VALID_DIR = 1
        private const val FLAG_ACCESS_ERROR = 4

        private fun extractFileName(path: String): String {
            val clean = path.trimEnd('/', '\\')
            val slash = maxOf(clean.lastIndexOf('/'), clean.lastIndexOf('\\'))
            return if (slash >= 0 && slash < clean.length - 1) clean.substring(slash + 1) else clean
        }

        fun parsePageFileNameFast(name: String): Int {
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot >= name.length - 1) return -1
            if (!isSupportedImageExt(name, dot + 1)) return -1
            var value = 0
            var nonZeroDigits = 0
            for (i in 0 until dot) {
                val d = name[i] - '0'
                if (d !in 0..9) return -1
                if (d != 0 || nonZeroDigits > 0) {
                    nonZeroDigits++
                    if (nonZeroDigits > 9) return -1
                }
                value = value * 10 + d
            }
            return if (value > 0) value else -1
        }

        private fun isCoverName(name: String): Boolean {
            if (name.length < 9 || name.length > 10) return false
            if (!name.regionMatches(0, "cover.", 0, 6, ignoreCase = true)) return false
            return isSupportedImageExt(name, 6)
        }

        private fun isSupportedImageExt(name: String, extStart: Int): Boolean {
            val extLen = name.length - extStart
            return when (extLen) {
                3 -> name.regionMatches(extStart, "jpg", 0, 3, ignoreCase = true) ||
                    name.regionMatches(extStart, "png", 0, 3, ignoreCase = true) ||
                    name.regionMatches(extStart, "gif", 0, 3, ignoreCase = true)
                4 -> name.regionMatches(extStart, "webp", 0, 4, ignoreCase = true) ||
                    name.regionMatches(extStart, "jpeg", 0, 4, ignoreCase = true)
                else -> false
            }
        }

        fun encodeNomediaMetadataBytes(detail: GalleryDetail): ByteArray {
            val root = buildJsonObject {
                put("id", detail.id)
                put("media_id", detail.mediaId.toString())
                put("upload_date", detail.uploadDateMillis / 1000L)
                put("num_favorites", detail.favoriteCount)
                put("num_pages", detail.pageCount)
                put(
                    "title",
                    buildJsonObject {
                        put("pretty", detail.titlePretty)
                        put("english", detail.titleEnglish)
                        put("japanese", detail.titleJapanese)
                    }
                )
                put(
                    "tags",
                    buildJsonArray {
                        for (tag in detail.tags.allTags) {
                            add(
                                buildJsonObject {
                                    put("id", tag.id)
                                    put("name", tag.name)
                                    put("type", tag.type.single)
                                    put("count", tag.count)
                                }
                            )
                        }
                    }
                )
            }
            return root.toString().encodeToByteArray()
        }
    }
}
