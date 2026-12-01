package com.photoorganizer.app.scan

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.photoorganizer.app.data.FaceProfile
import kotlin.math.sqrt

object FaceIndexer {
    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setMinFaceSize(0.12f)
                .build()
        )
    }

    data class FaceHit(val embedding: FloatArray, val dhash: String)

    fun extract(context: Context, uri: Uri): List<FaceHit> {
        val bmp = MediaScanner.loadSampled(context.contentResolver, uri, 640) ?: return emptyList()
        return try {
            val image = InputImage.fromBitmap(bmp, 0)
            val faces = Tasks.await(detector.process(image))
            faces.mapNotNull { face -> toHit(bmp, face) }
        } catch (_: Exception) {
            emptyList()
        } finally {
            bmp.recycle()
        }
    }

    fun average(embeddings: List<FloatArray>): FloatArray {
        val dim = embeddings.first().size
        val acc = FloatArray(dim)
        embeddings.forEach { e ->
            for (i in 0 until dim) acc[i] += e[i]
        }
        val n = embeddings.size.toFloat()
        for (i in 0 until dim) acc[i] /= n
        return acc
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var na = 0f
        var nb = 0f
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val d = sqrt(na) * sqrt(nb)
        return if (d == 0f) 0f else dot / d
    }

    fun matches(profile: FaceProfile, hits: List<FaceHit>): Pair<Boolean, Float> {
        val target = csvToFloats(profile.embeddingCsv) ?: return false to 0f
        val enrolled = profile.dhashesCsv.split(",").filter { it.isNotBlank() }
        var best = 0f
        for (hit in hits) {
            val c = cosine(target, hit.embedding)
            if (c > best) best = c
            val near = enrolled.any { MediaScanner.hamming(it, hit.dhash) <= 10 }
            if (c >= 0.90f || (c >= 0.84f && near) || near) return true to c
        }
        return false to best
    }

    fun floatsToCsv(v: FloatArray) = v.joinToString(",") { it.toString() }

    fun csvToFloats(s: String): FloatArray? {
        if (s.isBlank()) return null
        return s.split(",").map { it.toFloat() }.toFloatArray()
    }

    private fun toHit(bmp: Bitmap, face: Face): FaceHit? {
        val box = face.boundingBox
        val emb = embedding(face, bmp.width, bmp.height) ?: return null
        val l = box.left.coerceAtLeast(0)
        val t = box.top.coerceAtLeast(0)
        val w = box.width().coerceAtMost(bmp.width - l).coerceAtLeast(8)
        val h = box.height().coerceAtMost(bmp.height - t).coerceAtLeast(8)
        val crop = Bitmap.createBitmap(bmp, l, t, w, h)
        val hash = MediaScanner.dHash(crop)
        crop.recycle()
        return FaceHit(emb, hash)
    }

    private fun embedding(face: Face, imgW: Int, imgH: Int): FloatArray? {
        val box = face.boundingBox
        if (box.width() <= 0 || box.height() <= 0) return null
        fun lm(type: Int): Pair<Float, Float> {
            val p = face.getLandmark(type)?.position
            val x = ((p?.x ?: box.exactCenterX()) - box.left) / box.width()
            val y = ((p?.y ?: box.exactCenterY()) - box.top) / box.height()
            return x to y
        }
        val le = lm(FaceLandmark.LEFT_EYE)
        val re = lm(FaceLandmark.RIGHT_EYE)
        val nose = lm(FaceLandmark.NOSE_BASE)
        val mouth = lm(FaceLandmark.MOUTH_BOTTOM)
        val lc = lm(FaceLandmark.LEFT_CHEEK)
        val rc = lm(FaceLandmark.RIGHT_CHEEK)
        return floatArrayOf(
            le.first, le.second, re.first, re.second,
            nose.first, nose.second, mouth.first, mouth.second,
            lc.first, lc.second, rc.first, rc.second,
            face.headEulerAngleX / 90f,
            face.headEulerAngleY / 90f,
            face.headEulerAngleZ / 90f,
            box.width().toFloat() / imgW,
            box.height().toFloat() / imgH
        )
    }
}
