package com.example.comicviewer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import com.example.comicviewer.video.StreamCatcher
import com.example.comicviewer.video.VideoController
import com.example.comicviewer.video.VideoScripts
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AutoCompleteTextView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.Filter
import android.widget.Filterable
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.comicviewer.chrome.Bars
import com.example.comicviewer.chrome.TabBar
import com.example.comicviewer.chrome.UrlBar
import com.example.comicviewer.controls.FloatButtons
import com.example.comicviewer.data.AdBlockStore
import com.example.comicviewer.data.AppPrefs
import com.example.comicviewer.data.TabStore
import com.example.comicviewer.data.ViewerStore
import com.example.comicviewer.domain.BandAnalyzer
import com.example.comicviewer.domain.BypassProxy
import com.example.comicviewer.domain.SnapEngine
import com.example.comicviewer.domain.UpdateManager
import com.example.comicviewer.domain.WebScripts
import com.example.comicviewer.ui.RegionEditor
import com.example.comicviewer.ui.Sheets
import com.example.comicviewer.ui.col
import com.example.comicviewer.ui.dp
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt

/** 웹툰 전용 브라우저 메인 액티비티 (뷰어 코디네이터) */
class MainActivity : Activity() {
    internal lateinit var prefs: AppPrefs
    internal lateinit var store: ViewerStore
    internal lateinit var adStore: AdBlockStore
    internal lateinit var tabStore: TabStore
    internal lateinit var updater: UpdateManager
    internal lateinit var regionEditor: RegionEditor
    internal val analyzer = BandAnalyzer()
    internal val buttons = FloatButtons(this)
    internal val bars = Bars(this)
    internal val urlBar = UrlBar(this)
    internal val tabs = TabBar(this)

    internal lateinit var web: WebView
    internal lateinit var autoBtn: Button
    internal lateinit var twoBtn: View
    internal lateinit var nextBtn: View
    internal lateinit var track: View
    internal lateinit var thumb: View

    internal val pageHandler = Handler(Looper.getMainLooper()) // 페이지 이동 시 일괄 취소되는 작업
    internal val appHandler = Handler(Looper.getMainLooper())  // 앱 전역 타이머 (onDestroy에서 일괄 취소)

    internal val density get() = resources.displayMetrics.density
    internal var rootW = 0
    internal val expanded get() = (if (rootW > 0) rootW / density else resources.configuration.screenWidthDp.toFloat()) >= 600f

    internal var quietUntil = 0L

    internal var pageAnim: ValueAnimator? = null
    internal var activeDialog: Dialog? = null
    internal var tickRunnable: Runnable? = null

    internal var auto = false
    internal var resumeAuto = false
    internal val clearResume = Runnable { resumeAuto = false }

    internal fun armResume() {
        resumeAuto = true
        appHandler.removeCallbacks(clearResume)
        appHandler.postDelayed(clearResume, 20_000)
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.setBackgroundDrawable(ColorDrawable(0xFF000000.toInt()))
        setContentView(R.layout.activity_main)
        bars.setupEdgeToEdge()

        prefs = AppPrefs(this)
        BypassProxy.init(prefs.raw)
        if (prefs.bypass) BypassProxy.apply(true)
        store = ViewerStore(prefs.raw)
        adStore = AdBlockStore(prefs.raw)
        tabStore = TabStore(prefs.raw)
        updater = UpdateManager(this) { sheetWidth() }
        regionEditor = RegionEditor(this, prefs) {
            analyzer.clear()
            scheduleAnalysis()
        }

        web = findViewById(R.id.web)
        video = VideoController(this, web, prefs, catcher) { on -> bars.applySystemBars(if (on) true else bars.full) }
        urlBar.init()
        bars.init()
        autoBtn = findViewById(R.id.autoBtn)
        twoBtn = findViewById(R.id.twoBtn)
        nextBtn = findViewById(R.id.nextBtn)

        applyKeepOn()
        initScrollBar()
        setupWebView()
        setupToolbarButtons()

        updateTwoBtn()
        buttons.applyAlpha()
        applyScale()
        buttons.applyBtnSize()
        buttons.init()
        buttons.applyEditVisual()
        applyCalm()

        if (prefs.foldAutoTwo) {
            prefs.two = expanded
            updateTwoBtn()
        }
        findViewById<View>(R.id.root).addOnLayoutChangeListener { _, l, _, r, _, ol, _, orr, _ ->
            val w = r - l
            if (w > 0 && w != orr - ol) {
                val first = rootW == 0
                rootW = w
                if (!first) onWidthChanged()
                else {
                    applyScale()
                    if (prefs.foldAutoTwo && prefs.two != expanded) {
                        prefs.two = expanded
                        updateTwoBtn()
                    }
                }
            }
        }

        updater.check()
        val shared = intent?.dataString ?: intent?.getStringExtra(Intent.EXTRA_TEXT)
        val initialTab = if (!shared.isNullOrBlank()) tabStore.add(shared) else tabStore.ensureInitial(prefs.lastUrl ?: "https://www.google.com")
        tabs.render()
        urlBar.go(initialTab.url)
    }

