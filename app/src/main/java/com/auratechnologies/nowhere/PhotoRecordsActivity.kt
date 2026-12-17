package com.auratechnologies.nowhere

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.SensorManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PhotoRecordsActivity : AppCompatActivity() {

    companion object {
        private const val FILTER_ALL = "__all__"
        private const val CARD_IMAGE_HEIGHT = 520
    }

    private lateinit var photoDatabase: PhotoDatabase
    private lateinit var categoryStore: PhotoCategoryStore

    // 현재 보고 있는 카테고리(전체 / 카테고리 이름 / 분류 안 됨)
    private var filter: String = FILTER_ALL

    // 여러 장 선택 모드
    private var selecting = false
    private val selectedIds = linkedSetOf<String>()

    private lateinit var root: LinearLayout
    private var listScrollY = 0

    // 사진은 화면 크기만큼만 줄여서 읽는다 (원본을 올리면 메모리를 크게 차지함)
    private lateinit var thumbnails: PhotoThumbnails
    private var releasedWhileHidden = false

    private val accent = Color.rgb(21, 101, 192)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        photoDatabase = PhotoDatabase(this)
        categoryStore = PhotoCategoryStore(this)
        thumbnails = PhotoThumbnails(this)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Color.rgb(245, 247, 249))
        }
        setContentView(root)

        render()
    }

    override fun onStart() {
        super.onStart()
        if (releasedWhileHidden) {
            releasedWhileHidden = false
            render()
        }
    }

    // 화면이 가려지면(다른 앱으로 가거나 공유 창이 뜨면) 사진 메모리를 놓아준다.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            root.removeAllViews()
            thumbnails.clear()
            releasedWhileHidden = true
        }
    }

    override fun onDestroy() {
        thumbnails.shutdown()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 메모리가 부족하다는 신호가 오면 캐시를 비운다 (화면에 보이는 사진은 그대로)
        @Suppress("DEPRECATION")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) thumbnails.clear()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selecting) {
            selecting = false
            selectedIds.clear()
            render()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    /** 화면 전체를 현재 상태(필터·선택)에 맞게 다시 그린다. */
    private fun render() {
        root.removeAllViews()

        val allRecords = photoDatabase.getAll().sortedByDescending { it.timestamp }
        val categories = categoryStore.categories()

        // 지워진 카테고리를 보고 있었다면 전체로 돌아간다
        if (filter != FILTER_ALL && filter != PhotoCategoryStore.UNASSIGNED && filter !in categories) {
            filter = FILTER_ALL
        }

        val records = allRecords.filter { matchesFilter(it) }
        selectedIds.retainAll(allRecords.map { it.id }.toSet())

        val title = TextView(this).apply {
            text = "촬영 사진 기록"
            textSize = 26f
            setTextColor(Color.rgb(25, 35, 45))
            setPadding(0, 12, 0, 8)
        }
        root.addView(title)

        val countText = TextView(this).apply {
            text = if (filter == FILTER_ALL) {
                "저장된 현장 사진 ${allRecords.size}장"
            } else {
                "'${filter}' 사진 ${records.size}장 · 전체 ${allRecords.size}장"
            }
            textSize = 15f
            setTextColor(Color.DKGRAY)
            setPadding(0, 0, 0, 16)
        }
        root.addView(countText)

        if (allRecords.isNotEmpty()) {
            root.addView(buildToolbar(records))
            root.addView(buildFilterChips(allRecords, categories))
        }

        val scrollView = ScrollView(this)
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (allRecords.isEmpty()) {
            listLayout.addView(emptyText("아직 촬영된 사진이 없습니다.\n\n홈 화면에서 '현장 사진 촬영'을 선택해 사진을 기록해 주세요."))
        } else if (records.isEmpty()) {
            listLayout.addView(emptyText("이 카테고리에는 아직 사진이 없습니다.\n\n사진 아래 '카테고리' 버튼으로 옮길 수 있습니다."))
        } else {
            records.forEach { record ->
                listLayout.addView(createPhotoCard(record))
            }
        }

        scrollView.addView(listLayout)
        root.addView(
            scrollView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val restoreY = listScrollY
        scrollView.post { scrollView.scrollTo(0, restoreY) }
        scrollView.viewTreeObserver.addOnScrollChangedListener {
            listScrollY = scrollView.scrollY
        }

        if (selecting) {
            root.addView(buildSelectionBar(allRecords))
        }
    }

    private fun matchesFilter(record: PhotoRecord): Boolean {
        val category = categoryStore.categoryOf(record.id)
        return when (filter) {
            FILTER_ALL -> true
            PhotoCategoryStore.UNASSIGNED -> category == null
            else -> category == filter
        }
    }

    private fun emptyText(message: String) = TextView(this).apply {
        text = message
        textSize = 17f
        gravity = Gravity.CENTER
        setTextColor(Color.GRAY)
        setPadding(20, 100, 20, 100)
    }

    /** "선택" / "카테고리 관리" 버튼 줄 */
    private fun buildToolbar(visibleRecords: List<PhotoRecord>): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 12)
        }

        if (selecting) {
            row.addView(smallButton("전체 선택") {
                if (visibleRecords.all { it.id in selectedIds }) {
                    visibleRecords.forEach { selectedIds.remove(it.id) }
                } else {
                    visibleRecords.forEach { selectedIds.add(it.id) }
                }
                render()
            }, weightParams())
            row.addView(smallButton("선택 취소") {
                selecting = false
                selectedIds.clear()
                render()
            }, weightParams())
        } else {
            row.addView(smallButton("여러 장 선택") {
                selecting = true
                selectedIds.clear()
                render()
            }, weightParams())
            row.addView(smallButton("카테고리 관리") {
                PhotoCategoryDialogs.manage(this, categoryStore) { render() }
            }, weightParams())
        }

        return row
    }

    /** 전체 · 카테고리들 · 분류 안 됨 필터 버튼 (가로로 밀어서 보기) */
    private fun buildFilterChips(allRecords: List<PhotoRecord>, categories: List<String>): View {
        val counts = allRecords.groupingBy { categoryStore.categoryOf(it.id) }.eachCount()

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 20)
        }

        fun addChip(label: String, key: String, count: Int) {
            val selected = filter == key
            val chip = TextView(this).apply {
                text = "$label $count"
                textSize = 15f
                setPadding(34, 16, 34, 16)
                setTextColor(if (selected) Color.WHITE else Color.rgb(40, 45, 50))
                if (selected) setTypeface(typeface, Typeface.BOLD)
                background = GradientDrawable().apply {
                    cornerRadius = 60f
                    setColor(if (selected) accent else Color.WHITE)
                    setStroke(2, if (selected) accent else Color.rgb(205, 210, 215))
                }
                setOnClickListener {
                    filter = key
                    listScrollY = 0
                    render()
                }
            }
            chips.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 16, 0) })
        }

        addChip("전체", FILTER_ALL, allRecords.size)
        categories.forEach { addChip(it, it, counts[it] ?: 0) }
        val unassigned = counts[null] ?: 0
        if (unassigned > 0 || filter == PhotoCategoryStore.UNASSIGNED) {
            addChip(PhotoCategoryStore.UNASSIGNED, PhotoCategoryStore.UNASSIGNED, unassigned)
        }

        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
    }

    /** 선택 모드 아래쪽: "보내기" / "카테고리 옮기기" */
    private fun buildSelectionBar(allRecords: List<PhotoRecord>): View {
        val chosen = allRecords.filter { it.id in selectedIds }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }

        bar.addView(primaryButton("${chosen.size}장 보내기") {
            PhotoShare.askAndShare(this, chosen, categoryStore)
        }, weightParams())

        bar.addView(smallButton("카테고리 옮기기") {
            if (chosen.isEmpty()) {
                android.widget.Toast.makeText(this, "옮길 사진을 선택해 주세요.", android.widget.Toast.LENGTH_SHORT).show()
                return@smallButton
            }
            PhotoCategoryDialogs.pick(
                this, categoryStore, "${chosen.size}장을 어느 카테고리로 옮길까요?",
                current = null, allowSkip = false
            ) { category ->
                categoryStore.setCategory(chosen.map { it.id }, category)
                selecting = false
                selectedIds.clear()
                render()
            }
        }, weightParams())

        return bar
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        setMargins(6, 0, 6, 0)
    }

    private fun smallButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 15f
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun primaryButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 15f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = 12f
            setColor(accent)
        }
        setOnClickListener { onClick() }
    }

    private fun createPhotoCard(record: PhotoRecord): LinearLayout {

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
            setBackgroundColor(Color.WHITE)
        }

        val isSelected = record.id in selectedIds

        val imageFrame = android.widget.FrameLayout(this)

        val imageView = ImageView(this).apply {
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                CARD_IMAGE_HEIGHT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (selecting && !isSelected) alpha = 0.55f

            setBackgroundColor(Color.rgb(230, 233, 236))
            thumbnails.load(this, record.photoUri, cardImageWidth(), CARD_IMAGE_HEIGHT, fit = false) {
                setBackgroundColor(Color.LTGRAY)
            }

            setOnClickListener {
                if (selecting) toggleSelection(record) else showLargePhoto(record)
            }
        }
        imageFrame.addView(imageView)

        if (selecting) {
            val check = CheckBox(this).apply {
                isChecked = isSelected
                scaleX = 1.4f
                scaleY = 1.4f
                setBackgroundColor(Color.argb(200, 255, 255, 255))
                setOnClickListener { toggleSelection(record) }
            }
            imageFrame.addView(check, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, 20, 20, 0) })
        }

        card.addView(imageFrame)

        val category = categoryStore.categoryOf(record.id)
        val badge = TextView(this).apply {
            text = "🏷  ${category ?: PhotoCategoryStore.UNASSIGNED}"
            textSize = 15f
            setTextColor(if (category == null) Color.GRAY else accent)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(4, 18, 4, 0)
        }
        card.addView(badge)

        val dateFormat =
            SimpleDateFormat("yyyy년 MM월 dd일 HH:mm:ss", Locale.KOREA)

        val direction = directionName(record.azimuth)
        val accuracyText = directionAccuracyText(record.directionAccuracy)

        val information = TextView(this).apply {
            text = """
                
                촬영시각  ${dateFormat.format(Date(record.timestamp))}
                
                위치
                위도  ${String.format(Locale.US, "%.6f", record.latitude)}
                경도  ${String.format(Locale.US, "%.6f", record.longitude)}
                고도  ${String.format(Locale.US, "%.1f", record.altitude)} m
                
                GPS 정확도  ±${record.locationAccuracy.toInt()} m
                
                촬영방향  ${String.format(Locale.US, "%.1f", record.azimuth)}° · $direction
                방향센서 정확도  $accuracyText
                
                이동상태  ${record.transportMode}
                
                사진을 누르면 크게 볼 수 있습니다.
            """.trimIndent()

            textSize = 15f
            setTextColor(Color.rgb(40, 45, 50))
            setPadding(4, 0, 4, 12)
        }

        card.addView(information)

        if (!selecting) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, 8)
            }
            actions.addView(primaryButton("보내기") {
                PhotoShare.askAndShare(this, listOf(record), categoryStore)
            }, weightParams())
            actions.addView(smallButton("카테고리") {
                PhotoCategoryDialogs.pick(
                    this, categoryStore, "카테고리 선택",
                    current = categoryStore.categoryOf(record.id), allowSkip = false
                ) { picked ->
                    categoryStore.setCategory(listOf(record.id), picked)
                    render()
                }
            }, weightParams())
            card.addView(actions)
        }

        val divider = TextView(this).apply {
            setBackgroundColor(Color.rgb(225, 228, 232))
        }

        card.addView(
            divider,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                3
            ).apply {
                setMargins(0, 12, 0, 28)
            }
        )

        return card
    }

    /** 목록 사진 칸의 가로 크기 (화면 폭에서 여백을 뺀 값). */
    private fun cardImageWidth(): Int =
        (resources.displayMetrics.widthPixels - 104).coerceAtLeast(CARD_IMAGE_HEIGHT)

    private fun toggleSelection(record: PhotoRecord) {
        if (!selectedIds.remove(record.id)) selectedIds.add(record.id)
        render()
    }

    private fun showLargePhoto(record: PhotoRecord) {

        val dialog = Dialog(this)

        val imageView = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)

            val metrics = resources.displayMetrics
            thumbnails.load(this, record.photoUri, metrics.widthPixels, metrics.heightPixels, fit = true)

            setOnClickListener {
                dialog.dismiss()
            }
        }

        dialog.setContentView(imageView)
        // 닫으면 큰 사진을 바로 놓아준다
        dialog.setOnDismissListener { imageView.setImageDrawable(null) }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
            setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        dialog.show()

        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    private fun directionName(azimuth: Float): String {
        return when {
            azimuth >= 337.5f || azimuth < 22.5f -> "북"
            azimuth < 67.5f -> "북동"
            azimuth < 112.5f -> "동"
            azimuth < 157.5f -> "남동"
            azimuth < 202.5f -> "남"
            azimuth < 247.5f -> "남서"
            azimuth < 292.5f -> "서"
            else -> "북서"
        }
    }

    private fun directionAccuracyText(accuracy: Int): String {
        return when (accuracy) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "높음"
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "보통"
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "낮음"
            else -> "신뢰도 낮음"
        }
    }
}