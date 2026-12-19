package com.kana.meta.data.storage

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kana.meta.core.model.ImageCacheTtlOption
import com.kana.meta.data.MetaContainer
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class MetaCacheHygieneWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = MetaContainer.get(applicationContext)
        if (container.settingsStore.current.imageCacheTtl == ImageCacheTtlOption.NEVER) {
            return Result.success()
        }
        try {
            container.sweepExpiredCachesNow()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
        }
        return Result.success()
    }

    companion object {
        const val UNIQUE_WORK_NAME: String = "meta_cache_hygiene"
        private const val INTERVAL_HOURS: Long = 2L

        fun syncSchedule(context: Context, ttlOption: ImageCacheTtlOption) {
            val wm = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
            if (ttlOption == ImageCacheTtlOption.NEVER) {
                runCatching { wm.cancelUniqueWork(UNIQUE_WORK_NAME) }
                return
            }
            val request = PeriodicWorkRequestBuilder<MetaCacheHygieneWorker>(
                INTERVAL_HOURS,
                TimeUnit.HOURS
            ).build()
            runCatching {
                wm.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            }
        }
    }
}
