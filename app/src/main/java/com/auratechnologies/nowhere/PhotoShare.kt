package com.auratechnologies.nowhere

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 사진 보내기: 휴대폰 기본 공유 창(카톡, 문자, 메일, 드라이브 등)으로 사진을 보낸다.
 * 사진 파일은 FileProvider(content://...fileprovider/nowhere_photos/...) 주소로 넘기고
 * 받는 앱에 읽기 권한만 잠깐 준다. iOS는 UIActivityViewController로 같은 동작을 한다.
 */
object PhotoShare {

    fun share(
        activity: Activity,
        records: List<PhotoRecord>,
        categories: PhotoCategoryStore,
        includeInfo: Boolean
    ) {
        if (records.isEmpty()) return
        val uris = records.map { Uri.parse(it.photoUri) }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }

        intent.type = "image/jpeg"
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        // 받는 앱에 사진 읽기 권한이 확실히 전달되도록 ClipData에도 넣는다.
        val clip = ClipData.newRawUri("NOWHERE 사진", uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip

        if (includeInfo) {
            intent.putExtra(Intent.EXTRA_TEXT, infoText(records, categories))
        }
        intent.putExtra(Intent.EXTRA_SUBJECT, "NOWHERE 현장 사진")

        try {
            activity.startActivity(Intent.createChooser(intent, "사진 보내기"))
        } catch (_: Exception) {
            Toast.makeText(activity, "사진을 보낼 수 있는 앱이 없어요.", Toast.LENGTH_LONG).show()
        }
    }

    fun infoText(records: List<PhotoRecord>, categories: PhotoCategoryStore): String {
        val dateFormat = SimpleDateFormat("yyyy년 MM월 dd일 HH:mm", Locale.KOREA)

        return records.sortedBy { it.timestamp }.mapIndexed { index, record ->
            val lat = String.format(Locale.US, "%.6f", record.latitude)
            val lng = String.format(Locale.US, "%.6f", record.longitude)
            val category = categories.categoryOf(record.id) ?: PhotoCategoryStore.UNASSIGNED
            val head = if (records.size > 1) "[${index + 1}] " else ""

            "${head}촬영시각: ${dateFormat.format(Date(record.timestamp))}\n" +
                "분류: $category\n" +
                "위치: $lat, $lng (±${record.locationAccuracy.toInt()}m)\n" +
                "지도: https://maps.google.com/?q=$lat,$lng"
        }.joinToString("\n\n") + "\n\nNOWHERE로 기록한 사진입니다."
    }
}
