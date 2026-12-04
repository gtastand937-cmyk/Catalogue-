package com.moviebox.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONObject

class PlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var sources: List<Triple<String, String, Int>> // url, type, quality
    private var subs: List<Triple<String, String, String>> = emptyList()
    private var base = "https://officialmoviebox.com"
    private var title = ""
    private var si = 0 // source index
    private var vi = 0 // header variant index
    private lateinit var info: TextView
    private val lines = ArrayList<String>()

    private fun variantHeaders(v: Int): Map<String, String> = when (v) {
        0 -> mapOf("Referer" to "$base/", "Origin" to base)
        1 -> mapOf("Referer" to "$base/")
        else -> emptyMap()
    }

    private fun say(s: String) {
        lines.add(s)
        while (lines.size > 7) lines.removeAt(0)
        info.text = "URL: " + sources[si].first.take(110) + "\n" + lines.joinToString("\n")
        info.visibility = View.VISIBLE
    }

    private fun btn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setBackgroundColor(0x99000000.toInt())
        textSize = 12f
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val d = JSONObject(intent.getStringExtra("data") ?: "{}")
        base = d.optString("base", base)
        title = d.optString("title", "")
        val sa = d.getJSONArray("sources")
        sources = (0 until sa.length()).map {
            val o = sa.getJSONObject(it)
            Triple(o.getString("url"), o.optString("type", "mp4"), o.optInt("q", 0))
        }
        val ua = d.optJSONArray("subs")
        if (ua != null) subs = (0 until ua.length()).map {
            val o = ua.getJSONObject(it)
            Triple(o.getString("url"), o.optString("lang", "und"), o.optString("label", "Subtitle"))
        }

        playerView = PlayerView(this)
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            textSize = 11f
            setPadding(16, 8, 16, 8)
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(btn("Next source") {
            si = (si + 1) % sources.size; vi = 0; load(0)
        })
        col.addView(btn("Copy URL") {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("stream", sources[si].first))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        })
        col.addView(btn("Open in VLC/MX") {
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(sources[si].first), "video/*")
            i.putExtra("headers", arrayOf("Referer", "$base/", "Origin", base, "User-Agent", UA))
            i.putExtra("title", title)
            try { startActivity(Intent.createChooser(i, "Open with")) }
            catch (e: Exception) { Toast.makeText(this, "No external player found", Toast.LENGTH_LONG).show() }
        })

        val root = FrameLayout(this)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        root.addView(col, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, 24, 24, 0) })
        root.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START))
        setContentView(root)

        load(0)
    }

    private fun load(pos: Long) {
        player?.release()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setDefaultRequestProperties(variantHeaders(vi))
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
        player = p
        playerView.player = p

        val (url, type, q) = sources[si]
        say("Trying source ${si + 1}/${sources.size} ($type ${q}p) headers variant ${vi + 1}/3")

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val c = error.cause
                val detail = when (c) {
                    is HttpDataSource.InvalidResponseCodeException -> "HTTP ${c.responseCode}"
                    null -> error.message ?: ""
                    else -> c.javaClass.simpleName + ": " + (c.message ?: "")
                }
                say("FAILED ${error.errorCodeName} $detail")
                val at = p.currentPosition
                playerView.post {
                    if (vi < 2) { vi++; load(at) }
                    else if (si < sources.size - 1) { si++; vi = 0; load(0) }
                    else say("All sources and header variants failed. Use 'Open in VLC/MX' or send me this text.")
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                val n = when (state) {
                    Player.STATE_BUFFERING -> "buffering"
                    Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"
                    else -> "idle"
                }
                say("state: $n")
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) info.visibility = View.GONE
            }
        })

        val b = MediaItem.Builder().setUri(url)
        when (type) {
            "m3u8" -> b.setMimeType(MimeTypes.APPLICATION_M3U8)
            "mpd" -> b.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        b.setSubtitleConfigurations(subs.map { (u, lang, label) ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(u))
                .setMimeType(if (u.contains(".vtt")) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
                .setLanguage(lang).setLabel(label)
                .setSelectionFlags(if (lang.startsWith("en")) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        })
        p.setMediaItem(b.build(), pos)
        p.prepare()
        p.playWhenReady = true
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
}
