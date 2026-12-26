package com.auratechnologies.nowhere

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 화면 파일(assets/ui)을 WebView에 띄운다.
 * 아이폰 앱도 같은 파일을 쓴다 (ios/NOWHERE/Core/WebScreenViewController.swift).
 */
object UiPage {

    private const val DIR = "ui"
    private val STYLE = Regex("<link rel=\"stylesheet\" href=\"([^\"]+)\">")
    private val SCRIPT = Regex("<script src=\"([^\"]+)\"></script>")

    /** 스타일, 스크립트, 글꼴을 모두 넣은 한 장짜리 HTML */
    fun html(context: Context, name: String): String {
        val font = Base64.encodeToString(
            context.assets.open("$DIR/font.woff2").use { it.readBytes() },
            Base64.NO_WRAP
        )
        return read(context, name)
            .replace(STYLE) {
                "<style>" + read(context, it.groupValues[1])
                    .replace("url(font.woff2)", "url(data:font/woff2;base64,$font)") + "</style>"
            }
            .replace(SCRIPT) { "<script>" + read(context, it.groupValues[1]) + "</script>" }
    }

    private fun read(context: Context, name: String): String =
        context.assets.open("$DIR/$name").bufferedReader().use { it.readText() }

    /** 화면에 꽉 차는 WebView를 만들어 붙인다. 상태 표시줄 자리는 페이지가 비워 둔다. */
    @SuppressLint("SetJavaScriptEnabled")
    fun attach(activity: Activity, onPageFinished: () -> Unit = {}): WebView {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        // Android 7은 아래 막대 아이콘을 어둡게 할 수 없어 바탕을 어둡게 둔다
        @Suppress("DEPRECATION")
        window.navigationBarColor =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Color.TRANSPARENT else Color.BLACK
        darkBarIcons(activity, true)

        val webView = WebView(activity)
        webView.setBackgroundColor(Color.WHITE)
        webView.settings.javaScriptEnabled = true
        // 휴대폰 글자 크기를 따르되, 화면이 깨지지 않는 데까지만 키운다
        webView.settings.textZoom = webView.settings.textZoom.coerceAtMost(130)

        val root = FrameLayout(activity)
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        var insetsScript = ""
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(insetsScript, null)
                onPageFinished()
            }

            // 지도 저작권 표시 같은 바깥 링크는 브라우저로 연다
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                openLink(activity, request.url)
                return true
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            view.setPadding(0, 0, 0, keyboard)

            val density = activity.resources.displayMetrics.density
            val bottom = if (keyboard > 0) 0 else bars.bottom
            val values = listOf(bars.top, bars.right, bottom, bars.left).joinToString(",") {
                Math.round(it / density).toString()
            }
            insetsScript = "if(window.NW)NW.setInsets($values);"
            webView.evaluateJavascript(insetsScript, null)
            WindowInsetsCompat.CONSUMED
        }
        activity.setContentView(root)
        return webView
    }

    fun load(webView: WebView, html: String) {
        // 지도 서버(OpenStreetMap)가 요구하는 Referer가 나가도록 https 주소를 기준으로 연다
        webView.loadDataWithBaseURL("https://nowhere.app/", html, "text/html", "UTF-8", null)
    }

    fun darkBarIcons(activity: Activity, dark: Boolean) {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = dark
            isAppearanceLightNavigationBars = true
        }
    }

    fun openLink(activity: Activity, uri: Uri) {
        try {
            val action = if (uri.scheme == "mailto") Intent.ACTION_SENDTO else Intent.ACTION_VIEW
            activity.startActivity(Intent(action, uri))
        } catch (_: Exception) {
            Toast.makeText(activity, "열 수 있는 앱이 없어요.", Toast.LENGTH_SHORT).show()
        }
    }
}
