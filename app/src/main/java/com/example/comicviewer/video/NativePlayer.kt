package com.example.comicviewer.video

import android.content.Context
import android.view.Gravity
import android.view.SurfaceView
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * [영상 계층 2의 재생기] 웹 영상 대신 앱에서 직접 재생(ExoPlayer). 만들고 없애는 건 VideoController만 한다.
 * 짧게 버퍼링해 바로 시작하고 뒤로 60초까지 쌓아 끊김을 줄인다. [maxH]>0이면 그 높이 이하 화질을 고른다.
 * [kind]: hls / dash / file(그 외는 주소 확장자로 판단). 요청마다 그 주소의 쿠키를 붙이고,
 * 이미지 등으로 위장한 TS 조각은 앞의 가짜 데이터를 건너뛴다.
 * 실패하면 [onFail]로 알린다.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class NativePlayer(
    ctx: Context,
    url: String,
    kind: String,
    headers: Map<String, String>,
    userAgent: String,
    startMs: Long,
    maxH: Int,
    private var fit: Int,
    private val onFail: (String) -> Unit
) {
    /** 검은 바탕 전체 크기 화면(영상은 가운데). 아래 웹 화면을 완전히 덮고 탭이 웹으로 새지 않게 한다 */
    val view = FrameLayout(ctx).apply { setBackgroundColor(android.graphics.Color.BLACK); setOnTouchListener { _, _ -> true } }
    private val surface = SurfaceView(ctx) // TextureView보다 프레임 손실·전력 소모가 적음
    val player: ExoPlayer
    private var vw = 0; private var vh = 0
    private var played = false; private var retries = 0; private var released = false

    init {
        val props = HashMap(headers.filterKeys {
            !it.equals("Range", true) && !it.equals("Accept-Encoding", true) && !it.equals("Cookie", true)
        })
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(props)
        // 조각마다 도메인이 달라도 웹뷰가 가진 그 주소의 쿠키(로그인·토큰)를 그대로 보낸다
        val withCookie = ResolvingDataSource.Factory(http) { spec ->
            val c = CookieManager.getInstance().getCookie(spec.uri.toString())
            if (c.isNullOrEmpty()) spec else spec.withAdditionalHeaders(mapOf("Cookie" to c))
        }
        val src = DataSource.Factory { SkipJunkDataSource(withCookie.createDataSource()) }
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 60_000, 500, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        player = ExoPlayer.Builder(ctx).setLoadControl(load).setMediaSourceFactory(DefaultMediaSourceFactory(src)).build()
        setMaxHeight(maxH)
        val path = url.substringBefore('?').lowercase()
        val item = MediaItem.Builder().setUri(url).apply {
            if (kind == "hls" || path.endsWith(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
            else if (kind == "dash" || path.endsWith(".mpd")) setMimeType(MimeTypes.APPLICATION_MPD)
        }.build()
        view.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
            if (r - l != orr - ol || b - t != ob - ot) view.post { layout() }
        }
        player.setVideoSurfaceView(surface)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // 재생이 된 뒤 네트워크가 잠깐 끊긴 것은 같은 주소로 그 자리부터 다시(최대 3번, 1·2·3초 뒤). 그 밖은 다음 후보로
                val net = error.errorCode in 2000..2999 || error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                if (!(played && net && retries < 3)) { onFail(error.errorCodeName); return }
                retries++
                view.postDelayed({
                    if (released) return@postDelayed
                    if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) player.seekToDefaultPosition()
                    player.prepare()
                }, retries * 1000L)
            }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) { played = true; retries = 0 } }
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
        val pw = view.width; val ph = view.height
        if (vw <= 0 || vh <= 0 || pw <= 0 || ph <= 0) return
        val a = pw.toFloat() / vw; val b = ph.toFloat() / vh
        val t = when (fit) { 0 -> a; 1 -> b; else -> minOf(a, b) }
        val w = (vw * t).toInt(); val h = (vh * t).toInt()
        val lp = surface.layoutParams
        if (lp != null && lp.width == w && lp.height == h) return // 같은 크기면 다시 배치하지 않음
        surface.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    }

    fun release() { released = true; player.release() }
}

/**
 * 일부 사이트는 TS 조각을 PNG·JPG 등으로 위장해 앞에 가짜 데이터를 붙인다.
 * 처음부터 읽는 조각의 앞 16KB를 보고, 정상 시작이 아니고 188바이트 간격의 TS 동기(0x47)가
 * 이어지는 지점이 있으면 그 앞을 버린다. 정상 파일은 그대로 통과.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private class SkipJunkDataSource(private val up: DataSource) : DataSource {
    private var head: ByteArray? = null
    private var hp = 0; private var hl = 0

    override fun addTransferListener(l: TransferListener) = up.addTransferListener(l)

    override fun open(spec: DataSpec): Long {
        head = null; hp = 0; hl = 0
        val len = up.open(spec)
        if (spec.position != 0L) return len
        val b = ByteArray(16 * 1024); var n = 0
        while (n < b.size) { val r = up.read(b, n, b.size - n); if (r < 0) break; n += r }
        val skip = junk(b, n)
        head = b; hp = skip; hl = n
        return if (len >= 0) len - skip else len
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        val h = head
        if (h != null && hp < hl) {
            val c = minOf(len, hl - hp); System.arraycopy(h, hp, buf, off, c); hp += c; return c
        }
        return up.read(buf, off, len)
    }

    override fun getUri() = up.uri
    override fun getResponseHeaders() = up.responseHeaders
    override fun close() { head = null; up.close() }

    private fun junk(b: ByteArray, n: Int): Int {
        if (n < 8) return 0
        if (b[0] == 0x47.toByte()) return 0 // TS
        if (b[0] == '#'.code.toByte() || b[0] == '<'.code.toByte() || b[0] == '{'.code.toByte()) return 0 // m3u8·mpd·xml·json
        if (b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) return 0 // ID3(AAC 등)
        val box = String(b, 4, 4, Charsets.ISO_8859_1)
        if (box in setOf("ftyp", "styp", "moof", "sidx", "moov", "mdat", "free", "emsg")) return 0 // mp4 조각
        if (b[0] == 0x1A.toByte() && b[1] == 0x45.toByte()) return 0 // webm
        for (o in 1 until n - 188 * 4) {
            if (b[o] == 0x47.toByte() && b[o + 188] == 0x47.toByte() && b[o + 376] == 0x47.toByte() &&
                b[o + 564] == 0x47.toByte() && b[o + 752] == 0x47.toByte()) return o
        }
        return 0
    }
}
