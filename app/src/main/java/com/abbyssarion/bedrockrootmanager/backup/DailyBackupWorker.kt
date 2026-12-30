package com.abbyssarion.bedrockrootmanager.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import java.util.concurrent.TimeUnit

/**
 * Worker diario de WorkManager para respaldar automáticamente el mundo cada 24 horas
 * respetando la política de retención configurada.
 */
class DailyBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = PreferencesManager(applicationContext)
        if (!prefs.dailyBackupEnabled || !prefs.isSetupCompleted) {
            return Result.success()
        }
        val backupRes = BackupManager.createBackup(prefs) { /* log silencioso en segundo plano */ }
        return if (backupRes.isSuccess) Result.success() else Result.retry()
    }
}

object DailyBackupScheduler {
    private const val UNIQUE_WORK_NAME = "bedrock_daily_world_backup"

    fun syncSchedule(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<DailyBackupWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(24, TimeUnit.HOURS)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        } else {
            wm.cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
