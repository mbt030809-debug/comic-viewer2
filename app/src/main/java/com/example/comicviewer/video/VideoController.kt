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
    /** true = 전체화면 영상 시작(바 숨김), false = 원래 화면 상태로 복원(화면 방향도 받는 쪽이 되돌림) */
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

    /** 전체화면 층이 떠 있음(사이트가 자기 전체화면을 닫아도 앱 플레이어로 보는 중이면 계속 true) */
    val isShowing get() = layer != null

    /** 화면 방향을 영상이 정하는 중(사이트가 닫은 전체화면을 다시 여는 사이 포함) */
    val holdsOrientation get() = isShowing || reentering

    private fun orientation() = when (prefs.videoOrient) {
        0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    fun reorient() { if (isShowing) act.requestedOrientation = orientation() }

    /** 웹이 전체화면을 요청함(onShowCustomView) */
    fun show(view: View, callback: WebChromeClient.CustomViewCallback) {
        val cur = layer
        if (cur != null) {
            // 사이트가 닫았다가 다시 연 전체화면: 앱 플레이어는 그대로 두고 웹 화면만 뒤에 다시 붙임
            if (webView == null && !useWeb) { adoptWeb(cur, view, callback); return }
            callback.onCustomViewHidden(); return // 두 번째 전체화면은 받지 않음
        }
        open(view, callback, prefs.videoApp)
    }

    /**
     * 전체화면 열기. [view] = 사이트 전체화면 화면(앱이 꾹 누르기로 바로 열면 null: 웹 화면 없이 앱 플레이어만).
     * [app] = 앱 플레이어로 재생(이번 전체화면만. 웹 플레이어 모드에서 사이트 전체화면이 안 열려 대신 열 때 true)
     */
    private fun open(view: View?, callback: WebChromeClient.CustomViewCallback?, app: Boolean) {
        holdPending = false
        h.removeCallbacks(restoreRun)
        webView = view; cb = callback
        shownAt = SystemClock.uptimeMillis()
        val re = reentering
        if (!reentering) { prevOrientation = act.requestedOrientation; retried = false }
        reentering = false
        // 방향·시스템 바를 먼저 최종 상태로(이후 크기가 바뀌는 일 없게). 화면은 크기가 자리 잡은 뒤에 보인다
        act.requestedOrientation = orientation()
        onBars(true)
        view?.setBackgroundColor(android.graphics.Color.BLACK)
        (view?.parent as? ViewGroup)?.removeView(view)
        val l = VideoLayer(act, prefs.videoSeekSec, prefs.videoFit,
            { sec -> seek(sec) },
            { m -> prefs.videoFit = m; (native ?: pending)?.setFit(m); web.evaluateJavascript(VideoScripts.videoFit(m), null) },
            { sp -> prefs.videoSeekSec = sp })
        l.setWeb(view)
        l.onHold = { exit() }
        l.onAskPos = { web.evaluateJavascript(VideoScripts.ASK_POS, null) }
        l.setAppMode(app)
        l.onPlayerMode = { on -> prefs.videoApp = on; switchPlayer(l, on) }
        layer = l
        (act.window.decorView as ViewGroup).addView(l, ViewGroup.LayoutParams(-1, -1))
        grown = false; settled = false; revealed = false; ready = null; useWeb = !app; webPos = -1.0
        // 앱 플레이어: 웹 영상은 지금 위치에서 멈춰 둔다. 검은 화면이 커지는 동안 앱 플레이어가 이 위치부터 받아 두고, 준비되면 보이며 재생
        // 웹 플레이어: 검은 화면이 커진 뒤 사이트 영상을 그대로 보임
        if (!useWeb) pauseWeb()
        l.alpha = 0f
        grow(l, animate = !re)
        whenSettled(l) { settled = true; tryReveal(l) }
        // 화면 맞춤은 보이기 전에 적용(웹으로 재생할 때 비율이 바뀌지 않게). 뒤의 것은 사이트가 되돌린 경우용(같은 값이면 변화 없음)
        for (t in longArrayOf(0, 100, 300, 1200, 2500)) h.postDelayed({ if (layer === l && native == null && webView != null) web.evaluateJavascript(VideoScripts.videoFit(prefs.videoFit), null) }, t)
        if (useWeb) return
        // 앱 플레이어가 끝내 준비되지 못하면 검은 화면에 갇히지 않게 웹 영상으로
        h.postDelayed({
            if (layer === l && !revealed) { webFallback(l, -1.0); Toast.makeText(act, "앱 플레이어 준비가 늦어 웹 플레이어로 재생해요", Toast.LENGTH_SHORT).show() }
        }, 12000)
        // 전체화면이 된 프레임의 세션 알림을 기다렸다가 시작(이미 왔으면 바로). 알림이 없으면 메인 프레임에서 직접 읽음
        if (freshInfo() != null) startNative(l)
        else h.postDelayed({ if (layer === l && startedFor !== l) startNative(l) }, 400)
    }

    // 전체화면 여는 중 상태: 검은 화면 다 커짐 / 화면 크기 자리 잡음 / 층 보임 / 웹으로 재생하기로 함
    private var grown = false; private var settled = false; private var revealed = false; private var useWeb = false
    private var startGuess = 0.0   // 전체화면 직전 웹 영상 위치(영상 정보가 없을 때)
    private var ready: NativePlayer? = null // 보던 위치까지 받아 둔 앱 플레이어(보이기 대기)

    /** 검은 화면이 다 커지고 화면 크기가 자리 잡았으면, 준비된 앱 플레이어(또는 웹 영상)를 보인다 */
    private fun tryReveal(l: VideoLayer) {
        if (layer !== l || revealed || !grown || !settled) return
        if (useWeb) { resumeWeb(webPos); reveal(l); return }
        val p = ready ?: return
        ready = null
        if (pending === p) handover(l, p)
    }

    /** 층을 보이고 검은 판은 살짝 흐려지며 걷힘 */
    private fun reveal(l: VideoLayer) {
        if (revealed) return
        revealed = true
        l.alpha = 1f
        cover?.let { c -> c.animate().cancel(); c.animate().alpha(0f).setDuration(150).withEndAction { if (cover === c) dropCover() }.start() }
    }

    private var webPos = -1.0
    /** 앱 플레이어를 못 쓰면 웹 영상으로 재생. [sec] < 0이면 멈춘 자리에서 그대로 */
    private fun webFallback(l: VideoLayer, sec: Double) {
        if (layer !== l) return
        if (webView == null) { closeToWeb(sec); return } // 사이트가 전체화면을 닫아 웹 화면이 없음
        dropNative(); ready = null
        useWeb = true; webPos = sec
        l.setAppMode(false)
        if (revealed) resumeWeb(sec) else tryReveal(l)
    }

    private fun pauseWeb() {
        startGuess = catcher.liveTime() ?: catcher.lastTime
        web.evaluateJavascript(VideoScripts.FRAMES_PAUSE, null)
        web.evaluateJavascript(VideoScripts.VIDEO_PAUSE, null)
    }

    /** 재생기 칩: 앱 → 웹은 앱 플레이어 위치에서 웹 영상 이어 재생, 웹 → 앱은 웹 영상을 멈추고 그 위치부터 앱 플레이어 준비 */
    private fun switchPlayer(l: VideoLayer, app: Boolean) {
        if (layer !== l) return
        if (!app) {
            if (webView == null) { closeToWeb(native?.positionSec ?: -1.0); return }
            useWeb = true; webPos = -1.0
            if (native != null) stopNative(resumeWeb = true) else webFallback(l, -1.0)
            return
        }
        if (native != null || pending != null) return
        useWeb = false
        pauseWeb()
        info = null
        startNative(l)
    }

    /**
     * 사이트가 닫은 뒤 웹 전체화면 없이 웹 영상으로 가야 할 때: 전체화면을 닫고 페이지 안 영상을 [sec](< 0이면 멈춘 자리)부터 재생.
     * 세션이 남아 있을 때 먼저 재생시키고 닫는다
     */
    private fun closeToWeb(sec: Double) {
        resumeWeb(sec)
        dropNative()
        exit()
    }

    /** 사이트가 다시 연 전체화면 화면을 붙인다. 앱 플레이어가 보이는 중이면 가린 채, 새로 생긴 웹 영상도 멈춰 잡아 둔다 */
    private fun adoptWeb(l: VideoLayer, view: View, callback: WebChromeClient.CustomViewCallback) {
        webView = view; cb = callback
        view.setBackgroundColor(android.graphics.Color.BLACK)
        (view.parent as? ViewGroup)?.removeView(view)
        l.setWeb(view)
        web.evaluateJavascript(VideoScripts.FRAMES_PAUSE, null)
        web.evaluateJavascript(VideoScripts.VIDEO_PAUSE, null)
    }

    /** 웹 영상을 [sec]부터 이어 재생. 앱이 뒤에 있으면 위치만 옮기고 재생하지 않는다 */
    private fun resumeWeb(sec: Double) {
        web.evaluateJavascript(VideoScripts.framesResume(sec, !background), null)
        web.evaluateJavascript(VideoScripts.videoResume(sec, !background), null)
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
        layer?.let { l -> if (startedFor !== l && !useWeb) startNative(l) } // 웹 플레이어로 볼 때는 시작 안 함
    }

    /**
     * 영상 꾹 누르기: 영상이 있는 프레임(iframe 포함)의 수집기가 450ms 누름을 알리면([onHold]) 진동하고 연다.
     * 사이트 전체화면은 사용자 동작(touchend)이 있어야 열리므로, 웹 플레이어 모드는 그 순간 앱이 손 뗌을 대신 보낸다([liftNow])
     */
    private val hooked by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) } // 수집기 없으면 합성 탭이 페이지를 눌러 버림
    private var downX = 0f; private var downY = 0f
    private var fingerDown = false; private var upAt = 0L
    private var downTime = 0L; private var lastX = 0f; private var lastY = 0f
    private var swallow = false   // 앱이 손 뗌을 대신 보낸 뒤 실제 손가락이 뗄 때까지 웹으로 안 보냄
    private var synth = false     // 앱이 보내는 합성 터치 중
    private var cover: View? = null
    private var openX = -1f; private var openY = -1f; private var openAt = 0L; private var openLand = false

    /** 웹 화면 터치(Bars의 터치 리스너가 넘김): 꾹 누른 자리·손 뗀 때 기록. true = 웹으로 보내지 않음 */
    fun onWebTouch(e: MotionEvent): Boolean {
        if (synth) return false
        val eat = swallow
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; downTime = e.downTime; fingerDown = true; swallow = false; return false }
            MotionEvent.ACTION_MOVE -> { lastX = e.x; lastY = e.y }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                fingerDown = false; upAt = SystemClock.uptimeMillis(); swallow = false
                if (holdPending && !eat) checkWebOpened()
            }
        }
        return eat
    }

    /** 손가락이 아직 눌린 채로 웹에 손 뗌(touchend)을 보낸다: 페이지가 이 사용자 동작으로 사이트 전체화면을 연다. 실제 손 뗌은 삼킴 */
    private fun liftNow() {
        val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, lastX, lastY, 0)
        synth = true
        try { web.dispatchTouchEvent(up) } finally { synth = false }
        up.recycle()
        swallow = true
        checkWebOpened()
    }

    /**
     * 페이지가 알린 영상 꾹 누름([json] = 그 영상의 주소·위치·목록·길이).
     * 앱 플레이어 모드: 사이트 전체화면을 기다리지 않고 바로 연다(사이트가 클릭을 막거나 전체화면을 허용하지 않아도 열림).
     *   손을 떼면 페이지가 사이트 전체화면도 열고, 열리면 뒤에 붙여 둔다([adoptWeb]: 앱 플레이어가 실패하면 웹 영상으로 이어 갈 자리)
     * 웹 플레이어 모드: 누른 채로 앱이 손 뗌을 대신 보내([liftNow]) 페이지가 바로 사이트 전체화면을 연다. 안 열리면 앱 플레이어로 대신 연다([fallbackToApp])
     */
    fun onHold(json: String) {
        if (isShowing || !hooked) return
        if (!fingerDown && SystemClock.uptimeMillis() - upAt > 1000) return
        web.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        markOpen()
        holdInfo = json
        if (!prefs.videoApp) {
            holdPending = true
            if (fingerDown) liftNow() else checkWebOpened()
            return
        }
        openDirect(json)
    }

    // 웹 플레이어 모드에서 꾹 누른 뒤 사이트 전체화면을 기다리는 중
    private var holdPending = false
    private var holdInfo = ""

    /** 페이지 알림: swap = 영상 태그가 바뀌어 다시 찾음, gone = 영상이 사라짐, reject = 사이트 전체화면 거절 */
    fun onHoldNote(code: String) {
        when (code) {
            "gone" -> fallbackToApp("영상 사라짐")
            "reject" -> fallbackToApp("웹 전체화면 거절")
        }
    }

    /** 손을 뗀 뒤 1.2초 안에 사이트 전체화면이 안 열리면 앱 플레이어로 */
    private fun checkWebOpened() { h.postDelayed({ fallbackToApp("웹 전체화면 안 열림") }, 1200) }

    private fun fallbackToApp(why: String) {
        if (!holdPending || isShowing) return
        holdPending = false
        openDirect(holdInfo)
    }

    /** 꾹 누른 영상의 정보로 웹 화면 없이 앱 플레이어 전체화면을 연다 */
    private fun openDirect(json: String) {
        info = runCatching { JSONObject(json) }.getOrNull(); infoAt = SystemClock.uptimeMillis()
        open(null, null, app = true)
    }

    /** 꾹 누른 자리(화면 좌표)를 기억: 전체화면이 그 자리에서 커지게 */
    private fun markOpen() {
        val loc = IntArray(2); web.getLocationOnScreen(loc)
        openX = loc[0] + downX; openY = loc[1] + downY; openAt = SystemClock.uptimeMillis()
        val dv = act.window.decorView; openLand = dv.width > dv.height
    }

    /**
     * 전체화면이 꾹 누른 자리(없으면 가운데)에서 검은 화면으로 천천히(0.4초) 커지는 애니메이션.
     * 검은 판은 앱 플레이어가 준비될 때까지 남고(그 사이 로딩 표시), 준비되면 [reveal]로 걷힌다
     */
    private fun grow(l: VideoLayer, animate: Boolean) {
        val decor = act.window.decorView as ViewGroup
        // 화면이 돌아갔으면 누른 자리 좌표가 맞지 않으므로 가운데에서
        val fromHold = SystemClock.uptimeMillis() - openAt < 3000 && (decor.width > decor.height) == openLand
        openAt = 0L // decorView 전체(0,0)를 덮으므로 화면 좌표 = 판 좌표
        val c = android.widget.FrameLayout(act).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        val spin = android.widget.ProgressBar(act).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            alpha = 0f
        }
        val sz = (40 * act.resources.displayMetrics.density).toInt()
        c.addView(spin, android.widget.FrameLayout.LayoutParams(sz, sz, android.view.Gravity.CENTER))
        spin.animate().alpha(0.8f).setStartDelay(700).setDuration(200).start() // 금방 준비되면 안 보임
        decor.addView(c, ViewGroup.LayoutParams(-1, -1))
        cover = c
        if (!animate) { grown = true; tryReveal(l); return }
        c.pivotX = if (fromHold) openX else decor.width / 2f
        c.pivotY = if (fromHold) openY else decor.height / 2f
        c.scaleX = 0.3f; c.scaleY = 0.3f; c.alpha = 0.6f
        c.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(400)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction { grown = true; tryReveal(l) }.start()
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

    /** 웹 영상이 알린 재생 위치·길이(초): 탐색 스와이프 재생바에 표시 */
    fun onWebPos(t: Double, dur: Double) { if (t.isFinite() && dur.isFinite()) layer?.setWebPos(t, dur) }

    fun seek(sec: Int) {
        native?.let { it.seekBy(sec); return }
        web.evaluateJavascript(VideoScripts.videoSeek(sec), null)
    }

    /** 앱이 뒤에 있음: 그동안 준비가 끝나도 재생을 시작하지 않는다(돌아와서 사용자가 눌러 재생) */
    private var background = false

    fun pause() { background = true; native?.player?.pause() }

    fun resume() { background = false }

    /**
     * 전체화면 종료. [fromWeb] = 사이트가 자기 전체화면을 닫음: 앱 플레이어 모드면 앱 플레이어는 그대로 두고 웹 화면만 뺀다.
     * 웹 플레이어 모드에서 회전 직후 반응형 사이트가 <video>를 갈아끼워 닫힌 경우는 가로 유지 후 1회 재진입
     */
    fun exit(fromWeb: Boolean = false): Boolean {
        if (!isShowing && !reentering) return false
        val l = layer
        if (fromWeb && l != null && !useWeb) {
            // 사이트가 자기 전체화면을 닫음(회전 뒤 영상 갈아끼우기 등): 앱 플레이어는 웹 화면과 상관없으니 그대로 두고 웹 화면만 뺀다
            l.setWeb(null); webView = null
            cb?.onCustomViewHidden(); cb = null
            return true
        }
        if (native == null) web.evaluateJavascript(VideoScripts.TAB_SHOW, null) // 준비 중에 닫으면 멈춰 둔 웹 영상만 풀어 줌(재생은 안 함)
        stopNative(resumeWeb = true)
        web.evaluateJavascript(VideoScripts.SESSION_END, null)
        info = null; startedFor = null; ready = null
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
        val t = o?.optDouble("t", 0.0) ?: startGuess // 영상 정보가 없으면(iframe) 수집기가 알려 준 전체화면 직전 위치
        val dur = o?.optDouble("d", 0.0) ?: 0.0
        fun hdr(u: String) = catcher.headersFor(u) ?: mapOf("Referer" to (web.url ?: ""))
        val own = if (man.startsWith("http")) StreamCatcher.Stream(man, o?.optString("k").orEmpty(), hdr(man)) else null
        fun go(s: StreamCatcher.Stream?) {
            if (layer !== l || native != null || pending != null) return
            if (s != null) { play(l, listOf(s), 0, (t * 1000).toLong()); return }
            webFallback(l, -1.0)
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

    /** 준비 중인 앱 플레이어(검은 화면 뒤에서 보던 위치부터 받는 중) */
    private var pending: NativePlayer? = null

    /**
     * 앱 플레이어를 멈춘 채·소리 없이 보던 위치([startMs])부터 준비한다. 첫 화면이 나오고 앞으로 0.6초분을 받아 두면
     * 검은 화면이 걷히며 그 자리에서 재생([handover]). 위치를 건너뛰지 않으므로 넘길 때 다시 받는 일이 없다
     */
    private fun play(l: VideoLayer, cands: List<StreamCatcher.Stream>, i: Int, startMs: Long) {
        val s = cands[i]
        var me: NativePlayer? = null
        val p = NativePlayer(act, s.url, s.kind, s.headers, web.settings.userAgentString, startMs, prefs.videoMaxH, prefs.videoFit) { code ->
            h.post {
                val cur = native ?: pending ?: return@post
                if (cur !== me || layer !== l) return@post
                val wasPending = cur === pending
                val pos = if (wasPending) startMs else cur.player.currentPosition.let { if (it > 0) it else startMs }
                if (i + 1 < cands.size) { dropNative(); play(l, cands, i + 1, pos); return@post }
                if (wasPending) webFallback(l, if (revealed) pos / 1000.0 else -1.0) // 보이기 전이면 웹 영상은 멈춘 자리 그대로
                else if (webView == null) closeToWeb(pos / 1000.0)
                else { useWeb = true; stopNative(resumeWeb = true); l.setAppMode(false) }
                Toast.makeText(act, if (catcher.drm) "DRM 보호 영상이라 웹 플레이어로 재생해요" else "앱 플레이어가 이 영상을 열지 못해 웹 플레이어로 재생해요 ($code)", Toast.LENGTH_LONG).show()
            }
        }
        me = p
        p.player.playWhenReady = false; p.player.volume = 0f
        pending = p
        l.setNative(p.view)
        var armed = false
        fun onReady() {
            if (armed || pending !== p || layer !== l) return
            armed = true
            whenBuffered(p) {
                if (pending !== p || layer !== l) return@whenBuffered
                if (revealed) handover(l, p) else { ready = p; tryReveal(l) }
            }
        }
        p.player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() { h.post { onReady() } }
            override fun onPlaybackStateChanged(state: Int) {
                // 화면 없는(소리만) 영상은 첫 화면이 안 오므로 준비되면 조금 뒤
                if (state == androidx.media3.common.Player.STATE_READY)
                    h.postDelayed({ onReady() }, if (p.player.currentTracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO)) 500 else 0)
                // 영상이 끝나면 전체화면도 닫음
                if (state == androidx.media3.common.Player.STATE_ENDED) h.post { if (native === p) exit() }
            }
        })
    }

    /** 받아 둔 앞부분이 0.6초 이상(또는 0.6초 지남)이면 [go]: 재생 직후 끊기지 않게 */
    private fun whenBuffered(p: NativePlayer, go: () -> Unit) {
        val t0 = SystemClock.uptimeMillis()
        val r = object : Runnable {
            override fun run() {
                if (pending !== p) return
                val ahead = p.player.bufferedPosition - p.player.currentPosition
                if (ahead >= 600 || p.player.playbackState == androidx.media3.common.Player.STATE_ENDED || SystemClock.uptimeMillis() - t0 > 600) go()
                else h.postDelayed(this, 40)
            }
        }
        r.run()
    }

    /** 앱 플레이어로 넘김: 받아 둔 자리에서 바로 재생, 웹 화면을 가리고, 웹 영상은 멈춰 잡아 둔다 */
    private fun handover(l: VideoLayer, p: NativePlayer) {
        pending = null
        native = p
        p.player.volume = 1f
        p.player.playWhenReady = !background
        if (revealed) p.view.post { if (native === p && layer === l) l.showNative() } // 영상 크기 배치가 끝난 다음 프레임에 보이기
        else { l.showNative(); reveal(l) } // 검은 화면 뒤에서 배치는 이미 끝남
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
