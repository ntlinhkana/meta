package com.kana.meta.data.sync

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.FavoriteSyncPlanner
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.db.FavoriteSummaryUpsert
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.FavoriteWriteResult
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

data class FavoriteSyncResult(
    val downloaded: Int,
    val uploaded: Int,
    val removedLocal: Int,
    val removedRemote: Int,
    val failed: Int,
    val firstSync: Boolean
)

data class FavoriteSyncUiState(
    val running: Boolean = false,
    val writing: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val pendingCount: Int = 0,
    val lastResult: FavoriteSyncResult? = null,
    val errorMessage: String? = null
)

data class PendingFavoriteOp(
    val galleryId: Int,
    val favorite: Boolean,
    val queuedAtMs: Long
)

enum class SingleFavoriteSyncOutcome {
    SYNCED_ONLINE,
    LOCAL_ONLY_NOT_SIGNED_IN,
    QUEUED_OFFLINE,
    QUEUED_RATE_LIMITED,
    SESSION_EXPIRED,
    QUEUED_RETRY
}

data class SingleFavoriteSyncReport(
    val outcome: SingleFavoriteSyncOutcome,
    val userMessage: String,
    val pendingCount: Int
)

private class SyncStatusException(
    val explicitMessage: String,
    cause: Throwable? = null
) : IOException(explicitMessage, cause)