    internal var earlyAdInjected = false
    internal var lastNavUrl: String? = null
    internal val bypassReload = Runnable {
        val u = lastNavUrl
        if (web.url?.contains("warning.or.kr") == true && u != null) web.loadUrl(u) else web.reload()
    }
    internal val BLOCK_ERRORS = intArrayOf(
        WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
    ) // 시간 초과는 느린 서버·약한 신호에서도 나서 차단 신호로 보지 않음

    /** 인터넷이 실제로 되는 상태인지(오프라인·인증 전 와이파이에서 난 오류를 차단으로 학습하지 않게) */
    internal fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** 차단으로 보이는 오류면 우회 목록에 넣고 우회 적용 후 다시 불러온다(호스트당 1회). */
    internal fun learnBlocked(host: String?, mainFrame: Boolean): Boolean {
        if (!online()) return false
        val added = BypassProxy.learn(host) {
            runOnUiThread { pageHandler.removeCallbacks(bypassReload); pageHandler.postDelayed(bypassReload, 300) }
        }
        if (added && mainFrame) Toast.makeText(this, "차단 사이트로 확인돼 우회해서 다시 불러와요", Toast.LENGTH_SHORT).show()
        return added
    }
    internal var adBlockMode = false

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    internal fun setupWebView() {
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            offscreenPreRaster = true                  // 화면 밖도 미리 그려 빠른 스크롤 시 빈 화면 줄임
            mediaPlaybackRequiresUserGesture = false   // 영상 play()가 탭 없이 바로 시작
        }
        if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(web, VideoScripts.MEDIA_HOOK, setOf("*")) // 모든 프레임, 페이지 스크립트보다 먼저
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun syncUrls(host: String, urlsJson: String) {
                adStore.syncHost(host, urlsJson)
            }
            /** 영상 주소 수집기(MEDIA_HOOK) 알림: kind = hls / dash / file / drm */
            @JavascriptInterface
            fun mediaFound(url: String, kind: String, frame: String) = catcher.onFound(url, kind, frame)
            @JavascriptInterface
            fun videoTime(t: Double) { catcher.lastTime = t }
            @JavascriptInterface
            fun videoPicked(on: Boolean) { runOnUiThread { buttons.videoPicked = on; buttons.applyEditVisual() } }
            @JavascriptInterface
            fun toggleMenu() {
                runOnUiThread { if (!video.isShowing && System.currentTimeMillis() > bars.fullLockUntil) bars.setFull(!bars.full) }
            }
            @JavascriptInterface
            fun videoResult(ok: Boolean) {
                if (!ok) runOnUiThread { Toast.makeText(this@MainActivity, "전체화면으로 열 영상이 없어요", Toast.LENGTH_SHORT).show() }
            }
            @JavascriptInterface
            fun setAdMode(on: Boolean) {
                runOnUiThread {
                    adBlockMode = on
                    if (on) bars.setFull(true) else bars.setFull(false)
                }
            }
        }, "__cvBridge")
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        BandAnalyzer.userAgent = web.settings.userAgentString
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) {
                urlBar.showLoad(p)
                if (p >= 20 && !earlyAdInjected) {
                    earlyAdInjected = true
                    v.evaluateJavascript(WebScripts.EARLY_AD_SCRIPT, null)
                    v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
                }
            }
            override fun onShowCustomView(view: View, cb: CustomViewCallback) = video.show(view, cb)
            override fun onHideCustomView() { video.exit(fromWeb = true) }
            override fun onReceivedTitle(v: WebView, t: String?) {
                titleFresh = true
                if (tabStore.updateActive(title = t)) tabs.render()
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (!r.isForMainFrame && adStore.isBlocked(r.url?.toString())) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                // 요청 헤더(Referer·Origin·토큰 등)를 기억해 두고 앱 플레이어가 같은 헤더로 받게 한다
                catcher.onRequest(r.url.toString(), r.url?.path, r.requestHeaders)
                return null
            }
            override fun onPageCommitVisible(v: WebView, u: String) {
                earlyAdInjected = true
                v.evaluateJavascript(WebScripts.EARLY_AD_SCRIPT, null)
                v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
                v.evaluateJavascript(WebScripts.IMG_FAST, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PICK, null)
                if (!prefs.two) injectAdRules()
            }
            override fun onPageStarted(v: WebView, u: String, f: Bitmap?) {
                earlyAdInjected = false
                catcher.reset()
                adBlockMode = false
                buttons.videoPicked = false; buttons.applyEditVisual()
                pageHandler.removeCallbacksAndMessages(null)
                snapInfo = null
                analyzer.cancelPending()
                curKey = null
                saving = false
                titleStable = 0
                titleFresh = false
                atBottomShown = false
                nextBtn.visibility = View.GONE
                pageAnim?.cancel()
                stopHold()
                syncUrl(u)
                if (Uri.parse(u).host?.endsWith("warning.or.kr") == true) learnBlocked(lastNavUrl?.let { Uri.parse(it).host }, true)
                else lastNavUrl = u
                pageHandler.postDelayed({ if (web.progress < 100) urlBar.showLoad(100) }, 15000)
                for (i in 1..8) pageHandler.postDelayed({ checkTitle() }, 1000L * i)
            }
            override fun doUpdateVisitedHistory(v: WebView, u: String, isReload: Boolean) {
                syncUrl(u)
                if (buttons.videoPicked) { buttons.videoPicked = false; buttons.applyEditVisual() }
            }
            override fun onPageFinished(v: WebView, u: String) {
                titleFresh = true
                syncUrl(u)
                if (tabStore.updateActive(url = u, title = v.title)) tabs.render()
                injectScript()
                v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
                v.evaluateJavascript(WebScripts.IMG_FAST, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PICK, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PRELOAD, null)
                pageHandler.postDelayed({ checkTitle() }, 300)
                if (resumeAuto) {
                    resumeAuto = false
                    pageHandler.postDelayed({ applyAuto(true) }, prefs.nextWait * 100L)
                } else if (auto && prefs.autoPageMode) {
                    pageHandler.removeCallbacks(pageAutoRun)
                    pageHandler.postDelayed(pageAutoRun, 1500)
                }
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (e.errorCode in BLOCK_ERRORS && learnBlocked(r.url.host, r.isForMainFrame)) return
                if (r.isForMainFrame) Toast.makeText(this@MainActivity, "로드 실패 · ${e.description}", Toast.LENGTH_SHORT).show()
            }
            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                learnBlocked(Uri.parse(e.url).host, false) // 통신사 DNS 변조로 다른 서버 인증서가 온 경우
                h.cancel()
            }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val s = r.url.scheme
                return s != "http" && s != "https"
            }
        }
        bars.attachDrag()
        web.setOnScrollChangeListener { _, _, _, _, _ -> onScrolled() }
    }

    internal fun setupToolbarButtons() {
        findViewById<View>(R.id.backBtn).setOnClickListener { if (web.canGoBack()) web.goBack() }
        twoBtn.setOnClickListener { applyTwo(!prefs.two) }
        findViewById<View>(R.id.bookmarkBtn).setOnClickListener { openBookmarks() }
        findViewById<View>(R.id.historyBtn).setOnClickListener { openHistory() }
        findViewById<View>(R.id.editBtn).setOnClickListener { buttons.editMode = !buttons.editMode; buttons.applyEditVisual() }
        findViewById<View>(R.id.settingsBtn).setOnClickListener { openSettings() }
        autoBtn.setOnClickListener { applyAuto(!auto) }
        nextBtn.setOnClickListener { goNext() }
        findViewById<View>(R.id.downBtn).setOnClickListener { pageScroll(1) }
        findViewById<View>(R.id.videoBtn).setOnClickListener { video.requestFullscreen() }
        findViewById<View>(R.id.topBtn).setOnClickListener { pageAnim?.cancel(); applyAuto(false); web.scrollTo(0, 0) }
        findViewById<View>(R.id.addTabBtn).setOnClickListener { tabs.add() }
    }

    internal fun onWidthChanged() {
        if (video.isShowing) return
        regionEditor.close()
        applyScale()
        if (prefs.foldAutoTwo) {
            val want = expanded
            if (want != prefs.two) {
                prefs.two = want
                updateTwoBtn()
                if (!want) { web.reload(); return }
            }
        }
        injectScript()
    }

    internal val catcher = StreamCatcher()
    internal lateinit var video: VideoController

    override fun onDestroy() {
        video.exit()
        tickRunnable?.let { track.removeCallbacks(it) }
        activeDialog?.dismiss()
        activeDialog = null
        regionEditor.close()
        pageAnim?.cancel()
        bars.menuAnim?.cancel()
        updater.unregister()
        analyzer.shutdown()
        store.shutdown()
        applyAuto(false)
        stopHold()
        pageHandler.removeCallbacksAndMessages(null)
        appHandler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }

    override fun onPause() {
        calmSeconds = 0
        syncUrl(web.url)
        touching = false
        applyAuto(false)
        stopHold()
        video.pause()
        savePosNow(sync = true)
        web.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    @Deprecated("")
    override fun onBackPressed() {
        if (video.exit()) return
        if (regionEditor.close()) return
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean = if (!prefs.volScroll) super.onKeyDown(k, e) else when (k) {
        KeyEvent.KEYCODE_VOLUME_DOWN -> { if (e.repeatCount == 0 && !regionEditor.isOpen) pageScroll(1); true }
        KeyEvent.KEYCODE_VOLUME_UP -> { if (e.repeatCount == 0 && !regionEditor.isOpen) pageScroll(-1); true }
        else -> super.onKeyDown(k, e)
    }

    internal fun syncUrl(u: String?) {
        if (u.isNullOrEmpty() || u == "about:blank") return
        prefs.lastUrl = u
        prefs.addVisit(u)
        if (tabStore.updateActive(url = u)) tabs.render()
        urlBar.showUrl(u)
    }

    internal fun applyCalm() { if (!prefs.calmMode) setMask(false) }

    internal fun applyKeepOn() {
        if (prefs.keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---- 꾹 누름 연속 스크롤 ----
    internal var holding = false
    internal val holdFrame = object : Choreographer.FrameCallback {
        var last = 0L; var acc = 0f; var t0 = 0L
        override fun doFrame(t: Long) {
            if (!holding) return
            if (t0 == 0L) t0 = t
            if (last != 0L) {
                acc += prefs.holdSpeed * (if (prefs.calmMode) minOf(1f, (t - t0) / 1.0e9f) else 1f) * (t - last) / 1e9f
                val d = acc.toInt()
                if (d != 0) { web.scrollBy(0, d); acc -= d }
                if (atBottom()) { stopHold(); return }
            }
            last = t
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    internal fun startHold() {
        holding = true; applyAuto(false); pageAnim?.cancel(); bars.setFull(true)
        holdFrame.last = 0L; holdFrame.acc = 0f; holdFrame.t0 = 0L
        applyCalm()
        Choreographer.getInstance().postFrameCallback(holdFrame)
    }

    internal fun stopHold() {
        holding = false
        Choreographer.getInstance().removeFrameCallback(holdFrame)
        applyCalm()
    }

    internal fun applyScale() {
        val rw = if (rootW > 0) rootW else resources.displayMetrics.widthPixels
        val m = (rw * (100 - prefs.getImgScale(expanded)) / 200f).toInt()
        val lp = web.layoutParams as ViewGroup.MarginLayoutParams
        if (lp.leftMargin != m + bars.insetL || lp.rightMargin != m + bars.insetR) {
            lp.leftMargin = m + bars.insetL
            lp.rightMargin = m + bars.insetR
            web.layoutParams = lp
        }
    }

    internal fun updateTwoBtn() { twoBtn.isSelected = prefs.two }

    internal fun applyTwo(v: Boolean) {
        val was = prefs.two; prefs.two = v; updateTwoBtn()
        if (was && !v) web.reload() else injectScript()
    }

    internal fun injectScript() {
        snapInfo = null
        if (!prefs.two) { injectAdRules(); return }
        quietUntil = System.currentTimeMillis() + 9000
        web.evaluateJavascript(WebScripts.buildMainScript(prefs.two, prefs.rtl, prefs.gap), null)
    }

    /** 한쪽 보기에서도 이 사이트에 저장된 광고 제거 규칙이 있으면 규칙 적용 스크립트를 넣는다(없으면 아무것도 안 함) */
    internal fun injectAdRules() {
        web.evaluateJavascript(WebScripts.HAS_AD_RULES) { r ->
            if (r == "true" && !prefs.two) web.evaluateJavascript(WebScripts.buildMainScript(false, prefs.rtl, prefs.gap), null)
        }
    }

    internal var touching = false
    internal var touchEndAt = 0L

    internal fun userScrolling() = touching || System.currentTimeMillis() - touchEndAt < 1500

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && bars.full) bars.applySystemBars(true)
    }

    internal var atBottomShown = false
    internal fun atBottom() = web.contentHeight > 0 && web.scrollY > 0 &&
        web.scrollY + web.height - (if (bars.full) 0 else bars.navInset) >= web.contentHeight * density - 80

    // ---- 스크롤바 ----
    @SuppressLint("ClickableViewAccessibility")
    internal fun initScrollBar() {
        track = findViewById(R.id.scrollTrack)
        thumb = findViewById(R.id.scrollThumb)
        val thumbBg = GradientDrawable().apply { cornerRadius = 3 * density; setColor(getColor(R.color.thumb_idle)) }
        thumb.background = thumbBg
        fun grabStyle(on: Boolean) {
            thumbBg.setColor(getColor(if (on) R.color.accent else R.color.thumb_idle))
            thumb.pivotX = thumb.width.toFloat()
            thumb.animate().scaleX(if (on) 1.8f else 1f).setDuration(if (prefs.calmMode) 0L else 120L).start()
        }
        var grab = 0f; var dragging = false
        track.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val top = thumb.translationY
                    if (thumb.visibility == View.VISIBLE && e.y >= top - 28 * density && e.y <= top + thumb.height + 28 * density) {
                        dragging = true; grab = e.y - top; grabStyle(true)
                        applyAuto(false); pageAnim?.cancel()
                        track.parent.requestDisallowInterceptTouchEvent(true)
                        true
                    } else false
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    val range = web.contentHeight * density - web.height
                    val avail = (track.height - thumb.height).coerceAtLeast(1)
                    val r = ((e.y - grab) / avail).coerceIn(0f, 1f)
                    if (range > 0) web.scrollTo(0, (r * range).toInt())
                    updateThumb(); true
                } else false
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val was = dragging; dragging = false; if (was) grabStyle(false); was }
                else -> dragging
            }
        }
        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                try {
                    if (prefs.calmMode && ++calmSeconds >= 1200) {
                        calmSeconds = 0
                        Toast.makeText(this@MainActivity, "20분 지남 · 잠깐 쉬기", Toast.LENGTH_LONG).show()
                    }
                    updateThumb()
                    updateBottomState()
                    checkTitle()
                    if (++analyzeTick % 3 == 0) scheduleAnalysis()
                } catch (_: Exception) {
                }
                track.postDelayed(this, 1000)
            }
        }
        tickRunnable = tick
        track.postDelayed(tick, 1000)
    }

    internal fun updateThumb() {
        val range = web.contentHeight * density - web.height
        if (range <= 0) { thumb.visibility = View.GONE; return }
        thumb.visibility = View.VISIBLE
        val avail = (track.height - thumb.height).coerceAtLeast(0)
        thumb.translationY = (web.scrollY / range).coerceIn(0f, 1f) * avail
    }

    internal val saveRun = Runnable { savePosNow() }
    internal var lastScrollWork = 0L
    internal fun onScrolled() {
        if (System.currentTimeMillis() < quietUntil && !userScrolling()) { updateThumb(); return }
        val now = SystemClock.uptimeMillis()
        if (now - lastScrollWork < 33) return
        lastScrollWork = now
        flowTick()
        updateThumb()
        updateBottomState()
        if (prefs.snapImg) { pageHandler.removeCallbacks(analyzeRun); pageHandler.postDelayed(analyzeRun, 500) }
        if (saving && curKey != null) { pageHandler.removeCallbacks(saveRun); pageHandler.postDelayed(saveRun, 800) }
    }

    internal fun updateBottomState() {
        val b = atBottom()
        if (b != atBottomShown) {
            atBottomShown = b
            nextBtn.visibility = if (b) View.VISIBLE else View.GONE
            if (b && auto && prefs.autoNext) {
                applyAuto(false); armResume()
                pageHandler.postDelayed({ if (resumeAuto) goNext() }, 1200)
            }
        }
    }

    // ---- 다음화 ----
    internal var lastNextAt = 0L
    internal fun goNext() {
        if (System.currentTimeMillis() - lastNextAt < 3000) return
        lastNextAt = System.currentTimeMillis()
        nextBtn.visibility = View.GONE
        web.evaluateJavascript("window.__cvNext?window.__cvNext(true):''") { r ->
            if (r == null || r == "\"\"" || r == "null") {
                resumeAuto = false
                Toast.makeText(this, "다음화 없음", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- 페이지 스크롤 & 경계 멈춤 ----
    internal var animTargetY = 0
    internal var maskOn = false
    internal var calmSeconds = 0
    internal var snapInfo: SnapEngine.Parsed? = null
    internal var snapInfoAt = 0L
    internal var analyzeTick = 0
    internal val analyzeRun = Runnable { scheduleAnalysis() }
    internal val rescan = Runnable { analyzer.clear(); scheduleAnalysis() }

    internal fun pageScroll(dir: Int, onDecided: ((Float, Int) -> Unit)? = null) {
        val finalFull = if (buttons.editMode) bars.full else dir > 0
        val finalH = bars.visibleH(finalFull)
        bars.setFull(dir > 0)
        if (dir > 0 && prefs.autoNext && atBottom()) { goNext(); return }
        val dist = (finalH * (if (prefs.two) prefs.pageRatio2 else prefs.pageRatio) / 100f).toInt() * dir
        if (!prefs.snapImg) { animateScroll(dist); onDecided?.invoke(1f, prefs.smoothMs); return }
        val info = snapInfo
        if (info == null || System.currentTimeMillis() - snapInfoAt > 6000) {
            animateScroll(dist); onDecided?.invoke(1f, prefs.smoothMs); scheduleAnalysis(); return
        }
        val curPx = if (pageAnim?.isRunning == true) animTargetY else web.scrollY
        val d = SnapEngine.computeSnap(info, analyzer, prefs, curPx, dist, finalH, 0, density)
        val ms = if (d == null || dist == 0) prefs.smoothMs
        else (prefs.smoothMs * abs(d).toFloat() / abs(dist)).toInt().coerceIn(minOf(prefs.smoothMs, 120), prefs.smoothMs * 8)
        animateScroll(d ?: dist, ms)
        onDecided?.invoke(if (d == null || dist == 0) 1f else (abs(d).toFloat() / abs(dist)).coerceIn(0f, 1f), ms)
    }

    internal fun setMask(on: Boolean) {
        maskOn = on
        findViewById<View>(R.id.refDot).visibility = if (on) View.VISIBLE else View.GONE
        listOf(R.id.maskTop, R.id.maskBottom).forEach {
            findViewById<View>(it).animate().alpha(if (on) 1f else 0f).setDuration(if (on) 150L else 400L).start()
        }
    }

    internal val hideMask = Runnable { setMask(false) }
    internal fun flowTick() {
        if (!prefs.calmMode) return
        if (!maskOn) setMask(true)
        appHandler.removeCallbacks(hideMask)
        appHandler.postDelayed(hideMask, 350)
    }

    internal fun animateScroll(dist: Int, ms: Int = prefs.smoothMs) {
        pageAnim?.cancel()
        animTargetY = web.scrollY + dist
        if (ms == 0) { web.scrollBy(0, dist); return }
        var done = 0
        pageAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms.toLong()
            interpolator = if (prefs.calmMode) PathInterpolator(0.37f, 0f, 0.63f, 1f) else AccelerateDecelerateInterpolator()
            addUpdateListener {
                val target = (it.animatedValue as Float * dist).toInt()
                web.scrollBy(0, target - done)
                done = target
            }
            start()
        }
    }

    internal fun scheduleAnalysis() {
        if (!prefs.snapImg || web.progress < 100) return
        web.evaluateJavascript("window.__cvImgs?window.__cvImgs():''") { r ->
            val p = SnapEngine.parseImgs(r) ?: return@evaluateJavascript
            snapInfo = p; snapInfoAt = System.currentTimeMillis()
            val h = web.height / density; val cur = web.scrollY / density
            val vis = if (prefs.two) 2 * h else h
            val d = minOf(h * (if (prefs.two) prefs.pageRatio2 else prefs.pageRatio) / 100f, 3f * h)
            val lo = cur - 0.5f * h; val hi = cur + vis + d + 0.5f * h
            p.imgs.filter { it.t + it.h >= lo && it.t <= hi && it.src.startsWith("http") }
                .sortedBy { abs(it.t - cur) }
                .forEach { analyzer.enqueue(it.src, web.url ?: "", prefs.colorTol, prefs.blackL, prefs.blackW) }
        }
    }

    // ---- 자동 스크롤 ----
    internal val frame = object : Choreographer.FrameCallback {
        var last = 0L; var acc = 0f; var t0 = 0L
        override fun doFrame(t: Long) {
            if (!auto) return
            if (t0 == 0L) t0 = t
            if (last != 0L) {
                val ramp = if (prefs.calmMode) minOf(1f, (t - t0) / 1.5e9f) else 1f
                acc += prefs.autoSpeed * ramp * (t - last) / 1e9f
                val d = acc.toInt()
                if (d != 0) { web.scrollBy(0, d); acc -= d }
            }
            last = t
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    internal val pageAutoRun = object : Runnable {
        override fun run() {
            if (!auto) return
            if (atBottom()) {
                applyAuto(false)
                if (prefs.autoNext) { armResume(); goNext() }
                return
            }
            pageScroll(1) { ratio, ms ->
                val maxW = prefs.autoWait * 100L
                val minW = minOf(prefs.autoWaitMin * 100L, maxW)
                val wait = if (prefs.autoWaitScale) minW + (maxW - minW) * ratio else maxW.toFloat()
                if (auto && prefs.autoPageMode) {
                    pageHandler.removeCallbacks(this)
                    pageHandler.postDelayed(this, wait.toLong() + ms)
                }
            }
        }
    }

    internal fun applyAuto(v: Boolean) {
        if (auto == v) return
        auto = v
        autoBtn.text = if (v) "stop" else "auto"
        applyCalm()
        if (v) {
            pageAnim?.cancel()
            if (prefs.autoPageMode) pageHandler.post(pageAutoRun)
            else { frame.last = 0L; frame.acc = 0f; frame.t0 = 0L; Choreographer.getInstance().postFrameCallback(frame) }
        } else {
            Choreographer.getInstance().removeFrameCallback(frame)
            pageHandler.removeCallbacks(pageAutoRun)
        }
    }

    // ---- 웹툰 기록 / 이어보기 ----
    internal var curKey: String? = null
    internal var saving = false
    internal var lastTitle = ""
    internal var titleStable = 0
    internal var titleFresh = true

    internal val hideNotice = Runnable {
        val v = findViewById<View>(R.id.noticeView)
        if (prefs.calmMode) v.visibility = View.GONE
        else v.animate().alpha(0f).translationY(12 * density).setDuration(180).withEndAction { v.visibility = View.GONE }.start()
    }

    internal fun showNotice(title: String, sub: String? = null, action: String? = null, onAction: (() -> Unit)? = null) {
        val v = findViewById<View>(R.id.noticeView)
        findViewById<TextView>(R.id.noticeTitle).text = title
        findViewById<TextView>(R.id.noticeSub).apply { text = sub ?: ""; visibility = if (sub.isNullOrEmpty()) View.GONE else View.VISIBLE }
        findViewById<TextView>(R.id.noticeAction).apply {
            if (action == null) { visibility = View.GONE; setOnClickListener(null) }
            else {
                text = action; visibility = View.VISIBLE
                setOnClickListener { appHandler.removeCallbacks(hideNotice); v.visibility = View.GONE; onAction?.invoke() }
            }
        }
        v.animate().cancel()
        v.visibility = View.VISIBLE
        if (prefs.calmMode) { v.alpha = 1f; v.translationY = 0f }
        else { v.alpha = 0f; v.translationY = 12 * density; v.animate().alpha(1f).translationY(0f).setDuration(220).start() }
        appHandler.removeCallbacks(hideNotice)
        appHandler.postDelayed(hideNotice, 7000)
    }

    internal fun showSeriesNotice(key: String, seriesList: List<ViewerStore.Series>) {
        if (curKey != key) return
        val here = ViewerStore.cleanUrl(web.url) ?: return
        val sr = seriesList.firstOrNull { ViewerStore.baseOf(it).isNotEmpty() && ViewerStore.baseOf(it) == here } ?: return
        val lastUrl = sr.url
        showNotice(
            sr.name,
            "${sr.last}화까지 봄" + if (sr.max > sr.last) " · 최대 ${sr.max}화" else "",
            if (lastUrl.isNotEmpty() && ViewerStore.cleanUrl(lastUrl) != here) "이어보기" else null
        ) { urlBar.go(lastUrl) }
    }

    internal fun checkTitle() {
        val url = web.url
        if (url.isNullOrEmpty() || url == "about:blank" || !titleFresh) return
        val title = web.title ?: ""
        if (title == lastTitle) titleStable++ else { lastTitle = title; titleStable = 0 }
        var parsed = ViewerStore.parseTitle(title)
        val seriesList = store.loadSeries()
        val cleanHere = ViewerStore.cleanUrl(url)
        if (parsed != null && seriesList.any { ViewerStore.baseOf(it).isNotEmpty() && ViewerStore.baseOf(it) == cleanHere }) {
            parsed = null
        }
        if (parsed != null) {
            val par = ViewerStore.parentUrl(url)
            seriesList.firstOrNull { par != null && it.base == par }?.let { parsed = it.name to parsed!!.second }
        }
        val pr = parsed
        if (pr == null && (web.progress < 100 || titleStable < 2)) return
        val key = if (pr != null) ViewerStore.norm(pr.first) + "|" + pr.second else "u|" + url.substringBefore('#')
        if (key == curKey) return
        curKey = key; saving = false
        if (resumeAuto) { resumeAuto = false; pageHandler.postDelayed({ applyAuto(true) }, prefs.nextWait * 100L) }
        if (pr != null) {
            val (name, ep) = pr
            val normKey = ViewerStore.norm(name)
            val sr = seriesList.firstOrNull { it.key == normKey }
                ?: ViewerStore.Series(name, normKey, ep, ep, mutableSetOf(), "", 0L).also { seriesList.add(it) }
            ViewerStore.parentUrl(web.url)?.let { sr.base = it }
            sr.name = name; sr.last = ep; sr.max = maxOf(sr.max, ep); sr.eps.add(ep)
            sr.url = web.url ?: sr.url; sr.time = System.currentTimeMillis()
            store.saveSeries(seriesList)
        } else {
            showSeriesNotice(key, seriesList)
        }
        saving = true
    }

    internal fun savePosNow(sync: Boolean = false) {
        val k = curKey ?: return
        if (!saving || web.scrollY <= 0) return
        val y = web.scrollY
        val h = (web.contentHeight * density).coerceAtLeast(1f)
        store.savePos(ViewerStore.Pos(k, y, y / h, expanded, prefs.two, prefs.getImgScale(expanded)), sync)
    }

    // ---- 시트 열기 ----
    internal fun sheetWidth() = if (rootW > 0) rootW else resources.displayMetrics.widthPixels
    internal fun rootHeight() = findViewById<View>(R.id.root).height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

    internal fun openHistory() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showHistory(this, store, appHandler, sheetWidth(), rootHeight()) { urlBar.go(it) }
    }

    internal fun openBookmarks() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showBookmarks(this, store, appHandler, sheetWidth(), rootHeight(), { web.url }, { web.title }) { urlBar.go(it) }
    }

    internal fun openSettings() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showSettings(
            this, prefs, sheetWidth(), rootHeight(),
            Sheets.SettingsCallbacks(
                expanded = expanded,
                onScaleChanged = { applyScale() },
                onKeepOnChanged = { applyKeepOn() },
                onCalmChanged = { applyCalm() },
                onSnapEnabled = { scheduleAnalysis() },
                onColorTolChanged = { appHandler.removeCallbacks(rescan); appHandler.postDelayed(rescan, 700) },
                onOpenRegionEditor = {
                    regionEditor.show(findViewById(R.id.root), web, bars.insetL, bars.insetR, if (bars.full) 0 else bars.navInset)
                },
                onBtnSizeChanged = { buttons.applyBtnSize() },
                onBtnAlphaChanged = { buttons.applyAlpha() },
                onResetBtns = { buttons.resetPositions() },
                onVideoOrientChanged = { video.reorient() },
                onOpenAdBlocker = {
                    appHandler.postDelayed({
                        web.evaluateJavascript(WebScripts.buildMainScript(prefs.two, prefs.rtl, prefs.gap), null)
                        bars.setFull(true)
                        web.evaluateJavascript("window.__cvEx&&window.__cvEx(true)", null)
                    }, 400)
                },
                onDismiss = { needReload, needInject ->
                    updateTwoBtn()
                    if (needReload) web.reload() else if (needInject) injectScript()
                }
            )
        )
    }
}
