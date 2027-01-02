package com.example.comicviewer.video

import android.content.Context
import android.view.Gravity
import android.view.SurfaceView
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
 * 재생된 뒤 오류는 같은 자리에서 한 번만 다시 하고, 그 밖은 [onFail]로 알린다.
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
    private var played = false; private var retryAt = 0L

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
            .setBufferDurationsMs(30_000, 60_000, 300, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        // 재생을 시작할 때 오디오 포커스를 얻어 다른 앱 소리와 겹치지 않게 하고, 이어폰이 빠지면 멈춘다
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        player = ExoPlayer.Builder(ctx).setLoadControl(load).setMediaSourceFactory(DefaultMediaSourceFactory(src))
            .setAudioAttributes(audio, true).setHandleAudioBecomingNoisy(true).build()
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
                // 재생된 뒤 끊김(네트워크·라이브 창 밖·디코더)은 같은 자리에서 바로 한 번만 다시.
                // 30초 안에 또 나면(같은 조각이 계속 실패 등) 되풀이하지 않고 알림 → 웹 영상이 그 위치부터 이어 감.
                // 예전엔 재생될 때마다 횟수를 0으로 되돌려 멈춤·다시 받기가 끝없이 반복될 수 있었다
                val c = error.errorCode
                val transient = c in 2000..2999 || c in 4000..4999 || c == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                val now = android.os.SystemClock.uptimeMillis()
                if (!played || !transient || (retryAt > 0 && now - retryAt < 30_000)) { onFail(error.errorCodeName); return }
                retryAt = now
                if (c == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) player.seekToDefaultPosition()
                player.prepare() // 오류 뒤에도 위치는 남아 있어 그 자리부터 다시 받는다
            }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) played = true }
            override fun onIsPlayingChanged(isPlaying: Boolean) { view.keepScreenOn = isPlaying } // 재생 중 화면 꺼짐 방지
            override fun onVideoSizeChanged(s: VideoSize) {
                vw = (s.width * s.pixelWidthHeightRatio).toInt(); vh = s.height; layout()
            }
        })
        player.setMediaItem(item, startMs)
        player.prepare() // 재생 시작은 VideoController가 한다(준비 중에 다른 앱 소리를 끊지 않게)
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

    fun release() { player.release() }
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
        fun fill(to: Int) { while (n < to) { val r = up.read(b, n, to - n); if (r < 0) break; n += r } }
        fill(8) // 정상 시작이면 16KB를 기다리지 않고 바로 넘긴다
        val skip = if (normal(b, n)) 0 else { fill(b.size); junk(b, n) }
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

    /** 앞 8바이트가 정상 파일의 시작인지 */
    private fun normal(b: ByteArray, n: Int): Boolean {
        if (n < 8) return true
        if (b[0] == 0x47.toByte()) return true // TS
        if (b[0] == '#'.code.toByte() || b[0] == '<'.code.toByte() || b[0] == '{'.code.toByte()) return true // m3u8·mpd·xml·json
        if (b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) return true // ID3(AAC 등)
        val box = String(b, 4, 4, Charsets.ISO_8859_1)
        if (box in setOf("ftyp", "styp", "moof", "sidx", "moov", "mdat", "free", "emsg")) return true // mp4 조각
        return b[0] == 0x1A.toByte() && b[1] == 0x45.toByte() // webm
    }

    private fun junk(b: ByteArray, n: Int): Int {
        for (o in 1 until n - 188 * 4) {
            if (b[o] == 0x47.toByte() && b[o + 188] == 0x47.toByte() && b[o + 376] == 0x47.toByte() &&
                b[o + 564] == 0x47.toByte() && b[o + 752] == 0x47.toByte()) return o
        }
        return 0
    }
}
