package com.auratechnologies.nowhere

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import androidx.exifinterface.media.ExifInterface
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 사진 목록에서 쓰는 작은 사진(썸네일) 로더.
 *
 * 카메라 원본(1200만 화소 ≈ 48MB)을 그대로 화면에 올리면 사진이 많을 때
 * 메모리를 크게 차지해 Google Play 메모리 기준(P90)을 넘거나 앱이 꺼진다.
 * 그래서 화면에 보일 크기만큼만 줄여서 읽고(inSampleSize),
 * 사진 방향(EXIF)도 맞춘 뒤, 작은 캐시에만 잠깐 보관한다.
 * 읽기는 화면 멈춤이 없도록 백그라운드에서 한다.
 */
class PhotoThumbnails(private val context: Context) {

    private val cache = object : LruCache<String, Bitmap>(cacheSizeKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /**
     * [imageView]에 사진을 [reqWidth]x[reqHeight] 칸에 맞는 크기로 줄여서 넣는다.
     * [fit] 이 true 면 칸 안에 통째로 들어가는 크기(크게 보기), false 면 칸을 꽉 채우는 크기(목록).
     */
    fun load(
        imageView: ImageView,
        uriString: String,
        reqWidth: Int,
        reqHeight: Int,
        fit: Boolean = false,
        onFail: () -> Unit = {}
    ) {
        val key = "$uriString@${reqWidth}x$reqHeight${if (fit) "f" else "c"}"
        imageView.tag = key
        cache.get(key)?.let {
            imageView.setImageBitmap(it)
            return
        }
        imageView.setImageDrawable(null)
        if (executor.isShutdown) return
        executor.execute {
            val bitmap = decode(uriString, reqWidth, reqHeight, fit)
            main.post {
                if (bitmap != null) cache.put(key, bitmap)
                // 그 사이 다른 사진으로 바뀐 칸이면 넣지 않는다
                if (imageView.tag != key) return@post
                if (bitmap != null) imageView.setImageBitmap(bitmap) else onFail()
            }
        }
    }

    /** 화면이 가려지거나 메모리가 부족할 때 캐시를 비운다. */
    fun clear() {
        cache.evictAll()
    }

    /** 화면이 닫힐 때 호출: 진행 중인 읽기를 멈추고 캐시를 비운다. */
    fun shutdown() {
        executor.shutdownNow()
        cache.evictAll()
    }

    private fun decode(uriString: String, reqWidth: Int, reqHeight: Int, fit: Boolean): Bitmap? {
        return try {
            val uri = Uri.parse(uriString)
            val resolver = context.contentResolver

            // 1) 크기만 먼저 읽는다.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val rotation = readRotation(uri)
            // 90°/270° 돌아간 사진은 가로·세로를 바꿔서 계산한다.
            val (srcW, srcH) = if (rotation == 90 || rotation == 270) {
                bounds.outHeight to bounds.outWidth
            } else {
                bounds.outWidth to bounds.outHeight
            }

            // 2) 화면에 필요한 크기보다 작아지지 않는 범위에서 최대한 줄여 읽는다.
            val scaleW = reqWidth.toDouble() / srcW
            val scaleH = reqHeight.toDouble() / srcH
            val needed = if (fit) minOf(scaleW, scaleH) else maxOf(scaleW, scaleH)
            var sample = 1
            while (1.0 / (sample * 2) >= needed) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return null

            // 3) 사진 방향대로 돌린다.
            if (rotation == 0) return bitmap
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap) bitmap.recycle()
            rotated
        } catch (e: Throwable) {
            // OutOfMemoryError 도 잡아서 사진 한 장 때문에 화면이 꺼지지 않게 한다.
            null
        }
    }

    private fun readRotation(uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private companion object {
        /** 앱이 쓸 수 있는 메모리의 1/8 만 캐시로 쓴다 (KB 단위). */
        fun cacheSizeKb(): Int = (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
    }
}
