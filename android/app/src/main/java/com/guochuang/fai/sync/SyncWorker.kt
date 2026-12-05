package com.guochuang.fai.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.guochuang.fai.FaiApp
import com.guochuang.fai.data.remote.ApiClient
import java.io.File
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!FaiApp.instance.prefs.isLoggedIn()) return Result.success()
        val dao = FaiApp.instance.db.recordDao()
        val pending = dao.getPending()
        var allSuccess = true
        for (rec in pending) {
            try {
                ApiClient.uploadRecord(rec)
                dao.markSynced(rec.id)
            } catch (_: Exception) {
                allSuccess = false
            }
        }
        // 已上传服务器的本地记录，只保留最近 7 天，超期自动清理记录与本地照片
        cleanupSyncedOlderThan7Days()
        return if (allSuccess) Result.success() else Result.retry()
    }

    companion object {
        private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L

        suspend fun cleanupSyncedOlderThan7Days() {
            val dao = FaiApp.instance.db.recordDao()
            val cutoff = System.currentTimeMillis() - SEVEN_DAYS_MS
            val expired = dao.getSyncedOlderThan(cutoff)
            for (rec in expired) {
                if (rec.localImagePath.isNotBlank()) File(rec.localImagePath).delete()
                if (rec.thumbnailPath.isNotBlank()) File(rec.thumbnailPath).delete()
                dao.deleteById(rec.id)
            }
        }

        private val netConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        fun triggerNow(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(netConstraints).build()
            WorkManager.getInstance(context).enqueueUniqueWork("fai_sync_once_v2", ExistingWorkPolicy.REPLACE, req)
        }

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(netConstraints).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("fai_sync_periodic_v2", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
