package com.example.npucourse.notification

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/**
 * Periodic belt-and-suspenders reconcile for alarms wiped by OEM battery managers or
 * Doze edge cases while the app itself is never reopened. The reconcile is a cheap
 * no-op whenever nothing has drifted.
 */
class ReminderPatrolWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        (applicationContext as com.example.npucourse.NpuCourseApp).archiveRepository.cleanupExpiredArchives()
        ReminderReconcileRunner.run(applicationContext, ReminderReconcileTrigger.PERIODIC_PATROL)
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.e(TAG, "Periodic reminder patrol failed (attempt $runAttemptCount)", error)
        if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
    }

    companion object {
        private const val TAG = "ReminderPatrolWorker"
        const val UNIQUE_WORK_NAME = "reminder_reconcile_patrol"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
