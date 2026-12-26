package com.auratechnologies.nowhere

import android.content.Context
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.auratechnologies.nowhere.billing.ProGate
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/** 기록 보고서 (Pro). 화면은 assets/ui/report.html */
class ReportActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ProGate.redirectIfLocked(this)) return

        webView = UiPage.attach(this)
        webView.addJavascriptInterface(Bridge(), "Android")
        webView.loadDataWithBaseURL(
            null,
            "<meta name=viewport content='width=device-width'><body style='margin:0;height:100vh;" +
                "display:grid;place-items:center;font:600 18px sans-serif;color:#0C1C2E'>보고서를 만드는 중이에요",
            "text/html", "UTF-8", null
        )

        // 사진을 줄이는 데 시간이 걸리므로 화면을 막지 않고 뒤에서 만든다
        val day = intent.getStringExtra(EXTRA_DAY) ?: "all"
        thread {
            val html = buildHtml(day)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (html == null) {
                    Toast.makeText(this, "보고서로 만들 기록이 없어요.", Toast.LENGTH_LONG).show()
                    finish()
                } else {
                    UiPage.load(webView, html)
                }
            }
        }
    }

    private fun buildHtml(day: String): String? {
        val range = UiData.dayRange(day)
        val movements = MovementDatabase(this).getAllRecords()
            .filter { range == null || it.timestamp in range }
        val photos = PhotoDatabase(this).getAll()
            .filter { range == null || it.timestamp in range }
        if (movements.isEmpty() && photos.isEmpty()) return null

        val categories = PhotoCategoryStore(this)
        val photoData = JSONArray()
        photos.forEach { photo ->
            val image = PhotoImages.dataUrl(this, photo.photoUri, REPORT_PHOTO_MAX_SIDE, 85)
            photoData.put(UiData.photo(photo, categories).put("img", image ?: JSONObject.NULL))
        }
        val data = JSONObject().put("moves", UiData.moves(movements)).put("photos", photoData)
        // 분류 이름에 "</script>"가 있어도 페이지가 깨지지 않게 한다
        val json = data.toString().replace("</", "<\\/")
        return UiPage.html(this, "report.html").replace("/*REPORT_DATA*/null", json)
    }

    private inner class Bridge {
        @JavascriptInterface
        fun savePdf() {
            runOnUiThread { printReport() }
        }
    }

    private fun printReport() {
        val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
        printManager.print(
            "NOWHERE 기록 보고서",
            webView.createPrintDocumentAdapter("NOWHERE_Record_Report"),
            PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                .build()
        )
    }

    companion object {
        /** "2026-12-24" 또는 "all" */
        const val EXTRA_DAY = "day"

        /** 보고서에 넣는 사진의 긴 변 최대 크기(px). */
        private const val REPORT_PHOTO_MAX_SIDE = 1280
    }
}
