package com.photoorganizer.app.scan

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.photoorganizer.app.data.MediaItem
import com.photoorganizer.app.data.MediaType
import com.photoorganizer.app.data.Source
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object MediaScanner {
    private val docExt = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf"
    )

    fun detectSource(path: String?, name: String?): Source {
        val p = "${path.orEmpty()}/${name.orEmpty()}".lowercase(Locale.US)
        return when {
            "whatsapp" in p || Regex("img-.*-wa", RegexOption.IGNORE_CASE).containsMatchIn(p) -> Source.WHATSAPP
            "shareit" in p || "share it" in p || "anyshare" in p -> Source.SHAREIT
            "screenshot" in p -> Source.SCREENSHOT
            "telegram" in p -> Source.TELEGRAM
            "dcim" in p -> Source.CAMERA
            "download" in p -> Source.DOWNLOAD
            else -> Source.OTHER
        }
    }

    fun loadSampled(cr: ContentResolver, uri: Uri, maxSide: Int = 512): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    fun dHash(bitmap: Bitmap): String {
        val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        val pixels = IntArray(9 * 8)
        small.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        if (small !== bitmap) small.recycle()
        var bits = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val l = lum(pixels[y * 9 + x])
                val r = lum(pixels[y * 9 + x + 1])
                if (l > r) bits = bits or (1L shl bit)
                bit++
            }
        }
        return java.lang.Long.toUnsignedString(bits, 16).padStart(16, '0')
    }

    fun hamming(a: String?, b: String?): Int {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return 64
        return try {
            java.lang.Long.bitCount(a.toLong(16) xor b.toLong(16))
        } catch (_: Exception) {
            64
        }
    }

    fun streamHash(cr: ContentResolver, uri: Uri, size: Long): String? {
        val md = MessageDigest.getInstance("SHA-256")
        cr.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            var remaining = 65536
            while (remaining > 0) {
                val n = input.read(buf, 0, min(buf.size, remaining))
                if (n <= 0) break
                md.update(buf, 0, n)
                remaining -= n
            }
        } ?: return null
        return size.toString() + ":" + md.digest().joinToString("") { "%02x".format(it) }
    }

    fun readExif(cr: ContentResolver, uri: Uri): Triple<Long?, Double?, Double?> {
        return try {
            cr.openInputStream(uri)?.use { input: InputStream ->
                val exif = ExifInterface(input)
                val latLong = FloatArray(2)
                val hasGps = exif.getLatLong(latLong)
                val t = parseExifDate(
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                )
                Triple(
                    t,
                    if (hasGps) latLong[0].toDouble() else null,
                    if (hasGps) latLong[1].toDouble() else null
                )
            } ?: Triple(null, null, null)
        } catch (_: Exception) {
            Triple(null, null, null)
        }
    }

    fun scanPhotosFast(context: Context, onBatch: (List<MediaItem>) -> Unit): Int {
        val cr = context.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val pathCol = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Images.Media.RELATIVE_PATH else MediaStore.Images.Media.DATA
        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            pathCol
        )
        if (Build.VERSION.SDK_INT >= 29) {
            projection.add(MediaStore.Images.Media.IS_PENDING)
        }
        val selection = if (Build.VERSION.SDK_INT >= 29)
            "${MediaStore.Images.Media.IS_PENDING}=0" else null

        var total = 0
        val batch = ArrayList<MediaItem>(100)
        cr.query(
            collection,
            projection.toTypedArray(),
            selection,
            null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameI = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val mimeI = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val takenI = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val addedI = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeI = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val pathI = c.getColumnIndex(pathCol)
            while (c.moveToNext()) {
                try {
                    val id = c.getLong(idI)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val name = c.getString(nameI)
                    val mime = c.getString(mimeI) ?: "image/jpeg"
                    val size = c.getLong(sizeI)
                    val path = if (pathI >= 0) c.getString(pathI) else null
                    val dateTaken = c.getLong(takenI).takeIf { it > 0L }
                    val dateAddedRaw = c.getLong(addedI).takeIf { it > 0L }
                    val dateAdded = dateAddedRaw?.let { if (it < 10_000_000_000L) it * 1000 else it }
                    batch.add(
                        MediaItem(
                            uri = uri.toString(),
                            path = path,
                            name = name,
                            mime = mime,
                            size = size,
                            takenAt = dateTaken ?: dateAdded,
                            lat = null,
                            lon = null,
                            source = detectSource(path, name),
                            type = MediaType.PHOTO,
                            fileHash = null,
                            phash = null,
                            tripId = null
                        )
                    )
                    if (batch.size >= 100) {
                        total += batch.size
                        onBatch(ArrayList(batch))
                        batch.clear()
                    }
                } catch (_: Exception) { }
            }
        }
        if (batch.isNotEmpty()) {
            total += batch.size
            onBatch(batch)
        }
        return total
    }

    fun enrichPhoto(context: Context, item: MediaItem): MediaItem {
        val cr = context.contentResolver
        val uri = Uri.parse(item.uri)
        val (exifTime, lat, lon) = try { readExif(cr, uri) } catch (_: Exception) {
            Triple(null, null, null)
        }
        val hash = try { streamHash(cr, uri, item.size) } catch (_: Exception) { item.fileHash }
        var phash = item.phash
        try {
            loadSampled(cr, uri, 64)?.let { bmp ->
                phash = dHash(bmp)
                bmp.recycle()
            }
        } catch (_: Exception) { }
        return item.copy(
            takenAt = exifTime ?: item.takenAt,
            lat = lat ?: item.lat,
            lon = lon ?: item.lon,
            fileHash = hash,
            phash = phash
        )
    }

    fun scanDocs(context: Context): List<MediaItem> {
        val cr = context.contentResolver
        val found = LinkedHashMap<String, MediaItem>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATA
        )
        try {
            cr.query(collection, projection, null, null, null)?.use { c ->
                val idI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val mimeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val addedI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
                val sizeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dataI = c.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                while (c.moveToNext()) {
                    val name = c.getString(nameI) ?: continue
                    val mime = c.getString(mimeI) ?: ""
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    val isDoc = ext in docExt || mime.startsWith("application/")
                    if (!isDoc) continue
                    if (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")) continue
                    val id = c.getLong(idI)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val added = c.getLong(addedI).let { if (it < 10_000_000_000L) it * 1000 else it }
                    val path = if (dataI >= 0) c.getString(dataI) else null
                    found[uri.toString()] = MediaItem(
                        uri = uri.toString(),
                        path = path,
                        name = name,
                        mime = mime.ifBlank { mimeForExt(ext) },
                        size = c.getLong(sizeI),
                        takenAt = added,
                        lat = null,
                        lon = null,
                        source = detectSource(path, name),
                        type = MediaType.DOC,
                        fileHash = null,
                        phash = null,
                        tripId = null
                    )
                }
            }
        } catch (_: Exception) { }

        listOf(
            File("/storage/emulated/0/WhatsApp/Media/WhatsApp Documents"),
            File("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents"),
            File("/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Documents"),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        ).forEach { dir ->
            if (dir != null && dir.exists()) walkDocs(dir, found)
        }
        return found.values.toList()
    }

    fun clusterTrips(items: List<MediaItem>, gapMs: Long = 36L * 3600_000L): List<MediaItem> {
        val photos = items.filter { it.type == MediaType.PHOTO && it.takenAt != null }
            .sortedBy { it.takenAt }
        if (photos.isEmpty()) return items
        var trip = 0
        var lastTime = photos.first().takenAt!!
        var lastLat = photos.first().lat
        var lastLon = photos.first().lon
        val mapped = HashMap<String, String>()
        for (p in photos) {
            val t = p.takenAt!!
            val dist = haversine(lastLat, lastLon, p.lat, p.lon)
            val far = dist != null && dist > 50_000
            val gap = t - lastTime
            if (gap > gapMs && (far || dist == null)) trip++
            else if (gap > gapMs * 3) trip++
            mapped[p.uri] = "trip_$trip"
            lastTime = t
            if (p.lat != null) {
                lastLat = p.lat
                lastLon = p.lon
            }
        }
        return items.map { it.copy(tripId = mapped[it.uri] ?: it.tripId) }
    }

    fun collectDocsToFolder(items: List<MediaItem>): File {
        val dest = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "PhotoOrganizerDocs"
        )
        dest.mkdirs()
        items.filter { it.type == MediaType.DOC }.forEach { item ->
            val srcPath = item.path ?: return@forEach
            val src = File(srcPath)
            if (!src.exists() || !src.isFile) return@forEach
            val target = File(dest, src.name)
            if (!target.exists()) src.copyTo(target, overwrite = false)
        }
        return dest
    }

    private fun walkDocs(dir: File, found: MutableMap<String, MediaItem>) {
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.isDirectory) {
                if (f.name.startsWith(".")) continue
                walkDocs(f, found)
            } else {
                val ext = f.extension.lowercase(Locale.US)
                if (ext !in docExt) continue
                val uri = Uri.fromFile(f).toString()
                if (found.containsKey(uri)) continue
                found[uri] = MediaItem(
                    uri = uri,
                    path = f.absolutePath,
                    name = f.name,
                    mime = mimeForExt(ext),
                    size = f.length(),
                    takenAt = f.lastModified(),
                    lat = null,
                    lon = null,
                    source = detectSource(f.absolutePath, f.name),
                    type = MediaType.DOC,
                    fileHash = null,
                    phash = null,
                    tripId = null
                )
            }
        }
    }

    private fun mimeForExt(ext: String) = when (ext) {
        "pdf" -> "application/pdf"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "txt" -> "text/plain"
        "csv" -> "text/csv"
        "rtf" -> "application/rtf"
        else -> "application/octet-stream"
    }

    private fun parseExifDate(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return try {
            val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            sdf.timeZone = TimeZone.getDefault()
            sdf.parse(raw)?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun lum(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 30 + g * 59 + b * 11) / 100
    }

    private fun haversine(lat1: Double?, lon1: Double?, lat2: Double?, lon2: Double?): Double? {
        if (lat1 == null || lon1 == null || lat2 == null || lon2 == null) return null
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
        return 2 * r * asin(sqrt(a))
    }
}
