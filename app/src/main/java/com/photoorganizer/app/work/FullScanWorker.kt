package com.photoorganizer.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class FullScanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = Result.success()
}
