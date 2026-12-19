package com.kana.meta.data.storage

import com.kana.meta.core.model.AutoBackupFrequency
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.hasKey
import com.kana.meta.core.util.optArray
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optDouble
import com.kana.meta.core.util.optInt
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.archive.ArchiveResumeStore
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.prefs.RandomHistoryCodec
import com.kana.meta.data.prefs.RandomHistoryStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.KeyValueStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.SqliteColumnType
import com.kana.meta.platform.ZipCompression
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okio.BufferedSink
import okio.Path
import okio.buffer
import okio.use

data class BackupOperationResult(
    val success: Boolean,
    val message: String,
    val restoredTables: Int = 0,
    val outputPath: Path? = null
)

data class BackupCategoryCounts(
    val favorites: Int = 0,
    val history: Int = 0,
    val statuses: Int = 0,
    val notesAndBookmarks: Int = 0,
    val insightsDays: Int = 0,
    val archiveResumes: Int = 0,
    val randomRolls: Int = 0
)

data class BackupDiffPreview(
    val sourcePath: Path,
    val displayName: String,
    val sizeBytes: Long,
    val backupCounts: BackupCategoryCounts,
    val deviceCounts: BackupCategoryCounts,
    val hasDatabase: Boolean,
    val hasSettings: Boolean,
    val hasExtensions: Boolean,
    val deleteStagedOnClose: Boolean = false
)

data class BackupInspectResult(
    val success: Boolean,
    val preview: BackupDiffPreview? = null,
    val message: String = ""
)

data class LocalBackupEntry(
    val path: Path,
    val name: String,
    val sizeBytes: Long,
    val modifiedAtMillis: Long,
    val isPreRestoreSnapshot: Boolean,
    val isAutoBackup: Boolean
)

