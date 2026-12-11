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
import com.example.comicviewer.reader.ReadHistory
import com.example.comicviewer.reader.Scroller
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
    internal val reader = Scroller(this)
    internal val history = ReadHistory(this)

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

    internal var activeDialog: Dialog? = null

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
            reader.scheduleAnalysis()
        }

        web = findViewById(R.id.web)
        video = VideoController(this, web, prefs, catcher) { on -> bars.applySystemBars(if (on) true else bars.full) }
        urlBar.init()
        bars.init()
        autoBtn = findViewById(R.id.autoBtn)
        twoBtn = findViewById(R.id.twoBtn)
        nextBtn = findViewById(R.id.nextBtn)

        applyKeepOn()
        reader.initScrollBar()
        setupWebView()
        setupToolbarButtons()

        updateTwoBtn()
        buttons.applyAlpha()
        applyScale()
        buttons.applyBtnSize()
        buttons.init()
        buttons.applyEditVisual()
        reader.applyCalm()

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
                history.titleFresh = true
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
                reader.snapInfo = null
                analyzer.cancelPending()
                history.curKey = null
                history.saving = false
                history.titleStable = 0
                history.titleFresh = false
                reader.atBottomShown = false
                nextBtn.visibility = View.GONE
                reader.pageAnim?.cancel()
                reader.stopHold()
                syncUrl(u)
                if (Uri.parse(u).host?.endsWith("warning.or.kr") == true) learnBlocked(lastNavUrl?.let { Uri.parse(it).host }, true)
                else lastNavUrl = u
                pageHandler.postDelayed({ if (web.progress < 100) urlBar.showLoad(100) }, 15000)
                for (i in 1..8) pageHandler.postDelayed({ history.checkTitle() }, 1000L * i)
            }
            override fun doUpdateVisitedHistory(v: WebView, u: String, isReload: Boolean) {
                syncUrl(u)
                if (buttons.videoPicked) { buttons.videoPicked = false; buttons.applyEditVisual() }
            }
            override fun onPageFinished(v: WebView, u: String) {
                history.titleFresh = true
                syncUrl(u)
                if (tabStore.updateActive(url = u, title = v.title)) tabs.render()
                injectScript()
                v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
                v.evaluateJavascript(WebScripts.IMG_FAST, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PICK, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PRELOAD, null)
                pageHandler.postDelayed({ history.checkTitle() }, 300)
                if (reader.resumeAuto) {
                    reader.resumeAuto = false
                    pageHandler.postDelayed({ reader.applyAuto(true) }, prefs.nextWait * 100L)
                } else if (reader.auto && prefs.autoPageMode) {
                    pageHandler.removeCallbacks(reader.pageAutoRun)
                    pageHandler.postDelayed(reader.pageAutoRun, 1500)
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
        web.setOnScrollChangeListener { _, _, _, _, _ -> reader.onScrolled() }
    }

    internal fun setupToolbarButtons() {
        findViewById<View>(R.id.backBtn).setOnClickListener { if (web.canGoBack()) web.goBack() }
        twoBtn.setOnClickListener { applyTwo(!prefs.two) }
        findViewById<View>(R.id.bookmarkBtn).setOnClickListener { openBookmarks() }
        findViewById<View>(R.id.historyBtn).setOnClickListener { openHistory() }
        findViewById<View>(R.id.editBtn).setOnClickListener { buttons.editMode = !buttons.editMode; buttons.applyEditVisual() }
        findViewById<View>(R.id.settingsBtn).setOnClickListener { openSettings() }
        autoBtn.setOnClickListener { reader.applyAuto(!reader.auto) }
        nextBtn.setOnClickListener { reader.goNext() }
        findViewById<View>(R.id.downBtn).setOnClickListener { reader.pageScroll(1) }
        findViewById<View>(R.id.videoBtn).setOnClickListener { video.requestFullscreen() }
        findViewById<View>(R.id.topBtn).setOnClickListener { reader.pageAnim?.cancel(); reader.applyAuto(false); web.scrollTo(0, 0) }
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
        reader.tickRunnable?.let { track.removeCallbacks(it) }
        activeDialog?.dismiss()
        activeDialog = null
        regionEditor.close()
        reader.pageAnim?.cancel()
        bars.menuAnim?.cancel()
        updater.unregister()
        analyzer.shutdown()
        store.shutdown()
        reader.applyAuto(false)
        reader.stopHold()
        pageHandler.removeCallbacksAndMessages(null)
        appHandler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }

    override fun onPause() {
        reader.calmSeconds = 0
        syncUrl(web.url)
        reader.touching = false
        reader.applyAuto(false)
        reader.stopHold()
        video.pause()
        history.savePosNow(sync = true)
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
        KeyEvent.KEYCODE_VOLUME_DOWN -> { if (e.repeatCount == 0 && !regionEditor.isOpen) reader.pageScroll(1); true }
        KeyEvent.KEYCODE_VOLUME_UP -> { if (e.repeatCount == 0 && !regionEditor.isOpen) reader.pageScroll(-1); true }
        else -> super.onKeyDown(k, e)
    }

    internal fun syncUrl(u: String?) {
        if (u.isNullOrEmpty() || u == "about:blank") return
        prefs.lastUrl = u
        prefs.addVisit(u)
        if (tabStore.updateActive(url = u)) tabs.render()
        urlBar.showUrl(u)
    }

    internal fun applyKeepOn() {
        if (prefs.keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
        reader.snapInfo = null
        if (!prefs.two) { injectAdRules(); return }
        reader.quietUntil = System.currentTimeMillis() + 9000
        web.evaluateJavascript(WebScripts.buildMainScript(prefs.two, prefs.rtl, prefs.gap), null)
    }

    /** 한쪽 보기에서도 이 사이트에 저장된 광고 제거 규칙이 있으면 규칙 적용 스크립트를 넣는다(없으면 아무것도 안 함) */
    internal fun injectAdRules() {
        web.evaluateJavascript(WebScripts.HAS_AD_RULES) { r ->
            if (r == "true" && !prefs.two) web.evaluateJavascript(WebScripts.buildMainScript(false, prefs.rtl, prefs.gap), null)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && bars.full) bars.applySystemBars(true)
    }

        web.scrollY + web.height - (if (bars.full) 0 else bars.navInset) >= web.contentHeight * density - 80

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
                onCalmChanged = { reader.applyCalm() },
                onSnapEnabled = { reader.scheduleAnalysis() },
                onColorTolChanged = { appHandler.removeCallbacks(reader.rescan); appHandler.postDelayed(reader.rescan, 700) },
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
