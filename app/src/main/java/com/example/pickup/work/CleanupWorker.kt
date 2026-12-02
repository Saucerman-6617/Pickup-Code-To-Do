package com.example.pickup.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.pickup.data.PickupRepository
import java.util.concurrent.TimeUnit

/** 只做归档与清理，不参与刷新；周期 24h，无网络约束 */
class CleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        runCatching { PickupRepository.runCleanup(applicationContext) }
        return Result.success()
    }

    companion object {
        private const val NAME = "pickup_cleanup"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<CleanupWorker>(
                24, TimeUnit.HOURS,
                // 清理任务不是紧急的，6h 弹性窗口让系统能在 Doze 维护窗口里稳定调度，
                // 避免默认 12h flex 导致的"周期到了但等不到执行窗口"。
                6, TimeUnit.HOURS
            )
                .setConstraints(Constraints.Builder().setRequiresDeviceIdle(false).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
