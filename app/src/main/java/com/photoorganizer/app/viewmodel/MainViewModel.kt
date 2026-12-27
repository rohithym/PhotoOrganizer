package com.photoorganizer.app.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.photoorganizer.app.PhotoOrganizerApp
import com.photoorganizer.app.data.DuplicateGroup
import com.photoorganizer.app.data.FaceProfile
import com.photoorganizer.app.data.KeepState
import com.photoorganizer.app.data.MediaItem
import com.photoorganizer.app.data.MediaType
import com.photoorganizer.app.data.ScanState
import com.photoorganizer.app.data.Source
import com.photoorganizer.app.data.TripAlbum
import com.photoorganizer.app.scan.DuplicateGrouper
import com.photoorganizer.app.scan.FaceIndexer
import com.photoorganizer.app.scan.MediaScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = (app as PhotoOrganizerApp).db.dao()
    private var scanJob: Job? = null

    val items: StateFlow<List<MediaItem>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val scan = dao.observeScan()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val face = dao.observeFace()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val trips: StateFlow<List<TripAlbum>> = items.map { list ->
        list.filter { it.type == MediaType.PHOTO && it.tripId != null }
            .groupBy { it.tripId!! }
            .map { (id, group) ->
                val times = group.mapNotNull { it.takenAt }
                TripAlbum(
                    tripId = id,
                    title = tripTitle(times),
                    coverUri = group.firstOrNull { it.source == Source.CAMERA }?.uri
                        ?: group.first().uri,
                    count = group.size,
                    startAt = times.minOrNull(),
                    endAt = times.maxOrNull()
                )
            }
            .sortedByDescending { it.startAt ?: 0L }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val duplicates: StateFlow<List<DuplicateGroup>> = items.map { list ->
        DuplicateGrouper.group(list)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun startScan() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            try {
                dao.upsertScan(ScanState(1, true, 0, 0, "Listing photos"))
                val count = MediaScanner.scanPhotosFast(ctx) { batch ->
                    kotlinx.coroutines.runBlocking { dao.upsertAll(batch) }
                }
                dao.upsertScan(ScanState(1, true, count, count, "Found $count photos. Grouping trips"))

                val all = dao.allPhotos()
                val clustered = MediaScanner.clusterTrips(all)
                clustered.chunked(200).forEach { dao.upsertAll(it) }

                dao.upsertScan(ScanState(1, true, count, count, "Scanning documents"))
                val docs = MediaScanner.scanDocs(ctx)
                if (docs.isNotEmpty()) dao.upsertAll(docs)

                dao.upsertScan(ScanState(1, true, 0, count, "Indexing details for dupes"))
                val photos = dao.allPhotos()
                photos.forEachIndexed { i, item ->
                    if (!scanJob!!.isActive) return@launch
                    try {
                        dao.update(MediaScanner.enrichPhoto(ctx, item))
                    } catch (_: Exception) { }
                    if (i % 25 == 0) {
                        dao.upsertScan(
                            ScanState(1, true, i + 1, photos.size, "Details ${i + 1} / ${photos.size}")
                        )
                    }
                }

                val profile = dao.faceProfile()
                if (profile != null) {
                    val again = dao.allPhotos()
                    again.forEachIndexed { i, item ->
                        if (item.source == Source.SCREENSHOT) return@forEachIndexed
                        val hits = FaceIndexer.extract(ctx, Uri.parse(item.uri))
                        if (hits.isEmpty()) return@forEachIndexed
                        val (ok, score) = FaceIndexer.matches(profile, hits)
                        if (ok) dao.update(item.copy(hasMyFace = true, faceScore = score))
                        if (i % 40 == 0) {
                            dao.upsertScan(ScanState(1, true, i, again.size, "Matching face"))
                        }
                    }
                }

                val clustered2 = MediaScanner.clusterTrips(dao.allPhotos() + docs)
                clustered2.chunked(200).forEach { dao.upsertAll(it) }
                dao.upsertScan(ScanState(1, false, count, count, "Done: $count photos"))
            } catch (e: Exception) {
                dao.upsertScan(ScanState(1, false, 0, 1, "Failed: ${e.message}"))
            }
        }
    }

    fun enroll(uris: List<Uri>) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val embeddings = ArrayList<FloatArray>()
                val hashes = ArrayList<String>()
                uris.forEach { uri ->
                    FaceIndexer.extract(getApplication(), uri).forEach { hit ->
                        embeddings.add(hit.embedding)
                        hashes.add(hit.dhash)
                    }
                }
                if (embeddings.isEmpty()) return@withContext
                dao.upsertFace(
                    FaceProfile(
                        embeddingCsv = FaceIndexer.floatsToCsv(FaceIndexer.average(embeddings)),
                        dhashesCsv = hashes.joinToString(","),
                        enrolledCount = embeddings.size
                    )
                )
            }
            startScan()
        }
    }

    fun setKeep(item: MediaItem, keep: KeepState) {
        viewModelScope.launch { dao.update(item.copy(keep = keep)) }
    }

    fun removeFromIndex(uris: List<String>) {
        viewModelScope.launch { dao.deleteUris(uris) }
    }

    fun collectDocs(onDone: (String) -> Unit) {
        viewModelScope.launch {
            val dest = withContext(Dispatchers.IO) {
                MediaScanner.collectDocsToFolder(items.value)
            }
            onDone(dest.absolutePath)
        }
    }

    fun collectDuplicates(onDone: (String) -> Unit) {
        viewModelScope.launch {
            val dest = withContext(Dispatchers.IO) {
                DuplicateGrouper.collectExtras(getApplication(), duplicates.value)
            }
            onDone(dest.absolutePath)
        }
    }

    fun extraUris(group: DuplicateGroup) = DuplicateGrouper.extraUris(group)

    private fun tripTitle(times: List<Long>): String {
        if (times.isEmpty()) return "Unknown trip"
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        val a = fmt.format(Date(times.min()))
        val b = fmt.format(Date(times.max()))
        return if (a == b) a else "$a – $b"
    }
}