class FavoriteSyncEngine(
    private val database: MetaDatabase,
    private val api: NhentaiApi,
    private val settingsStore: SettingsStore,
    private val pendingQueueDir: File? = null,
    private val canSyncProvider: () -> Boolean = { true },
    private val isOnlineProvider: () -> Boolean = { true }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningFlag = AtomicBoolean(false)
    private val queueMutex = Mutex()
    private val pendingOps = LinkedHashMap<Int, PendingFavoriteOp>()
    private var queueHydrated = false

    private val _state = MutableStateFlow(FavoriteSyncUiState())
    val state: StateFlow<FavoriteSyncUiState> = _state.asStateFlow()

    init {
        scope.launch {
            val initialPending = ensureQueueLoaded()
            if (initialPending > 0) {
                _state.update { it.copy(pendingCount = initialPending) }
            }
        }
    }

    private fun resolveQueueFile(): File? {
        val dir = pendingQueueDir ?: return null
        return File(dir, PENDING_OPS_FILE_NAME)
    }

    private suspend fun ensureQueueLoaded(): Int = queueMutex.withLock {
        if (!queueHydrated) {
            hydrateQueueLocked()
            queueHydrated = true
        }
        pendingOps.size
    }

    private fun hydrateQueueLocked() {
        val file = resolveQueueFile() ?: return
        if (!file.isFile || file.length() <= 2L) return
        try {
            val raw = file.readText(StandardCharsets.UTF_8)
            val root = JSONObject(raw)
            val arr = root.optJSONArray("ops") ?: return
            pendingOps.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val gid = obj.optInt("id", -1)
                if (gid <= 0) continue
                val fav = obj.optBoolean("favorite", true)
                val ts = obj.optLong("ts", System.currentTimeMillis())
                pendingOps[gid] = PendingFavoriteOp(gid, fav, ts)
            }
        } catch (e: EOFException) {
            MetaLog.w("Truncated pending favorite queue file ignored", e)
        } catch (e: Exception) {
            MetaLog.w("Failed reading pending favorite queue file", e)
        }
    }

    private fun persistQueueLocked() {
        val target = resolveQueueFile() ?: return
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        if (pendingOps.isEmpty()) {
            try {
                if (target.exists()) target.delete()
            } catch (_: SecurityException) {
            }
            return
        }
        val root = JSONObject()
        root.put("schema", 1)
        val arr = JSONArray()
        for (op in pendingOps.values) {
            arr.put(
                JSONObject()
                    .put("id", op.galleryId)
                    .put("favorite", op.favorite)
                    .put("ts", op.queuedAtMs)
            )
        }
        root.put("ops", arr)
        val payload = root.toString().toByteArray(StandardCharsets.UTF_8)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(payload)
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: IOException) {
                }
            }
            if (target.exists() && !tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    target.writeBytes(payload)
                    tmp.delete()
                }
            } else if (!target.exists() && !tmp.renameTo(target)) {
                target.writeBytes(payload)
                tmp.delete()
            }
        } catch (e: IOException) {
            MetaLog.w("Failed writing pending favorite queue", e)
            try {
                tmp.delete()
            } catch (_: SecurityException) {
            }
        } catch (se: SecurityException) {
            MetaLog.w("SecurityException writing pending favorite queue", se)
        }
    }

    private suspend fun recordPendingIntent(galleryId: Int, favorite: Boolean): Int {
        if (galleryId <= 0) return ensureQueueLoaded()
        return queueMutex.withLock {
            if (!queueHydrated) {
                hydrateQueueLocked()
                queueHydrated = true
            }
            pendingOps.remove(galleryId)
            pendingOps[galleryId] = PendingFavoriteOp(
                galleryId = galleryId,
                favorite = favorite,
                queuedAtMs = System.currentTimeMillis()
            )
            persistQueueLocked()
            pendingOps.size
        }.also { count ->
            _state.update { it.copy(pendingCount = count) }
        }
    }

    private suspend fun removePendingIntentIfMatching(galleryId: Int, expectedFavorite: Boolean? = null): Int {
        return queueMutex.withLock {
            if (!queueHydrated) {
                hydrateQueueLocked()
                queueHydrated = true
            }
            val cur = pendingOps[galleryId]
            if (cur != null && (expectedFavorite == null || cur.favorite == expectedFavorite)) {
                pendingOps.remove(galleryId)
                persistQueueLocked()
            }
            pendingOps.size
        }.also { count ->
            _state.update { it.copy(pendingCount = count) }
        }
    }

    private suspend fun snapshotPendingOps(): List<PendingFavoriteOp> = queueMutex.withLock {
        if (!queueHydrated) {
            hydrateQueueLocked()
            queueHydrated = true
        }
        ArrayList(pendingOps.values)
    }

    suspend fun enqueueBatchFavoriteIntents(galleryIds: Collection<Int>, favorite: Boolean) {
        if (galleryIds.isEmpty() || !canSyncProvider()) return
        val now = System.currentTimeMillis()
        val count = queueMutex.withLock {
            if (!queueHydrated) {
                hydrateQueueLocked()
                queueHydrated = true
            }
            var mutated = false
            for (gid in galleryIds) {
                if (gid <= 0) continue
                pendingOps.remove(gid)
                pendingOps[gid] = PendingFavoriteOp(gid, favorite, now)
                mutated = true
            }
            if (mutated) {
                persistQueueLocked()
            }
            pendingOps.size
        }
        _state.update { it.copy(pendingCount = count) }
        if (count > 0 && isOnlineProvider()) {
            replayPendingAsync()
        }
    }

    suspend fun syncOrQueueSingleFavorite(
        galleryId: Int,
        favorite: Boolean
    ): SingleFavoriteSyncReport = withContext(Dispatchers.IO) {
        val localConfirm = if (favorite) "Added to Favorites" else "Removed from Favorites"
        if (galleryId <= 0 || !canSyncProvider()) {
            return@withContext SingleFavoriteSyncReport(
                outcome = SingleFavoriteSyncOutcome.LOCAL_ONLY_NOT_SIGNED_IN,
                userMessage = localConfirm,
                pendingCount = ensureQueueLoaded()
            )
        }
        if (runningFlag.get()) {
            val pending = recordPendingIntent(galleryId, favorite)
            return@withContext SingleFavoriteSyncReport(
                outcome = SingleFavoriteSyncOutcome.QUEUED_RETRY,
                userMessage = "$localConfirm · Sync in progress - queued",
                pendingCount = pending
            )
        }
        if (!isOnlineProvider()) {
            val pending = recordPendingIntent(galleryId, favorite)
            return@withContext SingleFavoriteSyncReport(
                outcome = SingleFavoriteSyncOutcome.QUEUED_OFFLINE,
                userMessage = "$localConfirm · Offline - queued for next sync",
                pendingCount = pending
            )
        }
        val writeRes = try {
            api.setOnlineFavoriteDetailed(galleryId, favorite, allowInteractiveChallenge = false)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val pending = recordPendingIntent(galleryId, favorite)
            val explicit = mapSyncErrorMessage(t)
            if (isSessionExpiredThrowable(t)) {
                _state.update { it.copy(errorMessage = explicit, pendingCount = pending) }
                return@withContext SingleFavoriteSyncReport(
                    outcome = SingleFavoriteSyncOutcome.SESSION_EXPIRED,
                    userMessage = "$localConfirm · $explicit",
                    pendingCount = pending
                )
            }
            if (isRateLimitedThrowable(t)) {
                _state.update { it.copy(errorMessage = explicit, pendingCount = pending) }
                return@withContext SingleFavoriteSyncReport(
                    outcome = SingleFavoriteSyncOutcome.QUEUED_RATE_LIMITED,
                    userMessage = "$localConfirm · $explicit",
                    pendingCount = pending
                )
            }
            return@withContext SingleFavoriteSyncReport(
                outcome = SingleFavoriteSyncOutcome.QUEUED_OFFLINE,
                userMessage = "$localConfirm · $explicit",
                pendingCount = pending
            )
        }

        when {
            (writeRes.statusCode in 200..299 && writeRes.ok) || (!favorite && writeRes.statusCode == 404) -> {
                val pending = removePendingIntentIfMatching(galleryId, favorite)
                if (settingsStore.current.favoriteSyncBaselineReady) {
                    try {
                        database.updateSyncBaselineSingle(galleryId, present = favorite)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        MetaLog.w("Failed updating sync baseline for #$galleryId", e)
                    }
                }
                if (pending > 0 && isOnlineProvider()) {
                    replayPendingAsync()
                }
                SingleFavoriteSyncReport(
                    outcome = SingleFavoriteSyncOutcome.SYNCED_ONLINE,
                    userMessage = localConfirm,
                    pendingCount = pending
                )
            }
            writeRes.statusCode == 401 || writeRes.statusCode == 403 -> {
                val pending = recordPendingIntent(galleryId, favorite)
                val msg = "Session expired - Sign in again"
                _state.update { it.copy(errorMessage = msg, pendingCount = pending) }
                SingleFavoriteSyncReport(
                    outcome = SingleFavoriteSyncOutcome.SESSION_EXPIRED,
                    userMessage = "$localConfirm · $msg",
                    pendingCount = pending
                )
            }
            writeRes.statusCode == 429 -> {
                val pending = recordPendingIntent(galleryId, favorite)
                val waitHint = writeRes.retryAfterSeconds?.takeIf { it > 0 }?.let { " (${it}s)" }.orEmpty()
                val msg = "Rate limited$waitHint - queued for next sync"
                _state.update { it.copy(errorMessage = msg, pendingCount = pending) }
                SingleFavoriteSyncReport(
                    outcome = SingleFavoriteSyncOutcome.QUEUED_RATE_LIMITED,
                    userMessage = "$localConfirm · $msg",
                    pendingCount = pending
                )
            }
            else -> {
                val pending = recordPendingIntent(galleryId, favorite)
                val msg = if (!isOnlineProvider()) {
                    "Offline - queued for next sync"
                } else {
                    "Queued for next sync"
                }
                SingleFavoriteSyncReport(
                    outcome = SingleFavoriteSyncOutcome.QUEUED_RETRY,
                    userMessage = "$localConfirm · $msg",
                    pendingCount = pending
                )
            }
        }
    }

    fun replayPendingAsync(onReplayed: (() -> Unit)? = null) {
        if (!canSyncProvider() || !isOnlineProvider()) return
        scope.launch {
            val count = ensureQueueLoaded()
            if (count <= 0) return@launch
            if (!runningFlag.compareAndSet(false, true)) return@launch
            try {
                val replayed = drainPendingQueueInternal(updateRunningUi = false)
                val remaining = ensureQueueLoaded()
                _state.update { prev ->
                    prev.copy(
                        running = false,
                        writing = false,
                        pendingCount = remaining,
                        errorMessage = if (remaining == 0) null else prev.errorMessage
                    )
                }
                if (replayed > 0 && onReplayed != null) {
                    withContext(Dispatchers.Main.immediate) {
                        onReplayed.invoke()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val remaining = ensureQueueLoaded()
                _state.update { prev ->
                    prev.copy(
                        running = false,
                        writing = false,
                        pendingCount = remaining,
                        errorMessage = mapSyncErrorMessage(e)
                    )
                }
            } finally {
                runningFlag.set(false)
            }
        }
    }

    fun startSync(onCompleted: (() -> Unit)? = null): Boolean {
        if (!canSyncProvider()) {
            _state.update { prev ->
                prev.copy(
                    running = false,
                    errorMessage = "Session expired - Sign in again"
                )
            }
            return true
        }
        if (!isOnlineProvider()) {
            scope.launch {
                val pending = ensureQueueLoaded()
                _state.update { prev ->
                    prev.copy(
                        running = false,
                        pendingCount = pending,
                        errorMessage = "Offline - queued for next sync"
                    )
                }
            }
            return true
        }
        if (!runningFlag.compareAndSet(false, true)) return false
        _state.update { prev -> FavoriteSyncUiState(running = true, pendingCount = prev.pendingCount) }
        scope.launch {
            try {
                val result = runSyncInternal()
                val remaining = ensureQueueLoaded()
                _state.value = FavoriteSyncUiState(
                    running = false,
                    pendingCount = remaining,
                    lastResult = result
                )
                if (onCompleted != null) {
                    withContext(Dispatchers.Main.immediate) {
                        onCompleted.invoke()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MetaLog.e("Favorite sync failed", e)
                val remaining = ensureQueueLoaded()
                _state.value = FavoriteSyncUiState(
                    running = false,
                    pendingCount = remaining,
                    errorMessage = mapSyncErrorMessage(e)
                )
            } finally {
                runningFlag.set(false)
            }
        }
        return true
    }

    fun dismissBanner() {
        _state.update { it.copy(lastResult = null, errorMessage = null) }
    }

    private suspend fun drainPendingQueueInternal(updateRunningUi: Boolean): Int {
        val batch = snapshotPendingOps()
        if (batch.isEmpty()) return 0
        var applied = 0
        val hasBaseline = settingsStore.current.favoriteSyncBaselineReady
        for ((idx, op) in batch.withIndex()) {
            if (!isOnlineProvider()) {
                throw SyncStatusException("Offline - queued for next sync")
            }
            if (updateRunningUi) {
                _state.value = FavoriteSyncUiState(
                    running = true,
                    writing = true,
                    completed = idx + 1,
                    total = batch.size,
                    pendingCount = (batch.size - idx).coerceAtLeast(0)
                )
            }
            val outcome = writeWithBackoffDetailed(
                galleryId = op.galleryId,
                favorite = op.favorite,
                allowInteractiveChallenge = updateRunningUi
            )
            when (outcome) {
                QueueWriteOutcome.OK -> {
                    removePendingIntentIfMatching(op.galleryId, op.favorite)
                    if (hasBaseline) {
                        try {
                            database.updateSyncBaselineSingle(op.galleryId, present = op.favorite)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            MetaLog.w("Baseline update failed during queue replay", e)
                        }
                    }
                    applied++
                }
                QueueWriteOutcome.GONE -> {
                    removePendingIntentIfMatching(op.galleryId, op.favorite)
                    if (op.favorite) {
                        database.removeFavorite(op.galleryId)
                    }
                    if (hasBaseline) {
                        try {
                            database.updateSyncBaselineSingle(op.galleryId, present = false)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                        }
                    }
                    applied++
                }
                QueueWriteOutcome.EXPIRED -> {
                    throw SyncStatusException("Session expired - Sign in again")
                }
                QueueWriteOutcome.RATE_LIMITED -> {
                    throw SyncStatusException("Rate limited - queued for next sync")
                }
                QueueWriteOutcome.DISABLED -> {
                    throw SyncStatusException("Favorites temporarily disabled on nhentai")
                }
                QueueWriteOutcome.FAILED -> {
                    throw SyncStatusException(
                        if (!isOnlineProvider()) "Offline - queued for next sync" else "Connection interrupted - queued for next sync"
                    )
                }
            }
            if (idx < batch.lastIndex) {
                delay(REPLAY_SPACING_MS)
            }
        }
        return applied
    }

    private suspend fun runSyncInternal(): FavoriteSyncResult {
        drainPendingQueueInternal(updateRunningUi = true)

        val remoteItems = fetchAllRemoteFavorites()
        val remoteIds = remoteItems.keys
        val localOldestFirst = database.getFavoriteIdsOldestFirst()
        val localSet = localOldestFirst.toMutableSet()

        val hasBaseline = settingsStore.current.favoriteSyncBaselineReady
        val baseline = if (hasBaseline) database.getSyncBaselineIds() else emptySet()
        val plan = FavoriteSyncPlanner.plan(remoteIds, localOldestFirst, baseline, hasBaseline)

        val deletingRemoteSet = plan.toDeleteRemote.toHashSet()
        val midSyncPendingIds = snapshotPendingOps().mapTo(HashSet()) { it.galleryId }
        var position = 0
        val newestTime = System.currentTimeMillis()
        val upsertBatch = ArrayList<FavoriteSummaryUpsert>(remoteItems.size)
        for ((id, itemJson) in remoteItems) {
            if (id in deletingRemoteSet || id in midSyncPendingIds) continue
            if (id in localSet) {
                upsertBatch.add(FavoriteSummaryUpsert(id = id, itemJson = itemJson, sortTime = null, preserveSortTime = true))
            } else {
                upsertBatch.add(FavoriteSummaryUpsert(id = id, itemJson = itemJson, sortTime = newestTime - position, preserveSortTime = false))
                position++
            }
        }
        database.bulkUpsertFavoriteSummaryItems(upsertBatch)
        upsertBatch.clear()
        remoteItems.clear()

        val tally = FavoriteSyncPlanner.Tally()
        val totalWrites = plan.toUpload.size + plan.toDeleteRemote.size
        var completed = 0

        for (id in plan.toUpload) {
            if (snapshotPendingOps().any { it.galleryId == id }) continue
            val outcome = writeWithBackoff(id, favorite = true)
            if (outcome == FavoriteSyncPlanner.WriteOutcome.DISABLED) {
                throw SyncStatusException("Favorites temporarily disabled on nhentai")
            }
            if (outcome == FavoriteSyncPlanner.WriteOutcome.EXPIRED) {
                throw SyncStatusException("Session expired - Sign in again")
            }
            tally.recordUpload(outcome)
            if (outcome == FavoriteSyncPlanner.WriteOutcome.GONE) {
                database.removeFavorite(id)
                localSet.remove(id)
            }
            _state.update { prev ->
                prev.copy(running = true, writing = true, completed = ++completed, total = totalWrites)
            }
            if (completed < totalWrites) {
                delay(WRITE_SPACING_MS)
            }
        }

        for (id in plan.toDeleteRemote) {
            if (snapshotPendingOps().any { it.galleryId == id }) continue
            val outcome = writeWithBackoff(id, favorite = false)
            if (outcome == FavoriteSyncPlanner.WriteOutcome.DISABLED) {
                throw SyncStatusException("Favorites temporarily disabled on nhentai")
            }
            if (outcome == FavoriteSyncPlanner.WriteOutcome.EXPIRED) {
                throw SyncStatusException("Session expired - Sign in again")
            }
            tally.recordRemoteDelete(outcome)
            _state.update { prev ->
                prev.copy(running = true, writing = true, completed = ++completed, total = totalWrites)
            }
            if (completed < totalWrites) {
                delay(WRITE_SPACING_MS)
            }
        }

        val currentPendingIds = snapshotPendingOps().mapTo(HashSet()) { it.galleryId }
        val safeToDeleteLocal = plan.toDeleteLocal.filterNot { it in currentPendingIds }
        if (safeToDeleteLocal.isNotEmpty()) {
            database.removeFavorites(safeToDeleteLocal)
            localSet.removeAll(safeToDeleteLocal.toHashSet())
        }

        val reconciled = HashSet(localSet).apply {
            addAll(plan.toDownload.filterNot { it in midSyncPendingIds || it in currentPendingIds })
        }
        if (tally.failed == 0 && currentPendingIds.isEmpty()) {
            database.replaceSyncBaseline(reconciled)
            settingsStore.setFavoriteSyncBaselineReady(true)
        } else if (currentPendingIds.isNotEmpty()) {
            drainPendingQueueInternal(updateRunningUi = true)
            if (tally.failed == 0 && ensureQueueLoaded() == 0) {
                val finalLocal = database.getFavoriteIdsOldestFirst().toHashSet()
                database.replaceSyncBaseline(finalLocal)
                settingsStore.setFavoriteSyncBaselineReady(true)
            }
        }

        return FavoriteSyncResult(
            downloaded = plan.toDownload.size,
            uploaded = tally.uploaded,
            removedLocal = plan.toDeleteLocal.size,
            removedRemote = tally.removedRemote,
            failed = tally.failed,
            firstSync = !hasBaseline
        )
    }

    private suspend fun fetchAllRemoteFavorites(): LinkedHashMap<Int, JSONObject> {
        val items = LinkedHashMap<Int, JSONObject>()
        var page = 1
        var totalPages = 1
        while (page <= totalPages) {
            val (_, numPages, pageItems) = fetchPageWithRetry(page)
            totalPages = numPages
            for (obj in pageItems) {
                val id = obj.optInt("id", -1)
                if (id > 0) items[id] = obj
            }
            _state.value = FavoriteSyncUiState(running = true, writing = false, completed = page, total = totalPages)
            if (totalPages > READ_BURST_PAGES && page < totalPages) {
                delay(WRITE_SPACING_MS)
            }
            page++
        }
        return items
    }

    private suspend fun fetchPageWithRetry(page: Int): Triple<Int, Int, List<JSONObject>> {
        for (attempt in 0 until MAX_ATTEMPTS) {
            try {
                return api.fetchRemoteFavoritesPage(page)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: MetaApiException) {
                val rl = e.apiError as? MetaApiError.RateLimited
                if (rl == null || attempt == MAX_ATTEMPTS - 1) throw e
                val waitSec = (rl.retryAfterSeconds ?: 60).toLong()
                delay((waitSec * 1000L).coerceIn(1000L, 60_000L))
            } catch (e: NhentaiApi.HttpStatusException) {
                if (e.code != 429 || attempt == MAX_ATTEMPTS - 1) throw e
                val waitSec = e.retryAfterHeader?.trim()?.toLongOrNull() ?: 60L
                delay((waitSec * 1000L).coerceIn(1000L, 60_000L))
            }
        }
        throw SyncStatusException("Rate limited - queued for next sync")
    }

    private enum class QueueWriteOutcome {
        OK,
        GONE,
        DISABLED,
        EXPIRED,
        RATE_LIMITED,
        FAILED
    }

    private suspend fun writeWithBackoffDetailed(
        galleryId: Int,
        favorite: Boolean,
        allowInteractiveChallenge: Boolean = true
    ): QueueWriteOutcome {
        for (attempt in 0 until MAX_ATTEMPTS) {
            val res = try {
                api.setOnlineFavoriteDetailed(galleryId, favorite, allowInteractiveChallenge = allowInteractiveChallenge)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (isSessionExpiredThrowable(t)) return QueueWriteOutcome.EXPIRED
                if (isRateLimitedThrowable(t)) {
                    val retrySec = ((t as? MetaApiException)?.apiError as? MetaApiError.RateLimited)?.retryAfterSeconds
                        ?: (t as? NhentaiApi.HttpStatusException)?.retryAfterHeader?.trim()?.toIntOrNull()
                    FavoriteWriteResult(429, false, retrySec)
                } else {
                    FavoriteWriteResult(-1, false, null)
                }
            }
            when (res.statusCode) {
                404 -> return QueueWriteOutcome.GONE
                503 -> return QueueWriteOutcome.DISABLED
                401, 403 -> return QueueWriteOutcome.EXPIRED
                429 -> if (attempt < MAX_ATTEMPTS - 1) {
                    val waitSec = (res.retryAfterSeconds ?: 60).toLong()
                    delay((waitSec * 1000L).coerceIn(1000L, 60_000L))
                } else {
                    return QueueWriteOutcome.RATE_LIMITED
                }
                in 200..299 -> return if (res.ok) QueueWriteOutcome.OK else QueueWriteOutcome.FAILED
                else -> return QueueWriteOutcome.FAILED
            }
        }
        return QueueWriteOutcome.FAILED
    }

    private suspend fun writeWithBackoff(galleryId: Int, favorite: Boolean): FavoriteSyncPlanner.WriteOutcome {
        return when (writeWithBackoffDetailed(galleryId, favorite)) {
            QueueWriteOutcome.OK -> FavoriteSyncPlanner.WriteOutcome.OK
            QueueWriteOutcome.GONE -> FavoriteSyncPlanner.WriteOutcome.GONE
            QueueWriteOutcome.DISABLED -> FavoriteSyncPlanner.WriteOutcome.DISABLED
            QueueWriteOutcome.EXPIRED -> FavoriteSyncPlanner.WriteOutcome.EXPIRED
            QueueWriteOutcome.RATE_LIMITED -> throw SyncStatusException("Rate limited - queued for next sync")
            QueueWriteOutcome.FAILED -> FavoriteSyncPlanner.WriteOutcome.FAILED
        }
    }

    private fun isSessionExpiredThrowable(error: Throwable): Boolean {
        return when (error) {
            is MetaApiException -> error.apiError is MetaApiError.Unauthorized || error.statusCode == 401 || error.statusCode == 403
            is NhentaiApi.HttpStatusException -> error.code == 401 || error.code == 403
            else -> error.message?.contains("Session expired", ignoreCase = true) == true
        }
    }

    private fun isRateLimitedThrowable(error: Throwable): Boolean {
        return when (error) {
            is MetaApiException -> error.apiError is MetaApiError.RateLimited || error.statusCode == 429
            is NhentaiApi.HttpStatusException -> error.code == 429
            else -> false
        }
    }

    fun mapSyncErrorMessage(error: Throwable): String {
        if (error is SyncStatusException) {
            return error.explicitMessage
        }
        if (!isOnlineProvider()) {
            return "Offline - queued for next sync"
        }
        return when (error) {
            is MetaApiException -> when (val apiErr = error.apiError) {
                is MetaApiError.Unauthorized -> "Session expired - Sign in again"
                is MetaApiError.RateLimited -> {
                    val wait = apiErr.retryAfterSeconds?.takeIf { it > 0 }?.let { " (${it}s)" }.orEmpty()
                    "Rate limited$wait - queued for next sync"
                }
                is MetaApiError.CloudflareChallenge -> "Cloudflare check required - tap Sync to verify"
                is MetaApiError.NetworkTransport -> "Offline - queued for next sync"
                else -> if (error.statusCode == 401 || error.statusCode == 403) {
                    "Session expired - Sign in again"
                } else {
                    NhentaiApi.friendlyErrorMessage(error, "Sync delayed - queued for next sync")
                }
            }
            is NhentaiApi.HttpStatusException -> when (error.code) {
                401, 403 -> "Session expired - Sign in again"
                429 -> "Rate limited - queued for next sync"
                503 -> "Favorites temporarily disabled on nhentai"
                else -> "Server error (HTTP ${error.code}) - queued for next sync"
            }
            is UnknownHostException,
            is ConnectException,
            is SocketTimeoutException,
            is SSLException -> "Offline - queued for next sync"
            else -> NhentaiApi.friendlyErrorMessage(error, "Sync delayed - queued for next sync")
        }
    }

    companion object {
        const val PENDING_OPS_FILE_NAME: String = "meta_favorite_pending_ops.json"
        private const val WRITE_SPACING_MS: Long = 4_100L
        private const val REPLAY_SPACING_MS: Long = 1_800L
        private const val READ_BURST_PAGES: Int = 14
        private const val MAX_ATTEMPTS: Int = 4
    }
}
