package org.feyrel.calendar.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.feyrel.calendar.CalendarApplication
import org.feyrel.calendar.crypto.CryptoException

class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? CalendarApplication ?: return Result.success()
        val outcome = app.syncManager.syncNow()
        if (outcome.isSuccess) {
            if (!isStopped) {
                app.syncManager.scheduleNextAfterWorkerSuccess()
            }
            return Result.success()
        }
        val rootCause = outcome.exceptionOrNull()?.let { it.cause ?: it }
        return when (rootCause) {
            is SyncException.NetworkFailure,
            is SyncException.ConcurrencyConflict,
            is SyncException.ServerError -> Result.retry()
            is SyncException.AuthenticationFailed,
            is SyncException.RollbackDetected,
            is SyncException.WeakEtagUnsupported,
            is SyncException.InsecureTransport,
            is CryptoException,
            is SecurityException,
            is IllegalStateException -> Result.failure()
            else -> Result.retry()
        }
    }
}
