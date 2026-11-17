package com.patronhubdevs.callsmsguard.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.patronhubdevs.callsmsguard.GuardApplication
import java.util.concurrent.TimeUnit

/** Retries one MMS after the delay chosen by MmsRetryPolicy. Survives process death and reboot. */
class MmsRetryWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1L)
        if (id < 0) return Result.success()
        return try {
            (applicationContext as GuardApplication).container.mmsEngine.retry(id)
            Result.success()
        } catch (t: Throwable) {
            Result.failure() // the engine records its own failure state; never loop here
        }
    }

    companion object { const val KEY_ID = "mms_id" }
}

object MmsRetryScheduler {
    fun schedule(context: Context, recordId: Long, delayMillis: Long) {
        val request = OneTimeWorkRequestBuilder<MmsRetryWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(MmsRetryWorker.KEY_ID to recordId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("mms-retry-$recordId", ExistingWorkPolicy.REPLACE, request)
    }
}
