package com.pacificsystems.universe3d.ar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/** Apps that can open as live AR windows (web versions, run inside 3D Universe). */
data class WebApp(val name: String, val url: String, val color: Int, val letter: String, val desktop: Boolean = false)

object WebApps {
    val all = listOf(
        WebApp("YouTube", "https://m.youtube.com", Color.rgb(230, 30, 30), "▶"),
        WebApp("Google", "https://www.google.com", Color.rgb(66, 133, 244), "G"),
        WebApp("Maps", "https://www.google.com/maps", Color.rgb(52, 168, 83), "M"),
        WebApp("Instagram", "https://www.instagram.com", Color.rgb(225, 48, 108), "I"),
        WebApp("WhatsApp", "https://web.whatsapp.com", Color.rgb(37, 211, 102), "W", desktop = true),
        WebApp("Gmail", "https://mail.google.com", Color.rgb(219, 68, 55), "@"),
        WebApp("Facebook", "https://m.facebook.com", Color.rgb(24, 119, 242), "f"),
        WebApp("X", "https://x.com", Color.rgb(20, 20, 20), "X"),
        WebApp("Wikipedia", "https://en.m.wikipedia.org", Color.rgb(90, 90, 90), "W"),
        WebApp("News", "https://news.google.com", Color.rgb(26, 115, 232), "N"),
        WebApp("Weather", "https://www.google.com/search?q=weather", Color.rgb(255, 170, 30), "☀"),
        WebApp("Clock", "https://time.is", Color.rgb(40, 40, 60), "◷"),
        WebApp("Spotify", "https://open.spotify.com", Color.rgb(30, 215, 96), "♫"),
        WebApp("Amazon", "https://www.amazon.in", Color.rgb(255, 153, 0), "a"),
        WebApp("Flipkart", "https://www.flipkart.com", Color.rgb(40, 116, 240), "F"),
        WebApp("ChatGPT", "https://chatgpt.com", Color.rgb(16, 163, 127), "◎"),
        WebApp("Claude", "https://claude.ai", Color.rgb(217, 119, 87), "✳"),
        WebApp("LinkedIn", "https://www.linkedin.com", Color.rgb(10, 102, 194), "in"),
    )

    /** Round app badge drawn in code (no image files needed). */
    fun icon(app: WebApp, size: Int = 128): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = app.color }
        c.drawRoundRect(RectF(4f, 4f, size - 4f, size - 4f), size * 0.28f, size * 0.28f, p)
        p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = size * 0.5f; p.isFakeBoldText = true
        c.drawText(app.letter, size / 2f, size / 2f + size * 0.18f, p)
        return b
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun webView(context: Context, app: WebApp): WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        if (app.desktop) settings.userAgentString =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
        // keep every page inside the window: never hand links to installed apps
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                val u = request.url
                return when (u.scheme) {
                    "http", "https" -> false                                   // load here
                    "intent" -> {                                              // app link: use its web fallback if any
                        val fb = try { android.content.Intent.parseUri(u.toString(), android.content.Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") } catch (e: Exception) { null }
                        if (fb != null) view.loadUrl(fb); true
                    }
                    else -> true                                               // whatsapp://, youtube:// ... blocked
                }
            }
        }
        webChromeClient = WebChromeClient()
        setBackgroundColor(Color.rgb(18, 22, 28))
        loadDataWithBaseURL(null, "<html><body style='background:#12161c;color:#7fe3ff;font:48px sans-serif;display:flex;align-items:center;justify-content:center;height:100vh'>Loading ${app.name}…</body></html>", "text/html", "utf-8", null)
        postDelayed({ loadUrl(app.url) }, 300)
    }
}