class BackupManager(
    private val database: MetaDatabase,
    private val settingsStore: SettingsStore,
    private val searchHistoryStore: SearchHistoryStore,
    private val storageTree: StorageTree? = null,
    private val archiveResumeStore: ArchiveResumeStore? = null,
    private val randomHistoryStore: RandomHistoryStore? = null,
    private val appSupportDir: Path = PlatformPaths.appSupportDir,
    private val onExtensionFilesImported: (() -> Unit)? = null,
    private val onAfterRestoreExtensions: ((savePathChanged: Boolean) -> Unit)? = null,
    private val onBeforeWriteExtensions: (() -> Unit)? = null
) {
    private val exportedTables = listOf(
        "Gallery",
        "Tags",
        "GalleryTags",
        "Bookmark",
        "Downloads",
        "History",
        "Favorite",
        "FavoriteSyncBaseline",
        "Resume",
        "Status",
        "StatusManga"
    )
    private val exportedTableSet = exportedTables.toHashSet()

    private val extraJsonFileNames = listOf(
        NOTES_BOOKMARKS_FILE,
        READING_ANALYTICS_FILE,
        READER_OVERRIDES_FILE
    )

    fun resolveBackupDirectory(): Path {
        val preferred = storageTree?.let { tree ->
            runCatching {
                tree.ensureDirectories()
                tree.backupFolder
            }.getOrNull()
        }
        val fs = PlatformFs.fileSystem
        if (preferred != null && runCatching { fs.metadataOrNull(preferred)?.isDirectory == true }.getOrDefault(false)) {
            return preferred
        }
        val fallback = appSupportDir / "backups"
        if (!fs.exists(fallback)) {
            runCatching { fs.createDirectories(fallback) }
        }
        return fallback
    }

    fun listLocalBackups(): List<LocalBackupEntry> {
        val fs = PlatformFs.fileSystem
        val seen = LinkedHashSet<String>()
        val entries = ArrayList<LocalBackupEntry>()
        val dirs = buildList {
            storageTree?.let { add(it.backupFolder) }
            add(appSupportDir / "backups")
        }
        for (dir in dirs) {
            val files = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (f in files) {
                val meta = runCatching { fs.metadataOrNull(f) }.getOrNull() ?: continue
                if (!meta.isRegularFile || !f.name.endsWith(".zip", ignoreCase = true)) continue
                val size = meta.size ?: 0L
                if (size <= 32L) continue
                val key = f.toString()
                if (!seen.add(key)) continue
                val name = f.name
                entries.add(
                    LocalBackupEntry(
                        path = f,
                        name = name,
                        sizeBytes = size,
                        modifiedAtMillis = PlatformFs.lastModifiedMillis(f),
                        isPreRestoreSnapshot = name.startsWith(PRE_RESTORE_PREFIX),
                        isAutoBackup = name.startsWith(AUTO_BACKUP_PREFIX)
                    )
                )
            }
        }
        return entries.sortedByDescending { it.modifiedAtMillis }
    }

    suspend fun exportToPath(targetPath: Path): BackupOperationResult = withContext(Dispatchers.IO) {
        val fs = PlatformFs.fileSystem
        val tempDbPath = PlatformPaths.cacheDir / "meta_backup_db_${PlatformTime.currentTimeMillis()}.json"
        val stagePath = targetPath.parent?.let { it / ".${targetPath.name}.${PlatformTime.currentTimeMillis()}.tmp" } ?: targetPath
        try {
            tempDbPath.parent?.let { fs.createDirectories(it) }
            writeDatabaseJsonToFile(tempDbPath)
            val settingsJsonBytes = exportPrefsJson(settingsStore.prefs).toString().encodeToByteArray()
            val scrapedJsonBytes = exportPrefsJson(searchHistoryStore.scrapedTagsPrefs()).toString().encodeToByteArray()
            onBeforeWriteExtensions?.invoke()
            val extensionsBytes = exportMetaExtensionsJson().toString().encodeToByteArray()

            PlatformZip.writeZip(stagePath) { writer ->
                writer.writeEntryFile("Database.json", tempDbPath, ZipCompression.DEFLATE)
                writer.writeEntryBytes("Settings.json", settingsJsonBytes, ZipCompression.DEFLATE)
                writer.writeEntryBytes("ScrapedTags.json", scrapedJsonBytes, ZipCompression.DEFLATE)
                writer.writeEntryBytes(EXTENSIONS_ENTRY_NAME, extensionsBytes, ZipCompression.DEFLATE)
            }
            if (!validateBackupZipFile(stagePath)) {
                throw okio.IOException("Backup ZIP failed post-write integrity validation")
            }
            if (stagePath != targetPath) {
                runCatching { fs.atomicMove(stagePath, targetPath) }.getOrElse {
                    try {
                        if (fs.exists(targetPath)) runCatching { fs.delete(targetPath, mustExist = false) }
                        fs.copy(stagePath, targetPath)
                        runCatching { fs.delete(stagePath, mustExist = false) }
                    } catch (ce: CancellationException) {
                        runCatching { fs.delete(targetPath, mustExist = false) }
                        throw ce
                    } catch (t: Throwable) {
                        runCatching { fs.delete(targetPath, mustExist = false) }
                        throw t
                    }
                }
            }
            BackupOperationResult(
                success = true,
                message = "Backup exported (${exportedTables.size} tables + Meta extensions)",
                restoredTables = exportedTables.size,
                outputPath = targetPath
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Backup export failed", t)
            BackupOperationResult(false, t.message ?: "Backup export failed")
        } finally {
            runCatching { if (fs.exists(tempDbPath)) fs.delete(tempDbPath, mustExist = false) }
            if (stagePath != targetPath && fs.exists(stagePath)) {
                runCatching { fs.delete(stagePath, mustExist = false) }
            }
        }
    }

    suspend fun inspectFromPath(
        sourcePath: Path,
        deleteStagedOnClose: Boolean = sourcePath.name.startsWith("meta_import_")
    ): BackupInspectResult = withContext(Dispatchers.IO) {
        val fs = PlatformFs.fileSystem
        val meta = runCatching { fs.metadataOrNull(sourcePath) }.getOrNull()
        if (meta == null || !meta.isRegularFile || (meta.size ?: 0L) <= 32L) {
            return@withContext BackupInspectResult(false, message = "Backup file is missing, empty, or unreadable")
        }
        val extractDir = PlatformFs.createTempDir("meta_backup_inspect")
        try {
            val extracted = PlatformZip.extractEntriesToDir(
                sourcePath = sourcePath,
                targetDir = extractDir,
                entryNames = setOf("Database.json", "Settings.json", EXTENSIONS_ENTRY_NAME)
            )
            val dbFile = extracted["Database.json"]
            val settingsFile = extracted["Settings.json"]
            val extFile = extracted[EXTENSIONS_ENTRY_NAME]
            if (dbFile == null && settingsFile == null && extFile == null) {
                return@withContext BackupInspectResult(false, message = "Archive contains no valid Meta or NClientV3 backup entries")
            }

            val dbCounts = if (dbFile != null) {
                BackupDatabaseStreamReader.inspectDatabaseCounts(fs, dbFile, exportedTableSet)
            } else {
                BackupDatabaseCounts()
            }
            var extNotesCount = 0
            var extInsightsDays = 0
            var extArchiveResumes = 0
            var extRandomRolls = 0
            if (extFile != null) {
                val rawExt = runCatching { fs.read(extFile) { readUtf8() } }.getOrDefault("")
                MetaJson.parseObjectOrNull(rawExt)?.optObject("files")?.let { filesObj ->
                    extNotesCount = countExtensionArray(filesObj[NOTES_BOOKMARKS_FILE], "items")
                    extInsightsDays = countExtensionArray(filesObj[READING_ANALYTICS_FILE], "days")
                    extArchiveResumes = countExtensionArray(filesObj[ArchiveResumeStore.FILE_NAME], "items")
                    extRandomRolls = countRandomHistoryCount(filesObj[RandomHistoryStore.FILE_NAME])
                }
            }

            val deviceCounts = BackupCategoryCounts(
                favorites = database.getRawFavoriteTableCount(),
                history = database.getHistoryCount(),
                statuses = database.getAssignedStatusMangaCount(),
                notesAndBookmarks = readLocalExtensionArrayCount(NOTES_BOOKMARKS_FILE, "items"),
                insightsDays = readLocalExtensionArrayCount(READING_ANALYTICS_FILE, "days"),
                archiveResumes = archiveResumeStore?.exportEntries()?.size ?: 0,
                randomRolls = randomHistoryStore?.exportItems()?.size ?: 0
            )
            val preview = BackupDiffPreview(
                sourcePath = sourcePath,
                displayName = sourcePath.name,
                sizeBytes = meta.size ?: 0L,
                backupCounts = BackupCategoryCounts(
                    favorites = dbCounts.favorites,
                    history = dbCounts.history,
                    statuses = dbCounts.statusManga,
                    notesAndBookmarks = extNotesCount,
                    insightsDays = extInsightsDays,
                    archiveResumes = extArchiveResumes,
                    randomRolls = extRandomRolls
                ),
                deviceCounts = deviceCounts,
                hasDatabase = dbFile != null,
                hasSettings = settingsFile != null,
                hasExtensions = extFile != null,
                deleteStagedOnClose = deleteStagedOnClose
            )
            BackupInspectResult(success = true, preview = preview)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Backup inspect failed", t)
            BackupInspectResult(false, message = t.message ?: "Invalid or corrupted backup ZIP")
        } finally {
            runCatching { PlatformFs.deleteRecursively(extractDir) }
        }
    }

    fun discardPreview(preview: BackupDiffPreview?) {
        if (preview?.deleteStagedOnClose == true) {
            runCatching { PlatformFs.fileSystem.delete(preview.sourcePath, mustExist = false) }
        }
    }

    suspend fun importFromPath(
        sourcePath: Path,
        mode: BackupRestoreMode = BackupRestoreMode.MERGE,
        createSafetySnapshot: Boolean = !sourcePath.name.startsWith(PRE_RESTORE_PREFIX)
    ): BackupOperationResult {
        return executeConfirmedRestore(
            sourcePath = sourcePath,
            mode = mode,
            createSafetySnapshot = createSafetySnapshot,
            cleanupStagedSource = sourcePath.name.startsWith("meta_import_") && sourcePath.name.endsWith(".zip")
        )
    }

    suspend fun executeConfirmedRestore(
        preview: BackupDiffPreview,
        mode: BackupRestoreMode,
        createSafetySnapshot: Boolean = !preview.sourcePath.name.startsWith(PRE_RESTORE_PREFIX)
    ): BackupOperationResult {
        return executeConfirmedRestore(
            sourcePath = preview.sourcePath,
            mode = mode,
            createSafetySnapshot = createSafetySnapshot,
            cleanupStagedSource = preview.deleteStagedOnClose
        )
    }

    suspend fun executeConfirmedRestore(
        sourcePath: Path,
        mode: BackupRestoreMode = BackupRestoreMode.MERGE,
        createSafetySnapshot: Boolean = true,
        cleanupStagedSource: Boolean = false
    ): BackupOperationResult = withContext(Dispatchers.IO) {
        val fs = PlatformFs.fileSystem
        val extractDir = PlatformFs.createTempDir("meta_backup_extract")
        try {
            val extracted = PlatformZip.extractEntriesToDir(
                sourcePath = sourcePath,
                targetDir = extractDir,
                entryNames = setOf("Database.json", "Settings.json", "ScrapedTags.json", EXTENSIONS_ENTRY_NAME)
            )
            val dbFile = extracted["Database.json"]
            val settingsFile = extracted["Settings.json"]
            val scrapedFile = extracted["ScrapedTags.json"]
            val extensionsFile = extracted[EXTENSIONS_ENTRY_NAME]

            if (dbFile == null && settingsFile == null && scrapedFile == null && extensionsFile == null) {
                return@withContext BackupOperationResult(false, "Backup archive contains no valid Meta backup entries")
            }

            if (createSafetySnapshot && !sourcePath.name.startsWith(PRE_RESTORE_PREFIX)) {
                val safety = exportRollingSnapshot(isPreRestoreSnapshot = true)
                if (!safety.success && mode == BackupRestoreMode.REPLACE) {
                    return@withContext BackupOperationResult(
                        success = false,
                        message = "Pre-restore safety snapshot failed (${safety.message}) — Replace aborted with zero changes"
                    )
                }
            }

            val oldSavePath = settingsStore.current.savePath
            var tableCount = 0
            if (dbFile != null) {
                tableCount = database.runWrite { d ->
                    d.transaction { tx ->
                        val imported = BackupDatabaseStreamReader.importDatabaseFile(
                            fs = fs,
                            dbJsonPath = dbFile,
                            tx = tx,
                            allowedTables = exportedTables,
                            mode = mode
                        )
                        if (mode == BackupRestoreMode.REPLACE) {
                            val statusCount = tx.querySingleInt("SELECT COUNT(*) FROM `Status`") ?: 0
                            if (statusCount == 0) {
                                database.ensureDefaultStatusesInsideTx(tx)
                            }
                        }
                        imported
                    }
                }
            }
            if (settingsFile != null) {
                val settingsText = fs.read(settingsFile) { readUtf8() }
                MetaJson.parseObjectOrNull(settingsText)?.let {
                    importPrefsJson(
                        prefs = settingsStore.prefs,
                        root = it,
                        merge = mode == BackupRestoreMode.MERGE,
                        protectSavePathOnNonReadable = true
                    )
                    settingsStore.refresh()
                }
            }
            if (scrapedFile != null) {
                val scrapedText = fs.read(scrapedFile) { readUtf8() }
                MetaJson.parseObjectOrNull(scrapedText)?.let {
                    importPrefsJson(
                        prefs = searchHistoryStore.scrapedTagsPrefs(),
                        root = it,
                        merge = mode == BackupRestoreMode.MERGE,
                        protectSavePathOnNonReadable = false
                    )
                    searchHistoryStore.refreshScrapedPrefs()
                }
            }
            try {
                onBeforeWriteExtensions?.invoke()
                val extObj = if (extensionsFile != null) {
                    val extText = fs.read(extensionsFile) { readUtf8() }
                    MetaJson.parseObjectOrNull(extText)
                } else {
                    null
                }
                if (extObj != null || mode == BackupRestoreMode.REPLACE) {
                    importMetaExtensionsJson(extObj, mode)
                }
            } finally {
                val savePathChanged = settingsStore.current.savePath != oldSavePath
                onAfterRestoreExtensions?.invoke(savePathChanged)
                onExtensionFilesImported?.invoke()
            }

            val verb = if (mode == BackupRestoreMode.MERGE) "Merged" else "Restored"
            BackupOperationResult(true, "$verb backup ($tableCount tables)", tableCount)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            MetaLog.e("Backup import failed", t)
            BackupOperationResult(false, t.message ?: "Backup import failed")
        } finally {
            runCatching { PlatformFs.deleteRecursively(extractDir) }
            if (cleanupStagedSource) {
                runCatching { if (fs.exists(sourcePath)) fs.delete(sourcePath, mustExist = false) }
            }
        }
    }

    suspend fun createAutoBackupNow(): BackupOperationResult {
        return exportRollingSnapshot(isPreRestoreSnapshot = false)
    }

    suspend fun runAutoBackupIfDue(): BackupOperationResult? {
        val snap = settingsStore.current
        val freq = snap.autoBackupFrequency
        if (freq == AutoBackupFrequency.OFF || freq.intervalMillis <= 0L) return null
        val now = PlatformTime.currentTimeMillis()
        val elapsed = now - snap.lastAutoBackupMillis
        if (snap.lastAutoBackupMillis > 0L && elapsed < freq.intervalMillis) {
            return null
        }
        return exportRollingSnapshot(isPreRestoreSnapshot = false)
    }

    private suspend fun exportRollingSnapshot(isPreRestoreSnapshot: Boolean): BackupOperationResult {
        val dir = resolveBackupDirectory()
        val prefix = if (isPreRestoreSnapshot) PRE_RESTORE_PREFIX else AUTO_BACKUP_PREFIX
        val seq = rollingCounterLock.withLock {
            rollingSeq = (rollingSeq + 1L) % 1000L
            rollingSeq
        }
        val stamp = "${PlatformTime.currentTimeMillis()}_${seq.toString().padStart(3, '0')}"
        val outPath = dir / "${prefix}${stamp}.zip"
        val res = exportToPath(outPath)
        if (res.success) {
            pruneRollingBackups(
                dir = dir,
                prefix = prefix,
                maxKeep = if (isPreRestoreSnapshot) MAX_PRE_RESTORE_SNAPSHOTS else MAX_AUTO_BACKUPS
            )
            if (!isPreRestoreSnapshot) {
                settingsStore.setLastAutoBackupMillis(PlatformTime.currentTimeMillis())
            }
        }
        return res
    }

    private fun pruneRollingBackups(dir: Path, prefix: String, maxKeep: Int) {
        val fs = PlatformFs.fileSystem
        val matching = runCatching { fs.list(dir) }.getOrDefault(emptyList())
            .filter { p ->
                val m = runCatching { fs.metadataOrNull(p) }.getOrNull()
                m?.isRegularFile == true && p.name.startsWith(prefix) && p.name.endsWith(".zip", ignoreCase = true)
            }
            .sortedByDescending { PlatformFs.lastModifiedMillis(it) }
        if (matching.size <= maxKeep) return
        for (i in maxKeep until matching.size) {
            runCatching { fs.delete(matching[i], mustExist = false) }
        }
    }

    private fun exportMetaExtensionsJson(): JsonObject {
        val fs = PlatformFs.fileSystem
        return buildJsonObject {
            put("schema", 1)
            put(
                "files",
                buildJsonObject {
                    val archiveResumes = archiveResumeStore?.exportEntries().orEmpty()
                    if (archiveResumes.isNotEmpty()) {
                        put(
                            ArchiveResumeStore.FILE_NAME,
                            buildJsonObject {
                                put("version", 1)
                                put(
                                    "items",
                                    buildJsonArray {
                                        for ((path, page) in archiveResumes) {
                                            add(
                                                buildJsonObject {
                                                    put("path", path)
                                                    put("page", page)
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    }
                    val randomItems = randomHistoryStore?.exportItems().orEmpty()
                    if (randomItems.isNotEmpty()) {
                        put(RandomHistoryStore.FILE_NAME, RandomHistoryCodec.encodeJson(randomItems))
                    }
                    for (fileName in extraJsonFileNames) {
                        val file = appSupportDir / fileName
                        val m = runCatching { fs.metadataOrNull(file) }.getOrNull()
                        if (m?.isRegularFile == true && (m.size ?: 0L) in 2L..MAX_JSON_ENTRY_BYTES) {
                            val rawText = runCatching { fs.read(file) { readUtf8() } }.getOrNull()
                            if (!rawText.isNullOrBlank()) {
                                val parsed = MetaJson.parseObjectOrNull(rawText)
                                if (parsed != null) {
                                    put(fileName, parsed)
                                } else {
                                    put(fileName, rawText)
                                }
                            }
                        }
                    }
                }
            )
        }
    }

    private fun importMetaExtensionsJson(root: JsonObject?, mode: BackupRestoreMode) {
        val fs = PlatformFs.fileSystem
        val filesObj = root?.optObject("files")
        if (filesObj == null) {
            if (mode == BackupRestoreMode.REPLACE) {
                archiveResumeStore?.replaceAll(emptyMap())
                randomHistoryStore?.replaceAll(emptyList())
                for (fileName in extraJsonFileNames) {
                    runCatching { fs.delete(appSupportDir / fileName, mustExist = false) }
                }
            }
            return
        }

        val resumeEl = filesObj[ArchiveResumeStore.FILE_NAME]
        if (resumeEl == null) {
            if (mode == BackupRestoreMode.REPLACE) {
                archiveResumeStore?.replaceAll(emptyMap())
            }
        } else {
            val obj = when (resumeEl) {
                is JsonObject -> resumeEl
                is JsonPrimitive -> if (resumeEl.isString) MetaJson.parseObjectOrNull(resumeEl.content) else null
                else -> null
            }
            val arr = obj?.optArray("items")
            if (arr != null) {
                val incoming = LinkedHashMap<String, Int>(arr.size)
                for (i in arr.indices) {
                    val item = arr.optObject(i) ?: continue
                    val p = item.optString("path")
                    val pg = item.optInt("page", 0)
                    if (p.isNotBlank() && pg > 0) incoming[p] = pg
                }
                if (mode == BackupRestoreMode.REPLACE) {
                    archiveResumeStore?.replaceAll(incoming, syncDisk = true)
                } else {
                    archiveResumeStore?.mergeAll(incoming, syncDisk = true)
                }
            } else if (mode == BackupRestoreMode.REPLACE) {
                archiveResumeStore?.replaceAll(emptyMap(), syncDisk = true)
            }
        }

        val randomEl = filesObj[RandomHistoryStore.FILE_NAME]
        if (randomEl == null) {
            if (mode == BackupRestoreMode.REPLACE) {
                randomHistoryStore?.replaceAll(emptyList(), syncDisk = true)
            }
        } else {
            val raw = when (randomEl) {
                is JsonArray -> randomEl.toString()
                is JsonPrimitive -> if (randomEl.isString) randomEl.content else ""
                else -> ""
            }
            if (raw.isNotBlank()) {
                val incoming = RandomHistoryCodec.decodeJson(raw)
                if (mode == BackupRestoreMode.REPLACE) {
                    randomHistoryStore?.replaceAll(incoming, syncDisk = true)
                } else {
                    randomHistoryStore?.mergeAll(incoming, syncDisk = true)
                }
            } else if (mode == BackupRestoreMode.REPLACE) {
                randomHistoryStore?.replaceAll(emptyList(), syncDisk = true)
            }
        }

        for (fileName in extraJsonFileNames) {
            val targetFile = appSupportDir / fileName
            val el = filesObj[fileName]
            if (el == null) {
                if (mode == BackupRestoreMode.REPLACE) {
                    runCatching { fs.delete(targetFile, mustExist = false) }
                }
                continue
            }
            val incomingRaw = when (el) {
                is JsonObject, is JsonArray -> el.toString()
                is JsonPrimitive -> if (el.isString) el.content else null
                else -> null
            }
            if (incomingRaw.isNullOrBlank()) {
                if (mode == BackupRestoreMode.REPLACE) {
                    runCatching { fs.delete(targetFile, mustExist = false) }
                }
                continue
            }
            val existingMeta = runCatching { fs.metadataOrNull(targetFile) }.getOrNull()
            val finalRaw = if (mode == BackupRestoreMode.REPLACE || existingMeta?.isRegularFile != true || (existingMeta.size ?: 0L) <= 2L) {
                incomingRaw
            } else {
                val existingRaw = runCatching { fs.read(targetFile) { readUtf8() } }.getOrDefault("")
                if (existingRaw.isBlank()) incomingRaw else mergeExtraExtensionPayload(fileName, existingRaw, incomingRaw)
            }
            PlatformFs.atomicWriteBytes(targetFile, finalRaw.encodeToByteArray())
        }
    }

    private fun validateBackupZipFile(zipPath: Path): Boolean {
        val fs = PlatformFs.fileSystem
        val zipMeta = runCatching { fs.metadataOrNull(zipPath) }.getOrNull() ?: return false
        if (!zipMeta.isRegularFile || (zipMeta.size ?: 0L) <= 32L) return false
        val verifyDir = PlatformFs.createTempDir("meta_backup_verify")
        return try {
            val extracted = PlatformZip.extractEntriesToDir(
                sourcePath = zipPath,
                targetDir = verifyDir,
                entryNames = setOf("Database.json")
            )
            val dbFile = extracted["Database.json"] ?: return false
            val dbMeta = fs.metadataOrNull(dbFile) ?: return false
            if (!dbMeta.isRegularFile || (dbMeta.size ?: 0L) < 2L) return false
            val probe = ByteArray(64)
            val readCount = fs.openReadOnly(dbFile).use { handle ->
                handle.read(0L, probe, 0, probe.size)
            }
            if (readCount <= 0) return false
            val headText = probe.decodeToString(0, readCount).trimStart()
            headText.startsWith("{")
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { PlatformFs.deleteRecursively(verifyDir) }
        }
    }

    private fun mergeExtraExtensionPayload(fileName: String, existingRaw: String, incomingRaw: String): String {
        return try {
            when (fileName) {
                NOTES_BOOKMARKS_FILE -> {
                    val curArr = MetaJson.parseObjectOrNull(existingRaw)?.optArray("items") ?: JsonArray(emptyList())
                    val incArr = MetaJson.parseObjectOrNull(incomingRaw)?.optArray("items") ?: JsonArray(emptyList())
                    val byKey = LinkedHashMap<String, JsonObject>()
                    for (i in curArr.indices) {
                        val o = curArr.optObject(i) ?: continue
                        val k = o.optString("key").trim()
                        if (k.isNotEmpty()) byKey[k] = o
                    }
                    for (i in incArr.indices) {
                        val inc = incArr.optObject(i) ?: continue
                        val k = inc.optString("key").trim()
                        if (k.isEmpty()) continue
                        val prev = byKey[k]
                        if (prev == null) {
                            byKey[k] = inc
                        } else {
                            val prevUpdated = maxOf(prev.optLong("updatedAtMs", 0L), prev.optLong("updatedAt", 0L))
                            val incUpdated = maxOf(inc.optLong("updatedAtMs", 0L), inc.optLong("updatedAt", 0L))
                            val mergedBm = LinkedHashMap<Int, JsonObject>()
                            val prevBmArr = prev.optArray("bookmarks")
                            if (prevBmArr != null) {
                                for (j in prevBmArr.indices) {
                                    val b = prevBmArr.optObject(j) ?: continue
                                    val pg = b.optInt("page", 0)
                                    if (pg > 0) mergedBm[pg] = b
                                }
                            }
                            val incBmArr = inc.optArray("bookmarks")
                            if (incBmArr != null) {
                                for (j in incBmArr.indices) {
                                    val b = incBmArr.optObject(j) ?: continue
                                    val pg = b.optInt("page", 0)
                                    if (pg <= 0) continue
                                    val oldB = mergedBm[pg]
                                    if (oldB == null || incUpdated >= prevUpdated || oldB.optString("label").isBlank()) {
                                        mergedBm[pg] = b
                                    }
                                }
                            }
                            val sortedBmArr = buildJsonArray {
                                for (pg in mergedBm.keys.sorted()) {
                                    mergedBm[pg]?.let { add(it) }
                                }
                            }
                            val prevNote = prev.optString("note").trim()
                            val incNote = inc.optString("note").trim()
                            val bestNote = when {
                                incNote.isNotEmpty() && (prevNote.isEmpty() || incUpdated >= prevUpdated) -> incNote
                                else -> prevNote
                            }
                            val prevRating = prev.optInt("rating", 0).coerceIn(0, 5)
                            val incRating = inc.optInt("rating", 0).coerceIn(0, 5)
                            val bestRating = when {
                                incRating > 0 && (prevRating <= 0 || incUpdated >= prevUpdated) -> incRating
                                else -> prevRating
                            }
                            val gid = inc.optInt("galleryId", 0).takeIf { it > 0 } ?: prev.optInt("galleryId", 0)
                            byKey[k] = buildJsonObject {
                                put("key", k)
                                put("galleryId", gid)
                                if (bestRating > 0) put("rating", bestRating)
                                put("note", bestNote)
                                put("updatedAtMs", maxOf(prevUpdated, incUpdated))
                                put("bookmarks", sortedBmArr)
                            }
                        }
                    }
                    buildJsonObject {
                        put("version", 1)
                        put("items", buildJsonArray { byKey.values.forEach { add(it) } })
                    }.toString()
                }
                READING_ANALYTICS_FILE -> {
                    val curObj = MetaJson.parseObjectOrNull(existingRaw) ?: JsonObject(emptyMap())
                    val incObj = MetaJson.parseObjectOrNull(incomingRaw) ?: JsonObject(emptyMap())
                    val days = LinkedHashMap<String, Triple<Long, Int, Int>>()
                    fun collectDays(arr: JsonArray?) {
                        if (arr == null) return
                        for (i in arr.indices) {
                            val o = arr.optObject(i) ?: continue
                            val date = o.optString("date").trim()
                            if (date.isEmpty()) continue
                            val sec = o.optLong("activeSeconds", 0L).coerceAtLeast(0L)
                            val pgs = o.optInt("pagesTurned", 0).coerceAtLeast(0)
                            val sess = o.optInt("sessionsCount", 0).coerceAtLeast(0)
                            val prev = days[date]
                            days[date] = if (prev == null) {
                                Triple(sec, pgs, sess)
                            } else {
                                Triple(maxOf(prev.first, sec), maxOf(prev.second, pgs), maxOf(prev.third, sess))
                            }
                        }
                    }
                    collectDays(curObj.optArray("days"))
                    collectDays(incObj.optArray("days"))
                    val compIds = LinkedHashSet<Int>()
                    curObj.optArray("completedIds")?.let { arr ->
                        for (i in arr.indices) arr.optInt(i, 0).takeIf { it > 0 }?.let(compIds::add)
                    }
                    incObj.optArray("completedIds")?.let { arr ->
                        for (i in arr.indices) arr.optInt(i, 0).takeIf { it > 0 }?.let(compIds::add)
                    }
                    buildJsonObject {
                        put("version", 1)
                        put(
                            "days",
                            buildJsonArray {
                                for ((d, s) in days) {
                                    add(
                                        buildJsonObject {
                                            put("date", d)
                                            put("activeSeconds", s.first)
                                            put("pagesTurned", s.second)
                                            put("sessionsCount", s.third)
                                        }
                                    )
                                }
                            }
                        )
                        put("completedIds", buildJsonArray { compIds.forEach { add(JsonPrimitive(it)) } })
                    }.toString()
                }
                READER_OVERRIDES_FILE -> {
                    val curArr = MetaJson.parseObjectOrNull(existingRaw)?.optArray("items") ?: JsonArray(emptyList())
                    val incArr = MetaJson.parseObjectOrNull(incomingRaw)?.optArray("items") ?: JsonArray(emptyList())
                    val byId = LinkedHashMap<Int, JsonObject>()
                    for (i in incArr.indices) {
                        val o = incArr.optObject(i) ?: continue
                        val id = o.optInt("id", -1)
                        if (id > 0) byId[id] = o
                    }
                    for (i in curArr.indices) {
                        val o = curArr.optObject(i) ?: continue
                        val id = o.optInt("id", -1)
                        if (id > 0) byId[id] = o
                    }
                    buildJsonObject {
                        put("version", 1)
                        put("items", buildJsonArray { byId.values.forEach { add(it) } })
                    }.toString()
                }
                else -> existingRaw
            }
        } catch (_: Throwable) {
            existingRaw
        }
    }

    private fun countExtensionArray(element: JsonElement?, arrayKey: String): Int {
        val obj = when (element) {
            is JsonObject -> element
            is JsonPrimitive -> if (element.isString) MetaJson.parseObjectOrNull(element.content) else null
            else -> null
        } ?: return 0
        return obj.optArray(arrayKey)?.size ?: 0
    }

    private fun countRandomHistoryCount(element: JsonElement?): Int {
        return when (element) {
            is JsonArray -> element.size
            is JsonPrimitive -> if (element.isString) RandomHistoryCodec.decodeJson(element.content).size else 0
            else -> 0
        }
    }

    private fun readLocalExtensionArrayCount(fileName: String, arrayKey: String): Int {
        val fs = PlatformFs.fileSystem
        val file = appSupportDir / fileName
        val m = runCatching { fs.metadataOrNull(file) }.getOrNull() ?: return 0
        if (!m.isRegularFile || (m.size ?: 0L) <= 2L) return 0
        val raw = runCatching { fs.read(file) { readUtf8() } }.getOrDefault("")
        return MetaJson.parseObjectOrNull(raw)?.optArray(arrayKey)?.size ?: 0
    }

    private fun writeDatabaseJsonToFile(targetFile: Path) {
        val fs = PlatformFs.fileSystem
        val db = database.db
        db.transaction { tx ->
            fs.sink(targetFile).buffer().use { sink ->
                sink.writeUtf8("{")
                for (tIdx in exportedTables.indices) {
                    if (tIdx > 0) sink.writeUtf8(",")
                    val table = exportedTables[tIdx]
                    writeJsonString(sink, table)
                    sink.writeUtf8(":[")
                    var rowCount = 0
                    tx.query("SELECT * FROM `$table`") { row ->
                        if (rowCount > 0) sink.writeUtf8(",")
                        rowCount++
                        sink.writeUtf8("{")
                        val colCount = row.columnCount
                        for (i in 0 until colCount) {
                            if (i > 0) sink.writeUtf8(",")
                            writeJsonString(sink, row.columnName(i))
                            sink.writeUtf8(":")
                            when (row.columnType(i)) {
                                SqliteColumnType.NULL -> sink.writeUtf8("null")
                                SqliteColumnType.INTEGER -> sink.writeUtf8(row.getLong(i).toString())
                                SqliteColumnType.FLOAT -> sink.writeUtf8(row.getDouble(i).toString())
                                SqliteColumnType.TEXT -> writeJsonString(sink, row.getString(i).orEmpty())
                                SqliteColumnType.BLOB -> sink.writeUtf8("\"\"")
                            }
                        }
                        sink.writeUtf8("}")
                    }
                    sink.writeUtf8("]")
                }
                sink.writeUtf8("}")
                sink.flush()
            }
        }
    }

    private fun exportPrefsJson(prefs: KeyValueStore): JsonObject = buildJsonObject {
        for ((key, value) in prefs.allEntries()) {
            if (value == null) continue
            if (key == SettingsStore.KEY_CUSTOM_PROXY_PASSWORD ||
                key == SettingsStore.KEY_CUSTOM_PROXY_USERNAME
            ) {
                continue
            }
            val entry = when (value) {
                is Boolean -> buildJsonObject {
                    put("type", "boolean")
                    put("value", value)
                }
                is Int -> buildJsonObject {
                    put("type", "int")
                    put("value", value)
                }
                is Long -> buildJsonObject {
                    put("type", "long")
                    put("value", value)
                }
                is Float -> buildJsonObject {
                    put("type", "float")
                    put("value", value.toDouble())
                }
                is String -> buildJsonObject {
                    put("type", "string")
                    put("value", value)
                }
                is Set<*> -> buildJsonObject {
                    put("type", "set")
                    put(
                        "value",
                        buildJsonArray {
                            for (item in value) {
                                add(JsonPrimitive(item.toString()))
                            }
                        }
                    )
                }
                else -> null
            }
            if (entry != null) {
                put(key, entry)
            }
        }
    }

    private fun importPrefsJson(
        prefs: KeyValueStore,
        root: JsonObject,
        merge: Boolean,
        protectSavePathOnNonReadable: Boolean
    ) {
        val existingKeys = if (merge) prefs.allEntries().keys else emptySet()
        prefs.edit {
            if (!merge) {
                val preserveSavePath = if (protectSavePathOnNonReadable) {
                    prefs.getString(SettingsStore.KEY_SAVE_PATH, null)
                } else {
                    null
                }
                clear()
                if (!preserveSavePath.isNullOrBlank()) {
                    putString(SettingsStore.KEY_SAVE_PATH, preserveSavePath)
                }
            }
            for ((k, raw) in root) {
                if (k == SettingsStore.KEY_CUSTOM_PROXY_PASSWORD ||
                    k == SettingsStore.KEY_CUSTOM_PROXY_USERNAME
                ) {
                    continue
                }
                if (merge && k in existingKeys) continue
                if (k == SettingsStore.KEY_SAVE_PATH && merge) continue
                if (k == SettingsStore.KEY_SAVE_PATH && protectSavePathOnNonReadable) {
                    val candidatePath = (raw as? JsonObject)?.optString("value")
                        ?: (raw as? JsonPrimitive)?.takeIf { it.isString }?.content
                    if (candidatePath.isNullOrBlank() || !PlatformFs.isReadableDirectory(candidatePath)) {
                        continue
                    }
                }
                if (raw is JsonObject && raw.hasKey("type")) {
                    when (raw.optString("type")) {
                        "boolean" -> putBoolean(k, raw.optBoolean("value"))
                        "int" -> putInt(k, raw.optInt("value"))
                        "long" -> putLong(k, raw.optLong("value"))
                        "float" -> putFloat(k, raw.optDouble("value").toFloat())
                        "string" -> putString(k, raw.optString("value"))
                        "set" -> {
                            val arr = raw.optArray("value")
                            if (arr != null) {
                                val set = HashSet<String>(arr.size)
                                for (i in arr.indices) set.add(arr.optString(i))
                                putStringSet(k, set)
                            }
                        }
                    }
                } else if (raw is JsonPrimitive) {
                    when {
                        raw.isString -> putString(k, raw.content)
                        raw.booleanOrNull != null -> putBoolean(k, raw.booleanOrNull!!)
                        raw.longOrNull != null -> {
                            val lv = raw.longOrNull!!
                            if (lv in Int.MIN_VALUE..Int.MAX_VALUE) putInt(k, lv.toInt()) else putLong(k, lv)
                        }
                        raw.doubleOrNull != null -> putFloat(k, raw.doubleOrNull!!.toFloat())
                    }
                }
            }
        }
    }

    private fun writeJsonString(sink: BufferedSink, value: String) {
        sink.writeUtf8("\"")
        var chunkStart = 0
        for (i in value.indices) {
            val c = value[i]
            val escaped: String? = when (c) {
                '\\' -> "\\\\"
                '"' -> "\\\""
                '\n' -> "\\n"
                '\r' -> "\\r"
                '\t' -> "\\t"
                else -> if (c.code < 0x20) {
                    "\\u" + c.code.toString(16).padStart(4, '0')
                } else {
                    null
                }
            }
            if (escaped != null) {
                if (i > chunkStart) {
                    sink.writeUtf8(value, chunkStart, i)
                }
                sink.writeUtf8(escaped)
                chunkStart = i + 1
            }
        }
        if (chunkStart < value.length) {
            sink.writeUtf8(value, chunkStart, value.length)
        }
        sink.writeUtf8("\"")
    }

    companion object {
        private const val MAX_JSON_ENTRY_BYTES: Long = 16L * 1024L * 1024L
        const val EXTENSIONS_ENTRY_NAME: String = "MetaExtensions.json"
        const val AUTO_BACKUP_PREFIX: String = "Meta_AutoBackup_"
        const val PRE_RESTORE_PREFIX: String = "Meta_PreRestore_"
        const val MAX_AUTO_BACKUPS: Int = 4
        const val MAX_PRE_RESTORE_SNAPSHOTS: Int = 2
        private const val NOTES_BOOKMARKS_FILE: String = "meta_gallery_notes_bookmarks.json"
        private const val READING_ANALYTICS_FILE: String = "meta_reading_analytics.json"
        private const val READER_OVERRIDES_FILE: String = "meta_reader_overrides.json"
        private val rollingCounterLock = PlatformLock()
        private var rollingSeq: Long = 0L
    }
}
