package com.patronhubdevs.callsmsguard.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.patronhubdevs.callsmsguard.GuardApplication
import java.util.concurrent.TimeUnit

/**
 * Twice a day: prune call history and events older than the retention period (quarantined messages
 * are never pruned) and notice whether the call-screening or SMS role was granted or revoked.
 * No network access, no constraints that would delay it indefinitely.
 */
class MaintenanceWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        (applicationContext as GuardApplication).container.runMaintenance()
        Result.success()
    } catch (t: Throwable) {
        Result.retry()
    }
}

object MaintenanceScheduler {
    private const val NAME = "maintenance"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<MaintenanceWorker>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
