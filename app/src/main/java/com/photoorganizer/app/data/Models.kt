package com.photoorganizer.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class Source { CAMERA, WHATSAPP, SHAREIT, TELEGRAM, SCREENSHOT, DOWNLOAD, OTHER }
enum class MediaType { PHOTO, DOC }
enum class KeepState { UNKNOWN, KEEP, DELETE }

@Entity(
    tableName = "media_item",
    indices = [
        Index("tripId"),
        Index("type"),
        Index("hasMyFace"),
        Index("fileHash"),
        Index("source")
    ]
)
data class MediaItem(
    @PrimaryKey val uri: String,
    val path: String?,
    val name: String?,
    val mime: String,
    val size: Long,
    val takenAt: Long?,
    val lat: Double?,
    val lon: Double?,
    val source: Source,
    val type: MediaType,
    val fileHash: String?,
    val phash: String?,
    val tripId: String?,
    val hasMyFace: Boolean = false,
    val faceScore: Float = 0f,
    val keep: KeepState = KeepState.UNKNOWN
)

@Entity(tableName = "face_profile")
data class FaceProfile(
    @PrimaryKey val id: Int = 1,
    val embeddingCsv: String,
    val dhashesCsv: String,
    val enrolledCount: Int
)

@Entity(tableName = "scan_state")
data class ScanState(
    @PrimaryKey val id: Int = 1,
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val message: String = ""
)

data class TripAlbum(
    val tripId: String,
    val title: String,
    val coverUri: String?,
    val count: Int,
    val startAt: Long?,
    val endAt: Long?
)

data class DuplicateGroup(
    val id: String,
    val exact: Boolean,
    val items: List<MediaItem>,
    val keepUri: String,
    val wastedBytes: Long
)
