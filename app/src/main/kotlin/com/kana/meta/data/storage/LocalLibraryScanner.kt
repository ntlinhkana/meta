package com.kana.meta.data.storage

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.nativebridge.PascalEngine
import com.kana.meta.data.reader.ImageHeaderProber
import java.util.concurrent.ConcurrentHashMap
import com.kana.meta.data.root.RootManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.util.concurrent.atomic.AtomicInteger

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
            107 -> "ENOTCONN (107)"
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
    val preservedUnreadableCount: Int = 0,
    val hadAccessDeniedError: Boolean = false
)

class LocalLibraryScanner(
    private val storageTree: StorageTree? = null,
    private val coverRootDirProvider: () -> File = { File(System.getProperty("java.io.tmpdir") ?: ".") },
    private val rootManager: RootManager? = null
) {
    private val noXmlSentinels = ConcurrentHashMap<String, Long>()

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

    private val cacheLock = Any()
    private val folderCache = object : LinkedHashMap<FolderCacheKey, CachedFolderEntry>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FolderCacheKey, CachedFolderEntry>?): Boolean {
            return size > MAX_CACHED_FOLDERS
        }
    }

    fun invalidateCache(folderPath: String? = null) {
        synchronized(cacheLock) {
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

    fun probeRootSubdirs(rootDir: File): RootDirProbeResult {
        val rootPath = rootDir.absolutePath
        val cleanRoot = rootPath.trimEnd('/', '\\')
        val sep = File.separatorChar
        val rm = rootManager
        if (rm != null && rm.isFuseBypassActive()) {
            val rawRootd = runCatching {
                runBlocking { rm.listDownloadRootDirsViaFuseBypass(rootDir) }
            }.getOrNull()
            if (rawRootd != null && rawRootd.size >= 4) {
                val parsed = decodeRootdDirListBuffer(rawRootd, cleanRoot, sep)
                if (parsed != null) {
                    return parsed
                }
            }
        }
        if (PascalEngine.isAvailable) {
            val raw = PascalEngine.listDownloadRootDirs(cleanRoot.toByteArray(StandardCharsets.UTF_8))
            if (raw != null && raw.size >= 12) {
                val parsed = decodeRootProbeBuffer(raw, cleanRoot, sep)
                if (parsed != null) {
                    return parsed
                }
            }
        }
        return probeRootSubdirsJvm(rootDir, cleanRoot)
    }

    private fun decodeRootdDirListBuffer(
        raw: ByteArray,
        cleanRoot: String,
        sep: Char
    ): RootDirProbeResult? {
        return try {
            val reader = BinaryReader(raw)
            val count = reader.readIntLe()
            if (count < 0 || count > 200_000) return null
            val out = ArrayList<RootSubdirFingerprint>(count)
            for (i in 0 until count) {
                val nameLen = reader.readU16Le()
                val name = reader.readUtf8(nameLen)
                val mtimeSec = reader.readLongLe()
                if (name.isNotEmpty() && !name.startsWith(".")) {
                    out.add(
                        RootSubdirFingerprint(
                            dirPath = "$cleanRoot$sep$name",
                            dirName = name,
                            mtimeSec = mtimeSec
                        )
                    )
                }
            }
            RootDirProbeResult(
                rootPath = cleanRoot,
                status = if (out.isNotEmpty()) DownloadRootStatus.OK_WITH_ENTRIES else DownloadRootStatus.OK_EMPTY,
                errno = 0,
                subdirs = out
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun probeRootSubdirsJvm(rootDir: File, cleanRoot: String): RootDirProbeResult {
        return try {
            Files.newDirectoryStream(rootDir.toPath()).use { stream ->
                val out = ArrayList<RootSubdirFingerprint>()
                for (entryPath in stream) {
                    val child = entryPath.toFile()
                    if (child.isDirectory && !child.name.startsWith(".")) {
                        val mtimeMs = child.lastModified()
                        val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L
                        out.add(
                            RootSubdirFingerprint(
                                dirPath = child.absolutePath,
                                dirName = child.name,
                                mtimeSec = mtimeSec
                            )
                        )
                    }
                }
                RootDirProbeResult(
                    rootPath = cleanRoot,
                    status = if (out.isNotEmpty()) DownloadRootStatus.OK_WITH_ENTRIES else DownloadRootStatus.OK_EMPTY,
                    errno = 0,
                    subdirs = out
                )
            }
        } catch (_: NoSuchFileException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList())
        } catch (_: NotDirectoryException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 20, emptyList())
        } catch (ade: AccessDeniedException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(ade, 13), emptyList())
        } catch (se: SecurityException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(se, 13), emptyList())
        } catch (fse: FileSystemException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(fse, 5), emptyList())
        } catch (die: DirectoryIteratorException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(die.cause ?: die, 5), emptyList())
        } catch (ioe: IOException) {
            RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, classifyFsErrno(ioe, 5), emptyList())
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            val children = runCatching { rootDir.listFiles() }.getOrNull()
            if (children == null) {
                val exists = runCatching { rootDir.exists() }.getOrDefault(false)
                if (!exists) {
                    RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList())
                } else {
                    RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, 13, emptyList())
                }
            } else {
                val out = ArrayList<RootSubdirFingerprint>(children.size)
                for (child in children) {
                    if (child.isDirectory && !child.name.startsWith(".")) {
                        val mtimeMs = child.lastModified()
                        val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L
                        out.add(
                            RootSubdirFingerprint(
                                dirPath = child.absolutePath,
                                dirName = child.name,
                                mtimeSec = mtimeSec
                            )
                        )
                    }
                }
                RootDirProbeResult(
                    rootPath = cleanRoot,
                    status = if (out.isNotEmpty()) DownloadRootStatus.OK_WITH_ENTRIES else DownloadRootStatus.OK_EMPTY,
                    errno = 0,
                    subdirs = out
                )
            }
        }
    }

    fun listRootSubdirsFast(rootDir: File): List<RootSubdirFingerprint> {
        return probeRootSubdirs(rootDir).subdirs
    }

    private fun classifyFsErrno(err: Throwable, defaultErrno: Int): Int {
        val msg = err.message.orEmpty()
        return when {
            err is AccessDeniedException || err is SecurityException -> 13
            msg.contains("ENOTCONN", ignoreCase = true) || msg.contains("not connected", ignoreCase = true) -> 107
            msg.contains("EACCES", ignoreCase = true) || msg.contains("Permission denied", ignoreCase = true) -> 13
            msg.contains("EPERM", ignoreCase = true) -> 1
            else -> defaultErrno
        }
    }

    private fun listArchiveFilesInDirs(
        dirs: List<File>,
        probedRootPaths: MutableSet<String>,
        rootProbesOut: MutableList<RootDirProbeResult>,
        deniedRootPrefixesOut: MutableList<String>
    ): Pair<List<RootSubdirFingerprint>, Boolean> {
        if (dirs.isEmpty()) return emptyList<RootSubdirFingerprint>() to false
        val seenDirs = HashSet<String>(dirs.size * 2)
        val seenPaths = LinkedHashSet<String>()
        val out = ArrayList<RootSubdirFingerprint>()
        var sawDenied = false

        fun recordDenied(cleanRoot: String, dedupKey: String, alreadyProbed: Boolean, errno: Int) {
            sawDenied = true
            if (cleanRoot !in deniedRootPrefixesOut) {
                deniedRootPrefixesOut.add(cleanRoot)
            }
            if (dedupKey.isNotEmpty() && dedupKey != cleanRoot && dedupKey !in deniedRootPrefixesOut) {
                deniedRootPrefixesOut.add(dedupKey)
            }
            if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, errno, emptyList()))
            } else if (alreadyProbed) {
                val idx = rootProbesOut.indexOfFirst { it.rootPath.trimEnd('/', '\\') == cleanRoot }
                if (idx >= 0 && rootProbesOut[idx].status != DownloadRootStatus.ACCESS_DENIED) {
                    rootProbesOut[idx] = RootDirProbeResult(cleanRoot, DownloadRootStatus.ACCESS_DENIED, errno, emptyList())
                }
            }
        }

        for (dir in dirs) {
            val cleanRoot = dir.absolutePath.trimEnd('/', '\\')
            val dedupKey = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath).trimEnd('/', '\\')
            if (!seenDirs.add(dedupKey)) continue
            val alreadyProbed = cleanRoot in probedRootPaths
            val dirArchives = ArrayList<RootSubdirFingerprint>()
            val streamSucceeded = try {
                Files.newDirectoryStream(dir.toPath()).use { stream ->
                    for (entryPath in stream) {
                        val child = entryPath.toFile()
                        if (!child.isFile) continue
                        val name = child.name
                        if (name.startsWith(".") || name.endsWith(".part") || name.endsWith(".tmp")) continue
                        if (!ArchiveDocumentEngine.isSupportedArchiveFileName(name)) continue
                        val absPath = child.absolutePath
                        if (seenPaths.add(absPath)) {
                            val mtimeMs = child.lastModified()
                            val mtimeSec = if (mtimeMs > 0L) mtimeMs / 1000L else 0L
                            val fp = RootSubdirFingerprint(
                                dirPath = absPath,
                                dirName = name,
                                mtimeSec = mtimeSec,
                                fileSizeBytes = child.length().coerceAtLeast(0L)
                            )
                            out.add(fp)
                            dirArchives.add(fp)
                        }
                    }
                }
                true
            } catch (_: NoSuchFileException) {
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList()))
                }
                false
            } catch (_: NotDirectoryException) {
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 20, emptyList()))
                }
                false
            } catch (_: InvalidPathException) {
                if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                    rootProbesOut.add(RootDirProbeResult(cleanRoot, DownloadRootStatus.MISSING, 2, emptyList()))
                }
                false
            } catch (ade: AccessDeniedException) {
                recordDenied(cleanRoot, dedupKey, alreadyProbed, classifyFsErrno(ade, 13))
                false
            } catch (se: SecurityException) {
                recordDenied(cleanRoot, dedupKey, alreadyProbed, classifyFsErrno(se, 13))
                false
            } catch (fse: FileSystemException) {
                recordDenied(cleanRoot, dedupKey, alreadyProbed, classifyFsErrno(fse, 5))
                false
            } catch (die: DirectoryIteratorException) {
                recordDenied(cleanRoot, dedupKey, alreadyProbed, classifyFsErrno(die.cause ?: die, 5))
                false
            } catch (ioe: IOException) {
                recordDenied(cleanRoot, dedupKey, alreadyProbed, classifyFsErrno(ioe, 5))
                false
            }
            if (!streamSucceeded) continue
            if (!alreadyProbed && probedRootPaths.add(cleanRoot)) {
                rootProbesOut.add(
                    RootDirProbeResult(
                        rootPath = cleanRoot,
                        status = if (dirArchives.isNotEmpty()) DownloadRootStatus.OK_WITH_ENTRIES else DownloadRootStatus.OK_EMPTY,
                        errno = 0,
                        subdirs = dirArchives
                    )
                )
            } else if (alreadyProbed && dirArchives.isNotEmpty()) {
                val idx = rootProbesOut.indexOfFirst { it.rootPath.trimEnd('/', '\\') == cleanRoot }
                if (idx >= 0 && rootProbesOut[idx].status == DownloadRootStatus.OK_EMPTY) {
                    rootProbesOut[idx] = rootProbesOut[idx].copy(
                        status = DownloadRootStatus.OK_WITH_ENTRIES
                    )
                }
            }
        }
        return out to sawDenied
    }

    suspend fun scanIncremental(
        downloadDirs: List<File>,
        existingByPath: Map<String, LocalLibrarySnapshotEntry>,
        preferredTitle: TitleType = TitleType.PRETTY,
        forceFullVerify: Boolean = false,
        skipUnchangedMaterialization: Boolean = false,
        batchSize: Int = PROGRESSIVE_BATCH_SIZE,
        extraArchiveDirs: List<File> = storageTree?.resolveArchiveCandidateDirs().orEmpty(),
        onBatchProgress: ((List<LocalGalleryItem>, List<LocalLibrarySnapshotEntry>) -> Unit)? = null
    ): IncrementalScanResult = withContext(Dispatchers.IO) {
        val liveFingerprints = ArrayList<RootSubdirFingerprint>(maxOf(existingByPath.size, 64))
        val seenDirPaths = LinkedHashSet<String>()
        val rootProbes = ArrayList<RootDirProbeResult>(downloadDirs.size)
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
                if (cleanRoot !in deniedRootPrefixes) {
                    deniedRootPrefixes.add(cleanRoot)
                }
                val canonRoot = runCatching { rootDir.canonicalPath }.getOrDefault(cleanRoot).trimEnd('/', '\\')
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

        val archiveCandidateDirs = ArrayList<File>(downloadDirs.size + extraArchiveDirs.size).apply {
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
            val coverOk = prev != null && prev.coverRelativeName.isNotEmpty() &&
                File(prev.coverRelativeName).let { it.isFile && it.length() > 0L }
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
                    preservedUnreadableCount = preservedUnreadable,
                    hadAccessDeniedError = hadAccessDenied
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
                preservedUnreadableCount = preservedUnreadable,
                hadAccessDeniedError = hadAccessDenied
            )
        }

        val effectiveBatch = batchSize.coerceIn(16, 128)
        val totalToScan = toScanPaths.size + toScanArchivePaths.size
        val allEntries = ArrayList<LocalLibrarySnapshotEntry>(unchangedEntries.size + totalToScan)
        val allItems = ArrayList<LocalGalleryItem>(unchangedEntries.size + totalToScan)
        for (entry in unchangedEntries) {
            allEntries.add(entry)
            allItems.add(entry.toLocalGalleryItem(preferredTitle))
        }

        val shouldProbeHeaders = toScanPaths.size <= HEADER_PROBE_MAX_TOTAL_FOLDERS
        var offset = 0
        while (offset < toScanPaths.size) {
            val end = minOf(offset + effectiveBatch, toScanPaths.size)
            val chunkPaths = toScanPaths.subList(offset, end)
            val batchOutcome = scanGalleryDirsBatchOutcome(
                dirPaths = chunkPaths,
                preferredTitle = preferredTitle,
                probeHeaders = shouldProbeHeaders
            )
            for (rec in batchOutcome.scanned) {
                allEntries.add(rec.snapshot)
                allItems.add(rec.item)
            }
            if (batchOutcome.accessDeniedPaths.isNotEmpty()) {
                hadAccessDenied = true
                for (deniedPath in batchOutcome.accessDeniedPaths) {
                    val prev = existingByPath[deniedPath]
                    if (prev != null) {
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
            val scannedArchives = scanArchiveFilesBatch(toScanArchivePaths, preferredTitle)
            for (rec in scannedArchives) {
                allEntries.add(rec.snapshot)
                allItems.add(rec.item)
            }
        }

        val finalDedup = deduplicateScanned(allEntries, allItems)
        IncrementalScanResult(
            entries = finalDedup.first,
            items = finalDedup.second,
            mutated = true,
            scannedFolderCount = totalToScan,
            rootProbes = rootProbes,
            preservedUnreadableCount = preservedUnreadable,
            hadAccessDeniedError = hadAccessDenied
        )
    }

    private suspend fun scanArchiveFilesBatch(
        archivePaths: List<String>,
        preferredTitle: TitleType
    ): List<ScannedLocalFolder> = withContext(Dispatchers.IO) {
        if (archivePaths.isEmpty()) return@withContext emptyList()
        val workerCount = minOf(SCAN_WORKERS, archivePaths.size)
        if (workerCount <= 1) {
            val out = ArrayList<ScannedLocalFolder>(archivePaths.size)
            for (path in archivePaths) {
                parseArchiveFileDetailed(File(path), preferredTitle)?.let(out::add)
            }
            return@withContext out
        }
        val results = arrayOfNulls<ScannedLocalFolder>(archivePaths.size)
        val cursor = AtomicInteger(0)
        coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Job>(workerCount)
            repeat(workerCount) {
                jobs.add(
                    launch {
                        while (true) {
                            val idx = cursor.getAndIncrement()
                            if (idx >= archivePaths.size) break
                            results[idx] = parseArchiveFileDetailed(File(archivePaths[idx]), preferredTitle)
                        }
                    }
                )
            }
            jobs.joinAll()
        }
        val out = ArrayList<ScannedLocalFolder>(archivePaths.size)
        for (res in results) {
            if (res != null) out.add(res)
        }
        out
    }

    private fun parseArchiveFileDetailed(
        archiveFile: File,
        preferredTitle: TitleType
    ): ScannedLocalFolder? {
        if (!archiveFile.isFile || !ArchiveDocumentEngine.isSupportedArchiveFileName(archiveFile.name)) return null
        val path = archiveFile.absolutePath
        val mtime = archiveFile.lastModified()
        val length = archiveFile.length()
        val cacheKey = FolderCacheKey(path, preferredTitle)
        if (mtime > 0L) {
            val cached = synchronized(cacheLock) { folderCache[cacheKey] }
            val coverValid = cached != null && (
                cached.snapshot.coverRelativeName.isEmpty() ||
                    File(cached.snapshot.coverRelativeName).let { it.isFile && it.length() > 0L }
                )
            if (cached != null && coverValid && cached.folderMtime == mtime && cached.nomediaLength == length) {
                return ScannedLocalFolder(item = cached.item, snapshot = cached.snapshot)
            }
        }
        val scanned = ArchiveDocumentEngine.scanArchiveFileSync(
            archiveFile = archiveFile,
            coverRootDir = coverRootDirProvider(),
            preferredTitle = preferredTitle,
            noXmlSentinels = noXmlSentinels
        ) ?: return null
        if (mtime > 0L) {
            synchronized(cacheLock) {
                folderCache[cacheKey] = CachedFolderEntry(
                    folderMtime = mtime,
                    nomediaMtime = mtime,
                    nomediaLength = length,
                    item = scanned.first,
                    snapshot = scanned.second
                )
            }
        }
        return ScannedLocalFolder(item = scanned.first, snapshot = scanned.second)
    }

    private data class BatchScanOutcome(
        val scanned: List<ScannedLocalFolder>,
        val accessDeniedPaths: List<String>
    )

    suspend fun scanGalleryDirsBatchFast(
        dirPaths: List<String>,
        preferredTitle: TitleType = TitleType.PRETTY,
        probeHeaders: Boolean = dirPaths.size <= HEADER_PROBE_MAX_TOTAL_FOLDERS
    ): List<ScannedLocalFolder> = scanGalleryDirsBatchOutcome(dirPaths, preferredTitle, probeHeaders).scanned

    private suspend fun scanGalleryDirsBatchOutcome(
        dirPaths: List<String>,
        preferredTitle: TitleType = TitleType.PRETTY,
        probeHeaders: Boolean = false
    ): BatchScanOutcome = withContext(Dispatchers.IO) {
        if (dirPaths.isEmpty()) return@withContext BatchScanOutcome(emptyList(), emptyList())
        val rm = rootManager
        if (rm != null && rm.isFuseBypassActive() && !probeHeaders) {
            val rootdParsed = com.kana.meta.core.util.runSuspendCatching {
                scanGalleryDirsBatchRootd(rm, dirPaths, preferredTitle)
            }.getOrNull()
            if (rootdParsed != null) {
                return@withContext rootdParsed
            }
        }
        if (PascalEngine.isAvailable) {
            val nativeParsed = scanGalleryDirsBatchNative(dirPaths, preferredTitle, probeHeaders)
            if (nativeParsed != null) {
                return@withContext nativeParsed
            }
        }
        val out = ArrayList<ScannedLocalFolder>(dirPaths.size)
        val denied = ArrayList<String>()
        val workerCount = minOf(SCAN_WORKERS, dirPaths.size)
        if (workerCount <= 1) {
            for (path in dirPaths) {
                val f = File(path)
                val parsed = parseLocalFolderDetailed(f, preferredTitle, probeHeaders)
                if (parsed != null) {
                    out.add(parsed)
                } else if (isFolderUnreadableButPresent(f)) {
                    denied.add(path)
                }
            }
            return@withContext BatchScanOutcome(out, denied)
        }
        val results = arrayOfNulls<ScannedLocalFolder>(dirPaths.size)
        val unreadableFlags = BooleanArray(dirPaths.size)
        val cursor = AtomicInteger(0)
        coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Job>(workerCount)
            repeat(workerCount) {
                jobs.add(
                    launch {
                        while (true) {
                            val idx = cursor.getAndIncrement()
                            if (idx >= dirPaths.size) break
                            val f = File(dirPaths[idx])
                            val parsed = parseLocalFolderDetailed(f, preferredTitle, probeHeaders)
                            results[idx] = parsed
                            if (parsed == null && isFolderUnreadableButPresent(f)) {
                                unreadableFlags[idx] = true
                            }
                        }
                    }
                )
            }
            jobs.joinAll()
        }
        for (i in results.indices) {
            val res = results[i]
            if (res != null) {
                out.add(res)
            } else if (unreadableFlags[i]) {
                denied.add(dirPaths[i])
            }
        }
        BatchScanOutcome(out, denied)
    }

    private fun isFolderUnreadableButPresent(folder: File): Boolean {
        return runCatching {
            folder.exists() && (!folder.canRead() || (folder.isDirectory && folder.listFiles() == null))
        }.getOrDefault(false)
    }

    private suspend fun scanGalleryDirsBatchRootd(
        rm: RootManager,
        dirPaths: List<String>,
        preferredTitle: TitleType
    ): BatchScanOutcome? {
        val rawList = rm.scanGalleryBatchViaFuseBypass(dirPaths.map(::File)) ?: return null
        if (rawList.size != dirPaths.size) return null
        val out = ArrayList<ScannedLocalFolder>(dirPaths.size)
        for (i in dirPaths.indices) {
            val entry = rawList[i]
            if (!entry.exists || entry.pageNames.isEmpty()) continue
            val pageNums = ArrayList<Int>(entry.pageNames.size)
            val validNames = ArrayList<String>(entry.pageNames.size)
            var explicitCover = ""
            for (name in entry.pageNames) {
                val lower = name.lowercase(java.util.Locale.ROOT)
                if (lower.startsWith("cover.") || lower.startsWith("thumb.")) {
                    if (explicitCover.isEmpty()) explicitCover = name
                    continue
                }
                val num = parsePageNumber(name)
                if (num > 0) {
                    pageNums.add(num)
                    validNames.add(name)
                }
            }
            if (validNames.isEmpty()) continue
            val order = IntArray(validNames.size) { it }
            sortPageIndices(order, pageNums)
            val sortedNums = IntArray(order.size) { pageNums[order[it]] }
            val sortedNames = ArrayList<String>(order.size)
            for (idx in order) sortedNames.add(validNames[idx])
            val nomediaText = if (entry.nomediaBytes.isNotEmpty()) {
                String(entry.nomediaBytes, StandardCharsets.UTF_8)
            } else {
                ""
            }
            val built = buildScannedFromRaw(
                dirPath = dirPaths[i],
                dirMtimeSec = entry.dirMtimeSec,
                nomediaMtimeSec = entry.dirMtimeSec,
                totalSizeBytes = entry.totalBytes.coerceAtLeast(0L),
                detectedId = entry.dotGalleryId,
                explicitCoverName = explicitCover,
                nomediaText = nomediaText,
                nomediaByteLength = entry.nomediaBytes.size.toLong(),
                pageNums = sortedNums,
                pageWidths = IntArray(sortedNums.size),
                pageHeights = IntArray(sortedNums.size),
                pageRelativeNames = sortedNames,
                preferredTitle = preferredTitle
            )
            out.add(built)
        }
        return BatchScanOutcome(out, emptyList())
    }

    private fun scanGalleryDirsBatchNative(
        dirPaths: List<String>,
        preferredTitle: TitleType,
        probeHeaders: Boolean
    ): BatchScanOutcome? {
        val count = dirPaths.size
        val offsets = IntArray(count + 1)
        val bytesOut = ByteArrayOutputStream(count * 96)
        for (i in 0 until count) {
            offsets[i] = bytesOut.size()
            val encoded = dirPaths[i].toByteArray(StandardCharsets.UTF_8)
            bytesOut.write(encoded)
        }
        offsets[count] = bytesOut.size()
        val raw = PascalEngine.scanGalleryDirsBatch(
            pathsConcatUtf8 = bytesOut.toByteArray(),
            pathOffsets = offsets,
            probeHeaders = probeHeaders
        ) ?: return null
        if (raw.size < 4) return null

        return try {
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
                    nomediaByteLength = nomediaLen.coerceAtLeast(0).toLong(),
                    pageNums = pageNums,
                    pageWidths = pageWidths,
                    pageHeights = pageHeights,
                    pageRelativeNames = pageNames,
                    preferredTitle = preferredTitle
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
        nomediaByteLength: Long = nomediaText.toByteArray(StandardCharsets.UTF_8).size.toLong(),
        pageNums: IntArray,
        pageWidths: IntArray,
        pageHeights: IntArray,
        pageRelativeNames: List<String>,
        preferredTitle: TitleType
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
                val json = JSONObject(trimmedJson)
                val jsonId = json.optInt("id", -1)
                if (jsonId > 0) metaId = jsonId
                mediaId = json.optString("media_id").toIntOrNull() ?: json.optInt("media_id", 0)
                val rawUpload = json.optLong("upload_date", 0L)
                uploadMillis = if (rawUpload in 1L..9_999_999_999L) rawUpload * 1000L else rawUpload
                favCount = json.optInt("num_favorites", 0)
                nomediaNumPages = json.optInt("num_pages", 0)
                val imagesPagesArr = json.optJSONObject("images")?.optJSONArray("pages")
                if (nomediaNumPages <= 0) {
                    nomediaNumPages = imagesPagesArr?.length() ?: 0
                }
                if (imagesPagesArr != null && imagesPagesArr.length() > 0) {
                    for (i in pageNums.indices) {
                        if (i < pageWidths.size && i < pageHeights.size && (pageWidths[i] <= 0 || pageHeights[i] <= 0)) {
                            val jsonIdx = pageNums[i] - 1
                            if (jsonIdx in 0 until imagesPagesArr.length()) {
                                val pageObj = imagesPagesArr.optJSONObject(jsonIdx)
                                if (pageObj != null) {
                                    val jw = pageObj.optInt("w", 0)
                                    val jh = pageObj.optInt("h", 0)
                                    if (jw in 1..65535 && jh in 1..65535) {
                                        pageWidths[i] = jw
                                        pageHeights[i] = jh
                                    }
                                }
                            }
                        }
                    }
                }

                val titleObj = json.optJSONObject("title")
                if (titleObj != null) {
                    val p = titleObj.optString("pretty").trim()
                    val e = titleObj.optString("english").trim()
                    val j = titleObj.optString("japanese").trim()
                    if (p.isNotEmpty()) titlePretty = p
                    if (e.isNotEmpty()) titleEnglish = e
                    if (j.isNotEmpty()) titleJapanese = j
                }

                val tagArr = json.optJSONArray("tags")
                if (tagArr != null && tagArr.length() > 0) {
                    val parsedTags = ArrayList<Tag>(tagArr.length())
                    for (t in 0 until tagArr.length()) {
                        val obj = tagArr.optJSONObject(t) ?: continue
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
            synchronized(cacheLock) {
                folderCache[cacheKey] = CachedFolderEntry(
                    folderMtime = dirMtimeSec * 1000L,
                    nomediaMtime = nomediaMtimeSec * 1000L,
                    nomediaLength = nomediaByteLength,
                    item = item,
                    snapshot = snapshot
                )
            }
        }
        return ScannedLocalFolder(item = item, snapshot = snapshot)
    }

    suspend fun scanFolder(
        downloadDir: File = requireNotNull(storageTree) { "StorageTree required for default downloadFolder" }.downloadFolder,
        preferredTitle: TitleType = TitleType.PRETTY
    ): List<LocalGalleryItem> = withContext(Dispatchers.IO) {
        if (!downloadDir.isDirectory) return@withContext emptyList()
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
        downloadDirs: List<File>,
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

    fun parseLocalFolder(folder: File, preferredTitle: TitleType = TitleType.PRETTY): LocalGalleryItem? {
        return parseLocalFolderDetailed(folder, preferredTitle)?.item
    }

    fun parseLocalFolderDetailed(
        folder: File,
        preferredTitle: TitleType = TitleType.PRETTY,
        probeHeaders: Boolean = true
    ): ScannedLocalFolder? {
        if (folder.isFile && ArchiveDocumentEngine.isSupportedArchiveFileName(folder.name)) {
            return parseArchiveFileDetailed(folder, preferredTitle)
        }
        if (!folder.isDirectory) return null
        val folderPath = folder.absolutePath
        val folderMtime = folder.lastModified()
        val nomediaCandidate = File(folder, ".nomedia")
        val nomediaMtime = if (nomediaCandidate.isFile) nomediaCandidate.lastModified() else 0L
        val nomediaLength = if (nomediaMtime > 0L) nomediaCandidate.length() else 0L
        val cacheKey = FolderCacheKey(folderPath, preferredTitle)
        if (folderMtime > 0L) {
            val cached = synchronized(cacheLock) { folderCache[cacheKey] }
            if (cached != null &&
                cached.folderMtime == folderMtime &&
                cached.nomediaMtime == nomediaMtime &&
                cached.nomediaLength == nomediaLength
            ) {
                return ScannedLocalFolder(item = cached.item, snapshot = cached.snapshot)
            }
        }

        val files = folder.listFiles() ?: return null

        var detectedId = -1
        var nomediaFile: File? = null
        var explicitCoverName = ""
        var totalSizeBytes = 0L
        val pageNums = ArrayList<Int>(files.size)
        val pageNames = ArrayList<String>(files.size)
        val pageFilesRaw = ArrayList<File>(files.size)

        for (file in files) {
            val name = file.name
            if (name == ".nomedia") {
                if (file.isFile) {
                    nomediaFile = file
                    totalSizeBytes += file.length().coerceAtLeast(0L)
                }
                continue
            }
            val parsedId = parseIdMarker(name)
            if (parsedId > 0) {
                if (file.isFile) detectedId = parsedId
                continue
            }
            val pageNum = parsePageNumber(name)
            if (pageNum > 0 && file.isFile) {
                val len = file.length()
                if (len > 0L) {
                    totalSizeBytes += len
                    pageNums.add(pageNum)
                    pageNames.add(name)
                    pageFilesRaw.add(file)
                }
                continue
            }
            if (explicitCoverName.isEmpty() && isCoverName(name) && file.isFile && file.length() > 0L) {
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
        val shouldProbeJvm = probeHeaders && count <= 256
        for (idx in 0 until count) {
            val origIdx = order[idx]
            sortedNums[idx] = pageNums[origIdx]
            sortedNames.add(pageNames[origIdx])
            if (shouldProbeJvm) {
                val probed = ImageHeaderProber.probeFile(pageFilesRaw[origIdx], verifyTail = false)
                if (probed != null && probed.width in 1..65535 && probed.height in 1..65535) {
                    sortedWidths[idx] = probed.width
                    sortedHeights[idx] = probed.height
                }
            }
        }

        val nomediaText = if (nomediaFile != null && nomediaFile.length() in 3L..(4L * 1024L * 1024L)) {
            runCatching { nomediaFile.readText(StandardCharsets.UTF_8) }.getOrDefault("")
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
            nomediaByteLength = nomediaLength,
            pageNums = sortedNums,
            pageWidths = sortedWidths,
            pageHeights = sortedHeights,
            pageRelativeNames = sortedNames,
            preferredTitle = preferredTitle
        )
        if (folderMtime > 0L) {
            synchronized(cacheLock) {
                folderCache[cacheKey] = CachedFolderEntry(
                    folderMtime = folderMtime,
                    nomediaMtime = nomediaMtime,
                    nomediaLength = nomediaLength,
                    item = built.item,
                    snapshot = built.snapshot
                )
            }
        }
        return built
    }

    fun writeNomediaMetadata(folder: File, detail: GalleryDetail) {
        runCatching {
            val root = JSONObject().apply {
                put("id", detail.id)
                put("media_id", detail.mediaId.toString())
                put("upload_date", detail.uploadDateMillis / 1000L)
                put("num_favorites", detail.favoriteCount)
                put("num_pages", detail.pageCount)
                put(
                    "title",
                    JSONObject().apply {
                        put("pretty", detail.titlePretty)
                        put("english", detail.titleEnglish)
                        put("japanese", detail.titleJapanese)
                    }
                )
                val tagsJson = JSONArray()
                for (tag in detail.tags.allTags) {
                    tagsJson.put(
                        JSONObject().apply {
                            put("id", tag.id)
                            put("name", tag.name)
                            put("type", tag.type.single)
                            put("count", tag.count)
                        }
                    )
                }
                put("tags", tagsJson)
            }
            val nomedia = File(folder, ".nomedia")
            val tmpNomedia = File(folder, ".nomedia.tmp")
            try {
                tmpNomedia.writeText(root.toString(), StandardCharsets.UTF_8)
                if (!tmpNomedia.renameTo(nomedia)) {
                    nomedia.writeText(root.toString(), StandardCharsets.UTF_8)
                    runCatching { tmpNomedia.delete() }
                }
            } catch (t: Throwable) {
                runCatching { tmpNomedia.delete() }
                throw t
            }
            if (detail.id > 0) {
                File(folder, ".${detail.id}").createNewFile()
            }
            invalidateCache(folder.absolutePath)
            storageTree?.invalidateDirectoryCache(folder.parentFile)
        }.onFailure { MetaLog.w("Failed writing .nomedia metadata for ${detail.id}", it) }
    }

    fun countOnDiskPages(folder: File?): Int {
        if (folder == null) return 0
        if (folder.isFile && ArchiveDocumentEngine.isSupportedArchiveFileName(folder.name)) {
            return parseArchiveFileDetailed(folder, TitleType.PRETTY)?.item?.pageFiles?.size ?: 0
        }
        if (!folder.isDirectory) return 0
        val files = folder.listFiles() ?: return 0
        var count = 0
        for (file in files) {
            if (parsePageNumber(file.name) > 0 && file.isFile && file.length() > 0L) {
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
            if (!seenPaths.add(entry.dirPath)) continue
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
        cleanRoot: String,
        sep: Char
    ): RootDirProbeResult? {
        return try {
            val reader = BinaryReader(raw)
            val statusCode = reader.readIntLe()
            val errno = reader.readIntLe()
            val count = reader.readIntLe()
            if (statusCode !in 1..4 || count < 0 || count > 200_000) return null
            val out = ArrayList<RootSubdirFingerprint>(count)
            for (i in 0 until count) {
                val nameLen = reader.readU16Le()
                val name = reader.readUtf8(nameLen)
                val mtimeSec = reader.readLongLe()
                if (name.isNotEmpty()) {
                    out.add(
                        RootSubdirFingerprint(
                            dirPath = "$cleanRoot$sep$name",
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
        } catch (ce: CancellationException) {
            throw ce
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
        java.util.Arrays.sort(packed)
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
            val s = String(buf, pos, len, StandardCharsets.UTF_8)
            pos += len
            return s
        }
    }

    companion object {
        private const val SCAN_WORKERS = 4
        private const val MAX_CACHED_FOLDERS = 4096
        private const val PROGRESSIVE_BATCH_SIZE = 48
        private const val HEADER_PROBE_MAX_TOTAL_FOLDERS = 64
        private const val FLAG_VALID_DIR = 1
        private const val FLAG_ACCESS_ERROR = 4

        private fun extractFileName(path: String): String {
            val clean = path.trimEnd('/', '\\')
            val slash = maxOf(clean.lastIndexOf('/'), clean.lastIndexOf('\\'))
            return if (slash >= 0 && slash < clean.length - 1) clean.substring(slash + 1) else clean
        }

        internal fun parseIdMarker(name: String): Int {
            val len = name.length
            if (len < 2 || len > 10 || name[0] != '.') return -1
            var value = 0
            for (i in 1 until len) {
                val digit = name[i].code - '0'.code
                if (digit !in 0..9) return -1
                if (value > (Int.MAX_VALUE - digit) / 10) return -1
                value = value * 10 + digit
            }
            return if (value > 0) value else -1
        }

        internal fun parsePageNumber(name: String): Int {
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot >= name.length - 1) return -1
            if (!isSupportedImageExt(name, dot + 1)) return -1
            if (dot > 9) return -1
            var value = 0
            for (i in 0 until dot) {
                val digit = name[i].code - '0'.code
                if (digit !in 0..9) return -1
                value = value * 10 + digit
            }
            return if (value > 0) value else -1
        }

        private fun isCoverName(name: String): Boolean {
            if (name.length < 9 || name.length > 10) return false
            if (asciiLower(name[0]) != 'c' ||
                asciiLower(name[1]) != 'o' ||
                asciiLower(name[2]) != 'v' ||
                asciiLower(name[3]) != 'e' ||
                asciiLower(name[4]) != 'r' ||
                name[5] != '.'
            ) {
                return false
            }
            return isSupportedImageExt(name, 6)
        }

        private fun isSupportedImageExt(name: String, extStart: Int): Boolean {
            val extLen = name.length - extStart
            return when (extLen) {
                3 -> matchesIgnoreCase3(name, extStart, 'j', 'p', 'g') ||
                    matchesIgnoreCase3(name, extStart, 'p', 'n', 'g') ||
                    matchesIgnoreCase3(name, extStart, 'g', 'i', 'f')
                4 -> matchesIgnoreCase4(name, extStart, 'w', 'e', 'b', 'p') ||
                    matchesIgnoreCase4(name, extStart, 'j', 'p', 'e', 'g')
                else -> false
            }
        }

        private fun matchesIgnoreCase3(s: String, off: Int, c0: Char, c1: Char, c2: Char): Boolean {
            return asciiLower(s[off]) == c0 &&
                asciiLower(s[off + 1]) == c1 &&
                asciiLower(s[off + 2]) == c2
        }

        private fun matchesIgnoreCase4(s: String, off: Int, c0: Char, c1: Char, c2: Char, c3: Char): Boolean {
            return asciiLower(s[off]) == c0 &&
                asciiLower(s[off + 1]) == c1 &&
                asciiLower(s[off + 2]) == c2 &&
                asciiLower(s[off + 3]) == c3
        }

        private fun asciiLower(c: Char): Char {
            return if (c in 'A'..'Z') (c.code + 32).toChar() else c
        }

        internal fun fileUrlFromPath(absolutePath: String): String {
            val normalized = if (File.separatorChar == '\\') {
                absolutePath.replace('\\', '/')
            } else {
                absolutePath
            }
            val needsLeadingSlash = normalized.isEmpty() || normalized[0] != '/'
            var needsEncode = false
            for (i in normalized.indices) {
                val c = normalized[i]
                if (c <= ' ' || c == '%' || c == '#' || c == '?' || c == '[' || c == ']') {
                    needsEncode = true
                    break
                }
            }
            if (!needsEncode) {
                return if (needsLeadingSlash) "file:///$normalized" else "file://$normalized"
            }
            val sb = StringBuilder(normalized.length + 16)
            sb.append(if (needsLeadingSlash) "file:///" else "file://")
            for (i in normalized.indices) {
                val c = normalized[i]
                when (c) {
                    ' ' -> sb.append("%20")
                    '%' -> sb.append("%25")
                    '#' -> sb.append("%23")
                    '?' -> sb.append("%3F")
                    '[' -> sb.append("%5B")
                    ']' -> sb.append("%5D")
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }
    }
}
