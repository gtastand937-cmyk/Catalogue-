package com.moviebox.app

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private val playerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val p = r.data?.getStringExtra("trailerOf")
        if (!p.isNullOrEmpty()) web.evaluateJavascript("window.__trailerOnly(" + JSONObject.quote(p) + ")", null)
        val dub = r.data?.getIntExtra("dub", -1) ?: -1
        if (dub >= 0) web.evaluateJavascript("window.__switchDub($dub," + (r.data?.getLongExtra("pos", 0L) ?: 0L) + ")", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/index.html")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
    }

    inner class Bridge {
        // Native HTTP: no CORS, and we can send any header the provider wants.
        @JavascriptInterface
        fun httpGet(id: Int, url: String, headersJson: String) {
            thread {
                var status = 0
                var body = ByteArray(0)
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000
                    c.readTimeout = 20000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", UA)
                    c.setRequestProperty("Accept", "application/json, text/html")
                    c.setRequestProperty("Cookie", "token=")
                    c.setRequestProperty("Referer", "https://officialmoviebox.com/")
                    val h = JSONObject(headersJson)
                    h.keys().forEach { k -> c.setRequestProperty(k, h.getString(k)) }
                    status = c.responseCode
                    val stream = if (status in 200..299) c.inputStream else c.errorStream
                    body = stream?.readBytes() ?: ByteArray(0)
                } catch (e: Exception) {
                    status = 0
                }
                val b64 = Base64.encodeToString(body, Base64.NO_WRAP)
                runOnUiThread { web.evaluateJavascript("window.__nat($id,$status,'$b64')", null) }
            }
        }

        @JavascriptInterface
        fun playNative(json: String) {
            runOnUiThread {
                playerLauncher.launch(Intent(this@MainActivity, PlayerActivity::class.java).putExtra("data", json))
            }
        }

        @JavascriptInterface
        fun playTrailer(ytId: String, title: String) {
            runOnUiThread {
                val safeId = ytId.replace(Regex("[^A-Za-z0-9_-]"), "")
                if (safeId.isEmpty()) return@runOnUiThread
                val dlg = android.app.Dialog(this@MainActivity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                val root = android.widget.LinearLayout(this@MainActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setBackgroundColor(android.graphics.Color.BLACK)
                }
                val bar = android.widget.LinearLayout(this@MainActivity).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setBackgroundColor(0xFF100E0A.toInt())
                    setPadding(24, 16, 24, 16)
                }
                val backBtn = android.widget.Button(this@MainActivity).apply {
                    text = "←"
                    setTextColor(0xFFF0D69A.toInt())
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    textSize = 18f
                    setOnClickListener { dlg.dismiss() }
                }
                val titleTv = android.widget.TextView(this@MainActivity).apply {
                    text = title
                    setTextColor(0xFFF7F0DF.toInt())
                    textSize = 15f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                bar.addView(backBtn)
                bar.addView(titleTv)
                val wv = WebView(this@MainActivity).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    webChromeClient = WebChromeClient()
                    webViewClient = WebViewClient()
                    val html = "<!DOCTYPE html><html><body style=\"margin:0;background:#000;overflow:hidden\">" +
                        "<iframe style=\"position:fixed;inset:0;width:100%;height:100%;border:0\" " +
                        "src=\"https://www.youtube.com/embed/$safeId?autoplay=1&playsinline=1&rel=0\" " +
                        "allow=\"autoplay; encrypted-media; fullscreen\" allowfullscreen></iframe></body></html>"
                    loadDataWithBaseURL("https://www.youtube.com/", html, "text/html", "UTF-8", null)
                }
                root.addView(bar, android.widget.LinearLayout.LayoutParams(-1, -2))
                root.addView(wv, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
                dlg.setContentView(root)
                dlg.setOnDismissListener { wv.destroy() }
                dlg.show()
            }
        }

        @JavascriptInterface
        fun downloadVideo(url: String, title: String, base: String, ext: String): Boolean {
            return try {
                val safeName = title.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "video" }.take(60)
                val safeExt = ext.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "mp4" }
                val req = android.app.DownloadManager.Request(android.net.Uri.parse(url)).apply {
                    setTitle("$title.$safeExt")
                    setDescription("Downloading with UHD Stream")
                    addRequestHeader("User-Agent", UA)
                    addRequestHeader("Referer", "$base/")
                    addRequestHeader("Origin", base)
                    setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, "UHDStream/$safeName.$safeExt")
                }
                val dm = getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
                dm.enqueue(req)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}