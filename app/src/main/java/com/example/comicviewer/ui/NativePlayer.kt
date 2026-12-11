package com.example.comicviewer.ui

import android.content.Context
import android.view.Gravity
import android.view.TextureView
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * 웹 영상 대신 앱에서 직접 재생(ExoPlayer).
 * 짧게 버퍼링해 바로 시작하고 뒤로 60초까지 쌓아 끊김을 줄인다. [maxH]>0이면 그 높이 이하 화질을 고른다.
 * 실패하면 [onFail]로 알려 웹 플레이어로 돌아가게 한다.
 */
class NativePlayer(
    ctx: Context,
    url: String,
    headers: Map<String, String>,
    userAgent: String,
    startMs: Long,
    maxH: Int,
    private var fit: Int,
    private val onFail: () -> Unit
) {
    val view = TextureView(ctx).apply { setOnTouchListener { _, _ -> true } } // 아래 웹 영상 컨트롤로 탭이 새지 않게
    val player: ExoPlayer
    private var vw = 0; private var vh = 0

    init {
        val props = HashMap(headers.filterKeys { !it.equals("Range", true) && !it.equals("Accept-Encoding", true) })
        CookieManager.getInstance().getCookie(url)?.let { props["Cookie"] = it }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(props)
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 60_000, 500, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        player = ExoPlayer.Builder(ctx).setLoadControl(load).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
        setMaxHeight(maxH)
        val path = url.substringBefore('?').lowercase()
        val item = MediaItem.Builder().setUri(url).apply {
            if (path.endsWith(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
            else if (path.endsWith(".mpd")) setMimeType(MimeTypes.APPLICATION_MPD)
        }.build()
        player.setVideoTextureView(view)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { onFail() }
            override fun onIsPlayingChanged(isPlaying: Boolean) { view.keepScreenOn = isPlaying } // 재생 중 화면 꺼짐 방지
            override fun onVideoSizeChanged(s: VideoSize) {
                vw = (s.width * s.pixelWidthHeightRatio).toInt(); vh = s.height; layout()
            }
        })
        player.setMediaItem(item, startMs)
        player.prepare()
        player.playWhenReady = true
    }

    val positionSec get() = player.currentPosition / 1000.0
    val playing get() = player.playWhenReady

    fun toggle() { player.playWhenReady = !player.playWhenReady }
    fun seekBy(sec: Int) { player.seekTo((player.currentPosition + sec * 1000L).coerceAtLeast(0)) }
    fun setFit(m: Int) { fit = m; layout() }

    fun setMaxHeight(h: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, if (h > 0) h else Int.MAX_VALUE).build()
    }

    /** 0=가로 맞춤, 1=세로 맞춤, 2=전체 보이게(웹 영상 맞춤과 같은 기준) */
    fun layout() {
        val p = view.parent as? FrameLayout ?: return
        val pw = p.width; val ph = p.height
        if (vw <= 0 || vh <= 0 || pw <= 0 || ph <= 0) return
        val a = pw.toFloat() / vw; val b = ph.toFloat() / vh
        val t = when (fit) { 0 -> a; 1 -> b; else -> minOf(a, b) }
        val w = (vw * t).toInt(); val h = (vh * t).toInt()
        val lp = view.layoutParams
        if (lp != null && lp.width == w && lp.height == h) return // 같은 크기면 다시 배치하지 않음(배치→리스너→배치 반복 방지)
        view.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    }

    fun release() { player.release() }
}
