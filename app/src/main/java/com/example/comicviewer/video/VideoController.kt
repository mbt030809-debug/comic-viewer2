package com.example.comicviewer.video

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.WebViewFeature
import com.example.comicviewer.data.AppPrefs
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.abs

/**
 * [영상 계층 2: 영상 관리] 전체화면 영상의 유일한 주인.
 * - 화면 층([VideoLayer])은 한 번에 하나만 만들고, 앱 플레이어([NativePlayer])도 한 번에 하나만 둔다
 * - 앱 플레이어가 재생하는 동안 웹의 모든 영상(iframe 포함)은 멈추고 다시 재생되지 못하게 잡아 둔다
 * - 주소는 [StreamCatcher](계층 1)에서, 웹 영상 조작은 [VideoScripts](계층 4)로만 한다
 * MainActivity는 웹뷰 이벤트를 넘기고 시스템 바만 [onBars]로 맡는다.
 */
class VideoController(
    private val act: Activity,
    /** 지금 보이는 탭의 웹 화면과 그 탭의 영상 주소 수집기(탭을 바꾸면 따라 바뀜) */
    private val webOf: () -> WebView,
    private val prefs: AppPrefs,
    private val catcherOf: () -> StreamCatcher,
    /** true = 전체화면 영상 시작(바 숨김), false = 원래 화면 상태로 복원 */
    private val onBars: (Boolean) -> Unit
) {
    private val web: WebView get() = webOf()
    private val catcher: StreamCatcher get() = catcherOf()
    private val h = Handler(Looper.getMainLooper())
    private var layer: VideoLayer? = null
    private var webView: View? = null
    private var cb: WebChromeClient.CustomViewCallback? = null
    private var native: NativePlayer? = null
    private var prevOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var shownAt = 0L
    private var retried = false
    private var reentering = false
    private val restoreRun = Runnable { reentering = false; retried = false; restoreScreen() }

    val isShowing get() = webView != null

    private fun orientation() = when (prefs.videoOrient) {
        0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    fun reorient() { if (isShowing) act.requestedOrientation = orientation() }

    /** 웹이 전체화면을 요청함(onShowCustomView) */
    fun show(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (isShowing) { callback.onCustomViewHidden(); return } // 두 번째 전체화면은 받지 않음
        h.removeCallbacks(restoreRun)
        webView = view; cb = callback
        shownAt = SystemClock.uptimeMillis()
        val re = reentering
        if (!reentering) { prevOrientation = act.requestedOrientation; retried = false }
        reentering = false
        // 방향·시스템 바를 먼저 최종 상태로(이후 크기가 바뀌는 일 없게). 화면은 크기가 자리 잡은 뒤에 보인다
        act.requestedOrientation = orientation()
        onBars(true)
        view.setBackgroundColor(android.graphics.Color.BLACK)
        (view.parent as? ViewGroup)?.removeView(view)
        val l = VideoLayer(act, prefs.videoSeekSec, prefs.videoFit,
            { sec -> seek(sec) },
            { m -> prefs.videoFit = m; (native ?: pending)?.setFit(m); web.evaluateJavascript(VideoScripts.videoFit(m), null) },
            { sp -> prefs.videoSeekSec = sp })
        l.setWeb(view)
        l.onHold = { exit() }
        layer = l
        (act.window.decorView as ViewGroup).addView(l, ViewGroup.LayoutParams(-1, -1))
        if (!re) { l.alpha = 0f; whenSettled(l) { grow(l) } }
        // 화면 맞춤은 보이기 전에 적용(보인 뒤 비율이 바뀌지 않게). 뒤의 것은 사이트가 되돌린 경우용(같은 값이면 변화 없음)
        for (t in longArrayOf(0, 100, 300, 1200, 2500)) h.postDelayed({ if (layer === l && native == null) web.evaluateJavascript(VideoScripts.videoFit(prefs.videoFit), null) }, t)
        h.postDelayed({ if (layer === l && native == null) web.evaluateJavascript(VideoScripts.VIDEO_PLAY, null) }, 250)
        // 전체화면이 된 프레임의 세션 알림을 기다렸다가 시작(이미 왔으면 바로). 알림이 없으면 메인 프레임에서 직접 읽음
        // 앱 플레이어는 웹 화면 아래에서 준비되므로 화면이 자리 잡는 동안 미리 시작
        if (freshInfo() != null) startNative(l)
        else h.postDelayed({ if (layer === l && startedFor !== l) startNative(l) }, 800)
    }

    /** 층 크기가 최종(원하는 방향, 시스템 바 숨김 반영)으로 자리 잡으면 [go]. 크기 변화가 100ms 멈출 때, 최대 0.9초 */
    private fun whenSettled(l: VideoLayer, go: () -> Unit) {
        val start = SystemClock.uptimeMillis()
        val o = orientation()
        val land = o == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val port = o == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        var done = false
        lateinit var tick: Runnable
        val lis = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> h.removeCallbacks(tick); h.postDelayed(tick, 100) }
        tick = Runnable {
            if (done || layer !== l) return@Runnable
            val ok = l.width > 0 && (!land || l.width > l.height) && (!port || l.height > l.width)
            if (!ok && SystemClock.uptimeMillis() - start < 900) { h.postDelayed(tick, 100); return@Runnable }
            done = true; l.removeOnLayoutChangeListener(lis); go()
        }
        l.addOnLayoutChangeListener(lis)
        h.postDelayed(tick, 150)
    }

    // 이번 전체화면 세션 정보: 전체화면이 된 프레임(iframe 포함)이 알림. 닫을 때 버림
    private var info: JSONObject? = null
    private var infoAt = 0L
    private var startedFor: VideoLayer? = null
    private fun freshInfo() = info?.takeIf { SystemClock.uptimeMillis() - infoAt < 3000 }

    /** 전체화면이 된 프레임이 알린 세션(대상 영상의 주소·위치·목록·길이) */
    fun onSession(json: String) {
        info = runCatching { JSONObject(json) }.getOrNull(); infoAt = SystemClock.uptimeMillis()
        layer?.let { l -> if (startedFor !== l) startNative(l) }
    }

    /**
     * 영상 꾹 누르기: 영상이 있는 프레임(iframe 포함)의 수집기가 450ms 누름을 알리면([onHold]) 진동하고 바로
     * 누르던 터치를 웹에서 취소한 뒤 누른 자리에 합성 탭 → 그 프레임이 사용자 탭 안에서 그 영상을 전체화면으로 연다.
     * 손가락을 뗄 때까지 남은 진짜 터치는 웹으로 보내지 않는다
     */
    private val hooked by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) } // 수집기 없으면 합성 탭이 페이지를 눌러 버림
    private var downX = 0f; private var downY = 0f
    private var fingerDown = false; private var upAt = 0L
    private var swallow = false   // 꾹 눌러 연 뒤 손가락을 뗄 때까지 웹으로 안 보냄
    private var synth = false     // 앱이 보내는 합성 터치 중
    private var cover: View? = null
    private var openX = -1f; private var openY = -1f; private var openAt = 0L; private var openLand = false

    /** 웹 화면 터치(Bars의 터치 리스너가 넘김). true면 이 터치는 웹으로 보내지 않음 */
    fun onWebTouch(e: MotionEvent): Boolean {
        if (synth) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; fingerDown = true; swallow = false }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fingerDown = false; upAt = SystemClock.uptimeMillis()
                if (swallow) { swallow = false; return true }
            }
        }
        return swallow
    }

    /** 페이지가 알린 영상 꾹 누름: 손을 떼기 전에 바로 연다 */
    fun onHold() {
        if (isShowing || !hooked) return
        if (!fingerDown && SystemClock.uptimeMillis() - upAt > 1000) return
        web.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        markOpen()
        if (fingerDown) {
            swallow = true
            val now = SystemClock.uptimeMillis()
            val c = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
            synth = true; try { web.dispatchTouchEvent(c) } finally { synth = false }
            c.recycle()
        }
        tapAt(downX, downY)
    }

    /** 꾹 누른 자리(화면 좌표)를 기억: 전체화면이 그 자리에서 커지게 */
    private fun markOpen() {
        val loc = IntArray(2); web.getLocationOnScreen(loc)
        openX = loc[0] + downX; openY = loc[1] + downY; openAt = SystemClock.uptimeMillis()
        val dv = act.window.decorView; openLand = dv.width > dv.height
    }

    /**
     * 전체화면이 꾹 누른 자리(없으면 가운데)에서 커지는 애니메이션.
     * 웹 화면·영상이 든 층을 직접 키우면 매 프레임 다시 그려 끊기므로, 검은 판만 키우고 층은 끝난 뒤 보인다
     */
    private fun grow(l: VideoLayer) {
        val decor = act.window.decorView as ViewGroup
        // 화면이 돌아갔으면 누른 자리 좌표가 맞지 않으므로 가운데에서
        val fromHold = SystemClock.uptimeMillis() - openAt < 3000 && (decor.width > decor.height) == openLand
        openAt = 0L // decorView 전체(0,0)를 덮으므로 화면 좌표 = 판 좌표
        val c = View(act).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        decor.addView(c, ViewGroup.LayoutParams(-1, -1))
        cover = c
        l.alpha = 0f
        c.pivotX = if (fromHold) openX else decor.width / 2f
        c.pivotY = if (fromHold) openY else decor.height / 2f
        c.scaleX = 0.3f; c.scaleY = 0.3f; c.alpha = 0.6f
        c.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction { dropCover(); l.alpha = 1f }.start()
    }

    private fun dropCover() {
        cover?.let { it.animate().cancel(); (it.parent as? ViewGroup)?.removeView(it) }
        cover = null
    }

    private fun tapAt(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, x, y, 0)
        synth = true
        try { web.dispatchTouchEvent(down); web.dispatchTouchEvent(up) } finally { synth = false }
        down.recycle(); up.recycle()
    }

    /** 회전 직후 사이트가 영상을 갈아끼워 전체화면이 닫혔을 때 다시 열기: 가장 잘 보이는 영상 */
    private fun reopen() {
        web.evaluateJavascript(VideoScripts.VIDEO_PICK + ";window.__cvWantFs=2;") { tapAt(1f, 1f) }
    }

    fun seek(sec: Int) {
        native?.let { it.seekBy(sec); return }
        web.evaluateJavascript(VideoScripts.videoSeek(sec), null)
    }

    fun pause() { native?.player?.pause() }

    /** 전체화면 종료. 회전 직후 반응형 사이트가 <video>를 갈아끼워 닫힌 경우 가로 유지 후 1회 재진입 */
    fun exit(fromWeb: Boolean = false): Boolean {
        if (!isShowing && !reentering) return false
        stopNative(resumeWeb = true)
        web.evaluateJavascript(VideoScripts.SESSION_END, null)
        info = null; startedFor = null
        h.removeCallbacksAndMessages(null)
        dropCover()
        layer?.let { it.removeAllViews(); (act.window.decorView as ViewGroup).removeView(it) }
        layer = null
        webView = null
        cb?.onCustomViewHidden(); cb = null
        val quickDrop = fromWeb && !retried && SystemClock.uptimeMillis() - shownAt < 1500 && act.requestedOrientation != prevOrientation
        if (quickDrop) {
            retried = true; reentering = true
            h.postDelayed({ if (reentering && !isShowing) reopen() }, 180)
            h.postDelayed(restoreRun, 1000)
            return true
        }
        reentering = false; retried = false
        restoreScreen()
        return true
    }

    private fun restoreScreen() {
        act.window.attributes = act.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        act.requestedOrientation = prevOrientation
        onBars(false)
    }

    /**
     * 앱 플레이어로 이어 재생. 주소는 세션 영상의 것만 쓴다(다른 영상 주소로 넘어가지 않음):
     * 영상 자체 주소(mp4 등) → 영상이 하나뿐이면 그 영상이 불러온 목록(없으면 페이지에서 잡은 목록)
     * → 여러 영상이면 그 영상이 불러온 목록과 최근 목록 중 길이가 같은 것
     */
    private fun startNative(l: VideoLayer) {
        startedFor = l
        val fresh = freshInfo()
        if (fresh != null) { info = null; pick(l, fresh); return }
        web.evaluateJavascript(VideoScripts.VIDEO_INFO) { r ->
            if (layer !== l || native != null || pending != null) return@evaluateJavascript
            pick(l, runCatching { JSONObject(JSONTokener(r).nextValue() as String) }.getOrNull())
        }
    }

    private fun pick(l: VideoLayer, o: JSONObject?) {
        val src = o?.optString("s").orEmpty()
        val man = o?.optString("m").orEmpty()
        val t = o?.optDouble("t", 0.0) ?: catcher.lastTime // 영상 정보가 없으면(iframe) 수집기가 알려 준 위치
        val dur = o?.optDouble("d", 0.0) ?: 0.0
        fun hdr(u: String) = catcher.headersFor(u) ?: mapOf("Referer" to (web.url ?: ""))
        val own = if (man.startsWith("http")) StreamCatcher.Stream(man, o?.optString("k").orEmpty(), hdr(man)) else null
        fun go(s: StreamCatcher.Stream?) {
            if (layer !== l || native != null || pending != null) return
            if (s != null) { play(l, listOf(s), 0, (t * 1000).toLong()); return }
            if (catcher.drm || src.startsWith("blob:"))
                Toast.makeText(act, if (catcher.drm) "DRM 보호 영상이라 웹 플레이어로 재생해요" else "이 사이트는 영상 주소를 숨겨서 웹 플레이어로 재생해요", Toast.LENGTH_SHORT).show()
        }
        when {
            o == null -> go(catcher.stream)
            src.startsWith("http") -> go(StreamCatcher.Stream(src, "file", hdr(src)))
            o.optInt("n") <= 1 -> go(own ?: catcher.stream?.takeIf { it.kind != "file" })
            dur <= 0.0 -> go(own)
            else -> { // 여러 영상: 길이로 그 영상의 목록 확인(네트워크라 백그라운드)
                val ua = web.settings.userAgentString
                Thread { val m = catcher.matchDuration(own, dur, ua); h.post { go(m ?: own) } }.start()
            }
        }
    }

    /** 웹 화면 아래에서 준비 중인 앱 플레이어(아직 웹 영상이 재생 중) */
    private var pending: NativePlayer? = null

    /**
     * 앱 플레이어를 웹 화면 아래에서 멈춘 채·소리 없이 준비한다. 그동안 웹 영상은 계속 재생되고,
     * 첫 화면이 나오면([handover]) 웹 영상의 지금 위치로 맞춰 이어받는다. 넘어가는 동안 검은 화면·멈춤이 없다
     */
    private fun play(l: VideoLayer, cands: List<StreamCatcher.Stream>, i: Int, startMs: Long) {
        val s = cands[i]
        var me: NativePlayer? = null
        val p = NativePlayer(act, s.url, s.kind, s.headers, web.settings.userAgentString, startMs, prefs.videoMaxH, prefs.videoFit) { code ->
            h.post {
                val cur = native ?: pending ?: return@post
                if (cur !== me || layer !== l) return@post
                val wasPending = cur === pending
                val pos = if (wasPending) (catcher.liveTime()?.let { (it * 1000).toLong() } ?: startMs)
                    else cur.player.currentPosition.let { if (it > 0) it else startMs }
                if (i + 1 < cands.size) { dropNative(); play(l, cands, i + 1, pos); return@post }
                stopNative(resumeWeb = !wasPending) // 넘기기 전이면 웹 영상은 이미 재생 중
                Toast.makeText(act, if (catcher.drm) "DRM 보호 영상이라 웹 플레이어로 재생해요" else "앱 플레이어가 이 영상을 열지 못해 웹 플레이어로 재생해요 ($code)", Toast.LENGTH_LONG).show()
            }
        }
        me = p
        p.player.playWhenReady = false; p.player.volume = 0f
        pending = p
        l.setNative(p.view)
        p.player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() { h.post { if (pending === p && layer === l) handover(l, p) } }
            override fun onPlaybackStateChanged(state: Int) {
                // 화면 없는(소리만) 영상은 첫 화면이 안 오므로 준비되면 조금 뒤 넘김
                if (state == androidx.media3.common.Player.STATE_READY) h.postDelayed({ if (pending === p && layer === l) handover(l, p) }, 500)
                // 영상이 끝나면 전체화면도 닫음
                if (state == androidx.media3.common.Player.STATE_ENDED) h.post { if (native === p) exit() }
            }
        })
    }

    /** 앱 플레이어로 넘김: 웹 영상의 지금 위치로 맞추고, 웹 화면을 가리고, 웹 영상은 멈춰 잡아 둔다 */
    private fun handover(l: VideoLayer, p: NativePlayer) {
        pending = null
        native = p
        catcher.liveTime()?.let { t ->
            val ms = (t * 1000).toLong()
            if (abs(ms - p.player.currentPosition) > 500) p.player.seekTo(ms)
        }
        p.player.volume = 1f
        p.player.playWhenReady = true
        p.view.post { if (native === p && layer === l) l.showNative() } // 영상 크기 배치가 끝난 다음 프레임에 보이기
        l.setPlayer(p.player)
        l.onTap = { native?.toggle() }
        l.removeQuality()
        l.addQuality(prefs.videoMaxH) { hh -> prefs.videoMaxH = hh; native?.setMaxHeight(hh) }
        // 웹 영상은 모든 프레임에서 멈추고, 앱 플레이어를 닫을 때까지 다시 재생되지 못하게 잡아 둔다
        web.evaluateJavascript(VideoScripts.FRAMES_PAUSE, null)
        web.evaluateJavascript(VideoScripts.VIDEO_PAUSE, null)
    }

    /** 앱 플레이어만 걷어냄(웹 영상은 잡아 둔 채) */
    private fun dropNative() {
        pending?.let { pending = null; layer?.setNative(null); it.release() }
        val p = native ?: return
        native = null
        layer?.let { it.setNative(null); it.setPlayer(null); it.onTap = null; it.removeQuality() }
        p.release()
    }

    private fun stopNative(resumeWeb: Boolean) {
        val p = native ?: run { dropNative(); return }
        val pos = p.positionSec; val playing = p.playing
        dropNative()
        if (resumeWeb) {
            web.evaluateJavascript(VideoScripts.framesResume(pos, playing), null)
            web.evaluateJavascript(VideoScripts.videoResume(pos, playing), null)
        }
    }
}
