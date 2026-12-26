package com.auratechnologies.nowhere

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale

/** 화면(assets/ui)에 넘기는 자료를 만든다. iOS는 Core/UiData.swift가 같은 모양으로 만든다. */
object UiData {

    /** 날짜("2026-12-24")의 시작과 끝 시각. "all"이거나 잘못된 값이면 null. */
    fun dayRange(day: String): LongRange? {
        val parts = day.split("-").mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return null
        val calendar = GregorianCalendar()
        calendar.clear()
        calendar.set(parts[0], parts[1] - 1, parts[2])
        val start = calendar.timeInMillis
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        return start until calendar.timeInMillis
    }

    /** 날짜별 위치 기록 수(m)와 사진 수(p) */
    fun days(movements: List<MovementRecord>, photos: List<PhotoRecord>): JSONObject {
        val counts = LinkedHashMap<String, IntArray>()
        count(movements.map { it.timestamp }, counts, 0)
        count(photos.map { it.timestamp }, counts, 1)
        val result = JSONObject()
        counts.forEach { (day, n) -> result.put(day, JSONObject().put("m", n[0]).put("p", n[1])) }
        return result
    }

    private fun count(times: List<Long>, counts: MutableMap<String, IntArray>, index: Int) {
        // 기록이 시간순이라 날짜가 바뀔 때만 달력을 계산한다
        var range = LongRange.EMPTY
        var bucket = IntArray(2)
        for (time in times) {
            if (time !in range) {
                val day = dayOf(time)
                range = dayRange(day) ?: LongRange.EMPTY
                bucket = counts.getOrPut(day) { IntArray(2) }
            }
            bucket[index]++
        }
    }

    private fun dayOf(time: Long): String {
        val calendar = GregorianCalendar()
        calendar.timeInMillis = time
        return String.format(
            Locale.US, "%04d-%02d-%02d",
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun moves(records: List<MovementRecord>): JSONArray =
        JSONArray().apply { records.forEach { put(move(it)) } }

    fun move(record: MovementRecord): JSONArray = JSONArray()
        .put(record.timestamp)
        .put(record.latitude)
        .put(record.longitude)
        .put(record.transportMode)
        .put(record.accuracy.toDouble())

    fun photo(record: PhotoRecord, categories: PhotoCategoryStore): JSONObject = JSONObject()
        .put("id", record.id)
        .put("time", record.timestamp)
        .put("lat", record.latitude)
        .put("lng", record.longitude)
        .put("alt", record.altitude)
        .put("acc", record.locationAccuracy.toDouble())
        .put("az", record.azimuth.toDouble())
        .put("dacc", record.directionAccuracy)
        .put("mode", record.transportMode)
        .put("cat", categories.categoryOf(record.id) ?: JSONObject.NULL)
}
