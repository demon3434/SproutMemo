package com.sproutmemo.android.data.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * 持久化后台 Outbox 同步 Worker，保证弱网切后台或进程重建后系统约束满足时自动唤醒续传。
 */
class NoteSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        NoteSyncManager.ensureInitialized(applicationContext)
        val morePending = NoteSyncManager.drainOnceFromWorker(applicationContext)
        return if (morePending) Result.retry() else Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "sprout_outbox_sync_worker"

        fun schedule(context: Context, requireUnmeteredOnly: Boolean) {
            runCatching {
                val appCtx = context.applicationContext
                val netType = if (requireUnmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(netType)
                    .build()
                val req = OneTimeWorkRequestBuilder<NoteSyncWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(appCtx).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }.onFailure { e ->
                runCatching { Log.w("NoteSyncWorker", "WorkManager schedule skipped: ${e.message}") }
            }
        }

        fun cancelAll(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            }.onFailure { e ->
                runCatching { Log.w("NoteSyncWorker", "WorkManager cancel skipped: ${e.message}") }
            }
        }
    }
}

