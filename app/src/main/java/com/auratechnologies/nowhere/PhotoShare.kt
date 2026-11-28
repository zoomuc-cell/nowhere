package com.auratechnologies.nowhere

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 사진 보내기: 휴대폰 기본 공유 창(카톡, 문자, 메일, 드라이브 등)으로 사진을 보낸다.
 * 사진 파일은 FileProvider(content://...fileprovider/nowhere_photos/...) 주소로 넘기고
 * 받는 앱에 읽기 권한만 잠깐 준다. iOS는 UIActivityViewController로 같은 동작을 한다.
 */
object PhotoShare {

    /** "사진만 / 사진 + 촬영 정보"를 고른 뒤 공유 창을 연다. */
    fun askAndShare(activity: Activity, records: List<PhotoRecord>, categories: PhotoCategoryStore) {
        if (records.isEmpty()) {
            Toast.makeText(activity, "보낼 사진을 선택해 주세요.", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(activity)
            .setTitle(if (records.size == 1) "사진 보내기" else "사진 ${records.size}장 보내기")
            .setMessage("촬영시각, 위치 좌표, 지도 링크도 글로 함께 보낼까요?")
            .setPositiveButton("정보도 함께") { _, _ -> share(activity, records, categories, true) }
            .setNegativeButton("사진만") { _, _ -> share(activity, records, categories, false) }
            .setNeutralButton("취소", null)
            .show()
    }

    fun share(
        activity: Activity,
        records: List<PhotoRecord>,
        categories: PhotoCategoryStore,
        includeInfo: Boolean
    ) {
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
            Toast.makeText(activity, "사진을 보낼 수 있는 앱이 없습니다.", Toast.LENGTH_LONG).show()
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
                "카테고리: $category\n" +
                "위치: $lat, $lng (±${record.locationAccuracy.toInt()}m)\n" +
                "지도: https://maps.google.com/?q=$lat,$lng"
        }.joinToString("\n\n") + "\n\nNOWHERE로 기록한 사진입니다."
    }
}

/** 카테고리 고르기 / 새로 만들기 / 관리 창. 사진 목록과 촬영 직후에 함께 쓴다. */
object PhotoCategoryDialogs {

    /**
     * 카테고리 하나를 고르는 창. onPicked(null)은 "분류 안 됨".
     * allowSkip이면 "나중에" 버튼을 보여준다(촬영 직후).
     */
    fun pick(
        activity: Activity,
        store: PhotoCategoryStore,
        title: String,
        current: String?,
        allowSkip: Boolean,
        onPicked: (String?) -> Unit
    ) {
        val categories = store.categories()
        val items = categories + PhotoCategoryStore.UNASSIGNED + "+ 새 카테고리 만들기"
        val checked = when (current) {
            null -> categories.size
            else -> categories.indexOf(current).coerceAtLeast(0)
        }

        val builder = AlertDialog.Builder(activity)
            .setTitle(title)

        val onClick = { dialog: android.content.DialogInterface, which: Int ->
            dialog.dismiss()
            when {
                which < categories.size -> onPicked(categories[which])
                which == categories.size -> onPicked(null)
                else -> askName(activity, store, "새 카테고리", "") { name ->
                    if (store.add(name)) onPicked(name.trim().take(PhotoCategoryStore.MAX_NAME_LENGTH))
                }
            }
        }

        if (allowSkip) {
            builder.setItems(items.toTypedArray()) { d, w -> onClick(d, w) }
            builder.setNegativeButton("나중에", null)
        } else {
            builder.setSingleChoiceItems(items.toTypedArray(), checked) { d, w -> onClick(d, w) }
            builder.setNegativeButton("취소", null)
        }

        builder.show()
    }

    /** 카테고리 추가·이름 바꾸기·지우기. 바뀌면 onChanged 호출. */
    fun manage(activity: Activity, store: PhotoCategoryStore, onChanged: () -> Unit) {
        val categories = store.categories()
        val items = categories.map { "$it  ›" } + "+ 새 카테고리 만들기"

        AlertDialog.Builder(activity)
            .setTitle("카테고리 관리")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == categories.size) {
                    askName(activity, store, "새 카테고리", "") { name ->
                        if (store.add(name)) onChanged()
                        manage(activity, store, onChanged)
                    }
                } else {
                    editOne(activity, store, categories[which], onChanged)
                }
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun editOne(activity: Activity, store: PhotoCategoryStore, name: String, onChanged: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(name)
            .setItems(arrayOf("이름 바꾸기", "카테고리 지우기")) { _, which ->
                if (which == 0) {
                    askName(activity, store, "이름 바꾸기", name, except = name) { newName ->
                        if (store.rename(name, newName)) onChanged()
                        manage(activity, store, onChanged)
                    }
                } else {
                    AlertDialog.Builder(activity)
                        .setTitle("'$name' 카테고리를 지울까요?")
                        .setMessage("사진은 지워지지 않고 '${PhotoCategoryStore.UNASSIGNED}'으로 옮겨집니다.")
                        .setPositiveButton("지우기") { _, _ ->
                            store.remove(name)
                            onChanged()
                            manage(activity, store, onChanged)
                        }
                        .setNegativeButton("취소") { _, _ -> manage(activity, store, onChanged) }
                        .show()
                }
            }
            .setNegativeButton("뒤로") { _, _ -> manage(activity, store, onChanged) }
            .show()
    }

    private fun askName(
        activity: Activity,
        store: PhotoCategoryStore,
        title: String,
        initial: String,
        except: String? = null,
        onOk: (String) -> Unit
    ) {
        val input = EditText(activity).apply {
            setText(initial)
            setSelection(initial.length)
            hint = "예: 북한산, 1층 점검"
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }
        val padding = (20 * activity.resources.displayMetrics.density).toInt()
        val wrapper = FrameLayout(activity).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }

        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(wrapper)
            .setPositiveButton("확인") { _, _ ->
                val text = input.text.toString()
                if (store.cleanName(text, except) == null) {
                    Toast.makeText(
                        activity,
                        "이름이 비었거나 이미 있는 카테고리입니다.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    onOk(text)
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }
}
