package com.auratechnologies.nowhere

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File

data class PhotoRecord(
    val id: String,
    val photoUri: String,
    val timestamp: Long,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val locationAccuracy: Float,
    val azimuth: Float,
    val directionAccuracy: Int,
    val transportMode: String
)

class PhotoDatabase(private val context: Context) {

    private val records = mutableListOf<PhotoRecord>()

    init {
        load()
    }

    private fun load() {
        records.clear()

        val prefs = context.getSharedPreferences(
            "photo_records",
            Context.MODE_PRIVATE
        )

        for ((key, value) in prefs.all) {
            if (!key.startsWith("photo_") || value !is String) continue

            try {
                val json = JSONObject(value)

                records.add(
                    PhotoRecord(
                        id = json.getString("id"),
                        photoUri = json.getString("photoUri"),
                        timestamp = json.getLong("timestamp"),
                        latitude = json.getDouble("latitude"),
                        longitude = json.getDouble("longitude"),
                        altitude = json.getDouble("altitude"),
                        locationAccuracy = json.getDouble("locationAccuracy").toFloat(),
                        azimuth = json.getDouble("azimuth").toFloat(),
                        directionAccuracy = json.optInt("directionAccuracy", 0),
                        transportMode = json.optString("transportMode", "UNKNOWN")
                    )
                )
            } catch (_: Exception) {
                // 손상된 개별 기록은 건너뛰고 나머지 기록은 유지한다.
            }
        }

        records.sortBy { it.timestamp }
    }

    fun add(record: PhotoRecord) {

        records.add(record)
        records.sortBy { it.timestamp }

        val json = JSONObject().apply {
            put("id", record.id)
            put("photoUri", record.photoUri)
            put("timestamp", record.timestamp)
            put("latitude", record.latitude)
            put("longitude", record.longitude)
            put("altitude", record.altitude)
            put("locationAccuracy", record.locationAccuracy)
            put("azimuth", record.azimuth)
            put("directionAccuracy", record.directionAccuracy)
            put("transportMode", record.transportMode)
        }

        context.getSharedPreferences(
            "photo_records",
            Context.MODE_PRIVATE
        ).edit()
            .putString("photo_${record.id}", json.toString())
            .apply()
    }

    fun getAll(): List<PhotoRecord> =
        records.sortedBy { it.timestamp }

    fun getInRange(
        startTime: Long,
        endTime: Long
    ): List<PhotoRecord> =
        records
            .filter { it.timestamp in startTime..endTime }
            .sortedBy { it.timestamp }

    fun getTotalRecords(): Int = records.size

    // 지정한 사진 기록과 사진 파일을 모두 지운다 (저장 기록 관리의 날짜별 삭제)
    fun delete(toDelete: List<PhotoRecord>) {
        if (toDelete.isEmpty()) return

        val editor = context.getSharedPreferences(
            "photo_records",
            Context.MODE_PRIVATE
        ).edit()

        val photoDirectory = File(context.filesDir, "photos")

        toDelete.forEach { record ->
            editor.remove("photo_${record.id}")

            // photoUri는 FileProvider 주소(content://.../nowhere_photos/파일명)이므로
            // 마지막 부분인 파일명으로 앱 내부 photos 폴더의 실제 파일을 찾는다.
            val fileName = Uri.parse(record.photoUri).lastPathSegment
            if (!fileName.isNullOrBlank()) {
                val file = File(photoDirectory, fileName)
                if (file.parentFile == photoDirectory && file.exists()) {
                    file.delete()
                }
            }
        }

        editor.apply()

        val ids = toDelete.map { it.id }.toSet()
        records.removeAll { it.id in ids }

        // 지운 사진의 카테고리 정보도 함께 정리
        PhotoCategoryStore(context).forget(ids)
    }
}

/**
 * 사진 카테고리 저장소.
 * 사진 기록(photo_records)은 그대로 두고, 카테고리 목록과 "사진 id → 카테고리 이름"만
 * 별도 SharedPreferences(photo_categories)에 저장한다. 기존 사진은 자동으로 "분류 안 됨".
 * iOS의 PhotoCategoryStore(Records.swift)와 같은 규칙을 쓴다.
 */
class PhotoCategoryStore(context: Context) {

    companion object {
        const val UNASSIGNED = "분류 안 됨"
        const val MAX_NAME_LENGTH = 20
        val DEFAULT_CATEGORIES = listOf("현장", "점검", "공사", "기타")

        private const val PREFS = "photo_categories"
        private const val KEY_LIST = "category_list"
        private const val PHOTO_PREFIX = "photo_"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun categories(): List<String> {
        val raw = prefs.getString(KEY_LIST, null) ?: return DEFAULT_CATEGORIES
        return try {
            val array = org.json.JSONArray(raw)
            (0 until array.length()).map { array.getString(it) }
        } catch (_: Exception) {
            DEFAULT_CATEGORIES
        }
    }

    private fun saveCategories(list: List<String>) {
        val array = org.json.JSONArray()
        list.forEach { array.put(it) }
        prefs.edit().putString(KEY_LIST, array.toString()).apply()
    }

    /** 사진의 카테고리. 없거나 지워진 카테고리면 null(= 분류 안 됨). */
    fun categoryOf(photoId: String): String? {
        val name = prefs.getString(PHOTO_PREFIX + photoId, null) ?: return null
        return if (name in categories()) name else null
    }

    fun setCategory(photoIds: Collection<String>, category: String?) {
        val editor = prefs.edit()
        photoIds.forEach { id ->
            if (category == null) editor.remove(PHOTO_PREFIX + id)
            else editor.putString(PHOTO_PREFIX + id, category)
        }
        editor.apply()
    }

    /** 이름을 정리해서 돌려준다. 비었거나 이미 있으면 null. */
    fun cleanName(input: String, except: String? = null): String? {
        val name = input.trim().take(MAX_NAME_LENGTH)
        if (name.isEmpty() || name == UNASSIGNED) return null
        if (categories().any { it == name && it != except }) return null
        return name
    }

    fun add(name: String): Boolean {
        val clean = cleanName(name) ?: return false
        saveCategories(categories() + clean)
        return true
    }

    fun rename(oldName: String, newName: String): Boolean {
        val clean = cleanName(newName, except = oldName) ?: return false
        saveCategories(categories().map { if (it == oldName) clean else it })
        val editor = prefs.edit()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith(PHOTO_PREFIX) && value == oldName) editor.putString(key, clean)
        }
        editor.apply()
        return true
    }

    /** 카테고리를 지우면 그 사진들은 "분류 안 됨"이 된다. 사진은 지우지 않는다. */
    fun remove(name: String) {
        saveCategories(categories().filter { it != name })
        val editor = prefs.edit()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith(PHOTO_PREFIX) && value == name) editor.remove(key)
        }
        editor.apply()
    }

    fun forget(photoIds: Collection<String>) = setCategory(photoIds, null)
}
