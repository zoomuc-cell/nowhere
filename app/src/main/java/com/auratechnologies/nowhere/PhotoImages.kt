package com.auratechnologies.nowhere

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

object PhotoImages {

    /**
     * 사진을 긴 변이 maxSide 이하가 되게 줄여 data URL로 만든다. 읽을 수 없으면 null.
     * 원본을 그대로 쓰면 사진이 많을 때 메모리가 부족해 앱이 꺼진다.
     */
    fun dataUrl(context: Context, uriString: String, maxSide: Int, quality: Int = 82): String? {
        return try {
            val resolver = context.contentResolver
            val uri = Uri.parse(uriString)

            // 1) 크기만 먼저 읽는다 (사진 전체를 메모리에 올리지 않음).
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = resolver.openInputStream(uri) ?: return null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            // 2) 필요한 만큼만 줄여서 읽는다.
            var sampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= maxSide) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            var bitmap = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return null

            // 3) 긴 변을 정확히 맞추고, 사진 방향(EXIF)대로 돌린다.
            val longSide = maxOf(bitmap.width, bitmap.height)
            val scale = if (longSide > maxSide) maxSide.toFloat() / longSide else 1f
            val rotation = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
            if (scale != 1f || rotation != 0) {
                val matrix = Matrix()
                matrix.postScale(scale, scale)
                matrix.postRotate(rotation.toFloat())
                val transformed =
                    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (transformed != bitmap) bitmap.recycle()
                bitmap = transformed
            }

            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            bitmap.recycle()
            "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            // OutOfMemoryError도 잡아서 사진 한 장 때문에 화면 전체가 꺼지지 않게 한다.
            null
        }
    }
}
