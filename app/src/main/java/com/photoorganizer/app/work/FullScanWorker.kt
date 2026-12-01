package com.photoorganizer.app.work

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.photoorganizer.app.PhotoOrganizerApp
import com.photoorganizer.app.data.ScanState
import com.photoorganizer.app.data.Source
import com.photoorganizer.app.scan.FaceIndexer
import com.photoorganizer.app.scan.MediaScanner

class FullScanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val dao = (applicationContext as PhotoOrganizerApp).db.dao()
        return try {
            dao.upsertScan(ScanState(1, true, 0, 1, "Scanning photos"))
            val photos = MediaScanner.scanPhotos(applicationContext)
            dao.upsertScan(ScanState(1, true, 1, 3, "Scanning documents"))
            val docs = MediaScanner.scanDocs(applicationContext)
            val clustered = MediaScanner.clusterTrips(photos + docs)
            clustered.chunked(200).forEach { dao.upsertAll(it) }

            val profile = dao.faceProfile()
            if (profile != null) {
                val all = dao.allPhotos()
                all.forEachIndexed { i, item ->
                    if (i % 40 == 0) {
                        dao.upsertScan(ScanState(1, true, i, all.size, "Matching your face"))
                    }
                    if (item.source == Source.SCREENSHOT) return@forEachIndexed
                    val hits = FaceIndexer.extract(applicationContext, Uri.parse(item.uri))
                    if (hits.isEmpty()) return@forEachIndexed
                    val (ok, score) = FaceIndexer.matches(profile, hits)
                    if (ok) dao.update(item.copy(hasMyFace = true, faceScore = score))
                }
            }
            dao.upsertScan(ScanState(1, false, 1, 1, "Done"))
            Result.success()
        } catch (e: Exception) {
            dao.upsertScan(ScanState(1, false, 0, 1, "Failed: ${e.message}"))
            Result.failure()
        }
    }
}
