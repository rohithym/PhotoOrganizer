package com.photoorganizer.app.scan

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.photoorganizer.app.data.DuplicateGroup
import com.photoorganizer.app.data.MediaItem
import com.photoorganizer.app.data.MediaType
import com.photoorganizer.app.data.Source
import java.io.File
import java.io.FileInputStream

object DuplicateGrouper {
    fun group(items: List<MediaItem>, hammingMax: Int = 8): List<DuplicateGroup> {
        val photos = items.filter { it.type == MediaType.PHOTO }
        val used = HashSet<String>()
        val out = ArrayList<DuplicateGroup>()

        photos.filter { !it.fileHash.isNullOrBlank() }
            .groupBy { it.fileHash }
            .values
            .filter { it.size > 1 }
            .forEach { list ->
                list.forEach { used.add(it.uri) }
                out += toGroup("ex_" + list.first().fileHash, true, list)
            }

        val rest = photos.filter { it.uri !in used && !it.phash.isNullOrBlank() }
        rest.groupBy { similarKey(it) }.forEach { (_, bucket) ->
            if (bucket.size < 2) return@forEach
            if (bucket.size > 800) {
                bucket.groupBy { it.phash }.values.filter { it.size > 1 }.forEach { list ->
                    list.forEach { used.add(it.uri) }
                    out += toGroup("sim_" + list.first().phash, false, list)
                }
                return@forEach
            }
            val uf = UF(bucket.size)
            for (i in bucket.indices) {
                for (j in i + 1 until bucket.size) {
                    if (MediaScanner.hamming(bucket[i].phash, bucket[j].phash) <= hammingMax) {
                        uf.union(i, j)
                    }
                }
            }
            uf.components().forEach { idxs ->
                if (idxs.size < 2) return@forEach
                val list = idxs.map { bucket[it] }
                list.forEach { used.add(it.uri) }
                out += toGroup("sim_" + list.minOf { it.uri }, false, list)
            }
        }
        return out.sortedByDescending { it.wastedBytes }
    }

    fun collectExtras(context: Context, groups: List<DuplicateGroup>): File {
        val dest = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "PhotoOrganizerDuplicates"
        )
        dest.mkdirs()
        groups.forEachIndexed { i, g ->
            val dir = File(dest, (if (g.exact) "exact_" else "similar_") + i.toString().padStart(3, '0'))
            dir.mkdirs()
            g.items.filter { it.uri != g.keepUri }.forEach { item ->
                copyOne(context, item, dir)
            }
        }
        return dest
    }

    fun extraUris(group: DuplicateGroup): List<String> =
        group.items.map { it.uri }.filter { it != group.keepUri }

    private fun toGroup(id: String, exact: Boolean, list: List<MediaItem>): DuplicateGroup {
        val keep = pickKeep(list)
        val wasted = list.filter { it.uri != keep.uri }.sumOf { it.size }
        return DuplicateGroup(id, exact, list.sortedByDescending { it.size }, keep.uri, wasted)
    }

    private fun pickKeep(list: List<MediaItem>): MediaItem {
        return list.maxWith(
            compareBy<MediaItem> {
                when (it.source) {
                    Source.CAMERA -> 3
                    Source.SCREENSHOT -> 0
                    Source.WHATSAPP, Source.SHAREIT -> 1
                    else -> 2
                }
            }
                .thenBy { it.size }
                .thenBy { it.hasMyFace }
                .thenBy { it.faceScore }
        )
    }

    private fun similarKey(item: MediaItem): String {
        return item.tripId ?: ("day_" + ((item.takenAt ?: 0L) / 86_400_000L))
    }

    private fun copyOne(context: Context, item: MediaItem, dir: File) {
        val name = item.name ?: "dup.jpg"
        val target = unique(dir, name)
        try {
            val uri = Uri.parse(item.uri)
            if (uri.scheme == "file") {
                val src = File(uri.path ?: return)
                if (src.exists()) src.copyTo(target, overwrite = false)
                return
            }
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: item.path?.let { p ->
                val src = File(p)
                if (src.exists()) FileInputStream(src).use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
        } catch (_: Exception) { }
    }

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "jpg")
        var i = 1
        while (f.exists()) {
            f = File(dir, "${base}_$i.$ext")
            i++
        }
        return f
    }

    private class UF(n: Int) {
        private val p = IntArray(n) { it }
        private val r = IntArray(n)
        fun find(x: Int): Int {
            var i = x
            while (p[i] != i) {
                p[i] = p[p[i]]
                i = p[i]
            }
            return i
        }
        fun union(a: Int, b: Int) {
            val x = find(a)
            val y = find(b)
            if (x == y) return
            if (r[x] < r[y]) p[x] = y
            else if (r[x] > r[y]) p[y] = x
            else {
                p[y] = x
                r[x]++
            }
        }
        fun components(): Collection<List<Int>> =
            (0 until p.size).groupBy { find(it) }.values
    }
}
