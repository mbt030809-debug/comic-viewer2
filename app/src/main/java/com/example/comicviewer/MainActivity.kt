package com.example.comicviewer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.ActivityInfo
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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.json.JSONTokener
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
import com.example.comicviewer.data.AdBlockStore
import com.example.comicviewer.data.AppPrefs
import com.example.comicviewer.data.TabStore
import com.example.comicviewer.data.ViewerStore
import com.example.comicviewer.domain.BandAnalyzer
import com.example.comicviewer.domain.BypassProxy
import com.example.comicviewer.domain.SnapEngine
import com.example.comicviewer.domain.UpdateManager
import com.example.comicviewer.domain.WebScripts
import com.example.comicviewer.ui.NativePlayer
import com.example.comicviewer.ui.RegionEditor
import com.example.comicviewer.ui.Sheets
import com.example.comicviewer.ui.VideoLayer
import com.example.comicviewer.ui.col
import com.example.comicviewer.ui.dp
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt

/** 웹툰 전용 브라우저 메인 액티비티 (뷰어 코디네이터) */
class MainActivity : Activity() {
    private lateinit var prefs: AppPrefs
    private lateinit var store: ViewerStore
    private lateinit var adStore: AdBlockStore
    private lateinit var tabStore: TabStore
    private lateinit var updater: UpdateManager
    private lateinit var regionEditor: RegionEditor
    private val analyzer = BandAnalyzer()

    private lateinit var web: WebView
    private lateinit var urlInput: AutoCompleteTextView
    private lateinit var topBar: View
    private lateinit var autoBtn: Button
    private lateinit var twoBtn: View
    private lateinit var nextBtn: View
    private lateinit var track: View
    private lateinit var thumb: View
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var tabRow: LinearLayout

    private val pageHandler = Handler(Looper.getMainLooper()) // 페이지 이동 시 일괄 취소되는 작업
    private val appHandler = Handler(Looper.getMainLooper())  // 앱 전역 타이머 (onDestroy에서 일괄 취소)

    private val density get() = resources.displayMetrics.density
    private var rootW = 0
    private val expanded get() = (if (rootW > 0) rootW / density else resources.configuration.screenWidthDp.toFloat()) >= 600f

    private var insetL = 0
    private var insetR = 0
    private var navInset = 0
    private var barInset = 0
    private var quietUntil = 0L

    private var pageAnim: ValueAnimator? = null
    private var menuAnim: ValueAnimator? = null
    private var activeDialog: Dialog? = null
    private var tickRunnable: Runnable? = null

    private var auto = false
    private var resumeAuto = false
    private val clearResume = Runnable { resumeAuto = false }

    private fun armResume() {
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
        setupEdgeToEdge()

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
        urlInput = findViewById(R.id.urlInput)
        setupUrlSuggest()
        urlInput.setOnFocusChangeListener { _, has ->
            if (has) {
                val t = urlInput.text.toString()
                urlInput.setText(t)
                urlInput.selectAll()
            } else {
                shownUrl = null
                showUrl(web.url)
            }
        }
        topBar = findViewById(R.id.topBar)
        topBar.post { if (!full) { val h = topBar.height.takeIf { it > 0 }?.toFloat() ?: menuHeightPx(false).toFloat(); applyBarOffset(h, h) } }
        autoBtn = findViewById(R.id.autoBtn)
        twoBtn = findViewById(R.id.twoBtn)
        nextBtn = findViewById(R.id.nextBtn)
        tabScroll = findViewById(R.id.tabScroll)
        tabRow = findViewById(R.id.tabRow)

        applyKeepOn()
        initScrollBar()
        setupWebView()
        setupToolbarButtons()

        updateTwoBtn()
        applyBtnAlpha()
        applyScale()
        applyBtnSize()
        initDraggableButtons()
        applyEditVisual()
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
        renderTabs()
        go(initialTab.url)
    }

    private var earlyAdInjected = false
    private var lastNavUrl: String? = null
    private val bypassReload = Runnable {
        val u = lastNavUrl
        if (web.url?.contains("warning.or.kr") == true && u != null) web.loadUrl(u) else web.reload()
    }
    private val BLOCK_ERRORS = intArrayOf(
        WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
    ) // 시간 초과는 느린 서버·약한 신호에서도 나서 차단 신호로 보지 않음

    /** 인터넷이 실제로 되는 상태인지(오프라인·인증 전 와이파이에서 난 오류를 차단으로 학습하지 않게) */
    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** 차단으로 보이는 오류면 우회 목록에 넣고 우회 적용 후 다시 불러온다(호스트당 1회). */
    private fun learnBlocked(host: String?, mainFrame: Boolean): Boolean {
        if (!online()) return false
        val added = BypassProxy.learn(host) {
            runOnUiThread { pageHandler.removeCallbacks(bypassReload); pageHandler.postDelayed(bypassReload, 300) }
        }
        if (added && mainFrame) Toast.makeText(this, "차단 사이트로 확인돼 우회해서 다시 불러와요", Toast.LENGTH_SHORT).show()
        return added
    }
    private var adBlockMode = false

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun setupWebView() {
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
            WebViewCompat.addDocumentStartJavaScript(web, WebScripts.MEDIA_HOOK, setOf("*")) // 모든 프레임, 페이지 스크립트보다 먼저
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun syncUrls(host: String, urlsJson: String) {
                adStore.syncHost(host, urlsJson)
            }
            /** 영상 주소 수집기(MEDIA_HOOK) 알림: kind = hls / dash / file / drm */
            @JavascriptInterface
            fun mediaFound(url: String, kind: String, frame: String) {
                if (kind == "drm") { drmSeen = true; return }
                noteStream(url, kind, synchronized(reqHeaders) { reqHeaders[url] } ?: mapOf("Referer" to frame))
            }
            @JavascriptInterface
            fun videoTime(t: Double) { lastVideoTime = t }
            @JavascriptInterface
            fun videoPicked(on: Boolean) { runOnUiThread { videoPicked = on; applyEditVisual() } }
            @JavascriptInterface
            fun toggleMenu() {
                runOnUiThread { if (videoView == null && System.currentTimeMillis() > fullLockUntil) setFull(!full) }
            }
            @JavascriptInterface
            fun videoResult(ok: Boolean) {
                if (!ok) runOnUiThread { Toast.makeText(this@MainActivity, "전체화면으로 열 영상이 없어요", Toast.LENGTH_SHORT).show() }
            }
            @JavascriptInterface
            fun setAdMode(on: Boolean) {
                runOnUiThread {
                    adBlockMode = on
                    if (on) setFull(true) else setFull(false)
                }
            }
        }, "__cvBridge")
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        BandAnalyzer.userAgent = web.settings.userAgentString
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) {
                showLoad(p)
                if (p >= 20 && !earlyAdInjected) {
                    earlyAdInjected = true
                    v.evaluateJavascript(WebScripts.EARLY_AD_SCRIPT, null)
                    v.evaluateJavascript(WebScripts.AUTOPLAY_MUTE, null)
                }
            }
            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                if (videoView != null) { cb.onCustomViewHidden(); return }
                appHandler.removeCallbacks(videoRestoreRun)
                videoView = view; videoCb = cb
                videoShownAt = SystemClock.uptimeMillis()
                if (!videoReentering) {
                    prevOrientation = requestedOrientation
                    videoRetried = false
                }
                videoReentering = false
                requestedOrientation = videoOrientation()
                view.setBackgroundColor(Color.BLACK)
                (view.parent as? ViewGroup)?.removeView(view)
                val layer = VideoLayer(this@MainActivity, prefs.videoSeekSec, prefs.videoFit,
                    { sec -> seekVideo(sec) },
                    { m -> prefs.videoFit = m; native?.setFit(m); web.evaluateJavascript(WebScripts.videoFit(m), null) },
                    { sp -> prefs.videoSeekSec = sp })
                for (t in longArrayOf(400, 1200, 2500)) pageHandler.postDelayed({ if (videoLayer === layer) web.evaluateJavascript(WebScripts.videoFit(prefs.videoFit), null) }, t)
                pageHandler.postDelayed({ if (videoLayer === layer && native == null) web.evaluateJavascript(WebScripts.VIDEO_PLAY, null) }, 250)
                layer.addView(view, 0, ViewGroup.LayoutParams(-1, -1))
                videoLayer = layer
                (window.decorView as ViewGroup).addView(layer, ViewGroup.LayoutParams(-1, -1))
                applySystemBars(true)
                startNative(layer)
            }
            override fun onHideCustomView() { exitVideo(fromWeb = true) }
            override fun onReceivedTitle(v: WebView, t: String?) {
                titleFresh = true
                if (tabStore.updateActive(title = t)) renderTabs()
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (!r.isForMainFrame && adStore.isBlocked(r.url?.toString())) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                // 요청 헤더(Referer·Origin·토큰 등)를 기억해 두고 앱 플레이어가 같은 헤더로 받게 한다
                val u = r.url.toString()
                r.requestHeaders?.let { h -> synchronized(reqHeaders) { reqHeaders[u] = h } }
                r.url?.path?.lowercase()?.let {
                    if (it.endsWith(".m3u8")) noteStream(u, "hls", r.requestHeaders ?: emptyMap())
                    else if (it.endsWith(".mpd")) noteStream(u, "dash", r.requestHeaders ?: emptyMap())
                }
                return null
            }
            override fun onPageCommitVisible(v: WebView, u: String) {
                earlyAdInjected = true
                v.evaluateJavascript(WebScripts.EARLY_AD_SCRIPT, null)
                v.evaluateJavascript(WebScripts.AUTOPLAY_MUTE, null)
                v.evaluateJavascript(WebScripts.IMG_FAST, null)
                v.evaluateJavascript(WebScripts.VIDEO_PICK, null)
                if (!prefs.two) injectAdRules()
            }
            override fun onPageStarted(v: WebView, u: String, f: Bitmap?) {
                earlyAdInjected = false
                streamUrl = null; streamKind = ""; drmSeen = false; lastVideoTime = 0.0
                adBlockMode = false
                videoPicked = false; applyEditVisual()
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
                pageHandler.postDelayed({ if (web.progress < 100) showLoad(100) }, 15000)
                for (i in 1..8) pageHandler.postDelayed({ checkTitle() }, 1000L * i)
            }
            override fun doUpdateVisitedHistory(v: WebView, u: String, isReload: Boolean) {
                syncUrl(u)
                if (videoPicked) { videoPicked = false; applyEditVisual() }
            }
            override fun onPageFinished(v: WebView, u: String) {
                titleFresh = true
                syncUrl(u)
                if (tabStore.updateActive(url = u, title = v.title)) renderTabs()
                injectScript()
                v.evaluateJavascript(WebScripts.AUTOPLAY_MUTE, null)
                v.evaluateJavascript(WebScripts.IMG_FAST, null)
                v.evaluateJavascript(WebScripts.VIDEO_PICK, null)
                v.evaluateJavascript(WebScripts.VIDEO_PRELOAD, null)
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
        val vc = ViewConfiguration.get(this)
        val touchSlop = vc.scaledTouchSlop
        val minFling = vc.scaledMinimumFlingVelocity
        val maxFling = vc.scaledMaximumFlingVelocity.toFloat()
        var downRawX = 0f; var downRawY = 0f; var lastRawY = 0f; var lastDy = 0f
        var draggingBar = false; var barMoved = false; var barH = 0f
        var vt: VelocityTracker? = null
        web.setOnTouchListener { _, e ->
            // rawY 기준으로 속도 추적(툴바 이동 중에도 진짜 손가락 플링 속도 보존)
            val rawEv = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(rawEv) }
                    downRawX = e.rawX; downRawY = e.rawY; lastRawY = e.rawY; lastDy = 0f
                    draggingBar = false; barMoved = false
                    barH = menuHeightPx(applyPadding = !full).coerceAtLeast(1).toFloat()
                    touching = true; resumeAuto = false; pageAnim?.cancel(); if (auto) applyAuto(false)
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(rawEv)
                    val dy = e.rawY - lastRawY
                    lastRawY = e.rawY
                    if (!draggingBar) {
                        val adx = abs(e.rawX - downRawX); val ady = abs(e.rawY - downRawY)
                        if (ady > touchSlop && ady > adx * 1.2f && System.currentTimeMillis() > fullLockUntil) {
                            draggingBar = true
                            menuAnim?.cancel()
                            topBar.visibility = View.VISIBLE
                        }
                    }
                    if (draggingBar && e.pointerCount == 1) {
                        val canHide = !editMode
                        val canShow = !adBlockMode
                        val minO = if (canHide) 0f else barH
                        val maxO = if (canShow) barH else 0f
                        val next = (barOffset + dy).coerceIn(minO, maxO)
                        val consumed = next - barOffset
                        if (consumed != 0f) {
                            barMoved = true
                            lastDy = dy
                            applyBarOffset(next, barH)
                            e.offsetLocation(0f, -consumed)
                            if (next < barH && urlInput.hasFocus()) urlInput.clearFocus()
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(rawEv)
                    val vy = vt?.let { it.computeCurrentVelocity(1000, maxFling); it.yVelocity } ?: 0f
                    vt?.recycle(); vt = null
                    touching = false; touchEndAt = System.currentTimeMillis()
                    if (draggingBar) {
                        draggingBar = false
                        val open = when {
                            vy > minFling && barOffset > 0f -> true
                            vy < -minFling && barOffset < barH -> false
                            lastDy > 2f && barOffset > barH * 0.2f -> true
                            lastDy < -2f && barOffset < barH * 0.8f -> false
                            else -> barOffset >= barH * 0.5f
                        }
                        val flingV = if (barMoved && e.actionMasked == MotionEvent.ACTION_UP && abs(vy) > minFling) abs(vy) else 0f
                        snapBar(hide = !open, h = barH, v = flingV)
                        // 툴바 이동으로 WebView 로컬 속도가 줄어든 경우 원래 손가락 플링 속도를 이어줌
                        if (barMoved && e.actionMasked == MotionEvent.ACTION_UP && abs(vy) > minFling) {
                            web.post { web.flingScroll(0, (-vy).toInt()) }
                        }
                    }
                    barMoved = false
                }
            }
            rawEv.recycle()
            false
        }
        web.setOnScrollChangeListener { _, _, _, _, _ -> onScrolled() }
    }

    private fun setupToolbarButtons() {
        findViewById<View>(R.id.backBtn).setOnClickListener { if (web.canGoBack()) web.goBack() }
        findViewById<View>(R.id.goBtn).setOnClickListener { go(urlInput.text.toString()) }
        urlInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO || id == EditorInfo.IME_ACTION_DONE) { go(urlInput.text.toString()); true } else false
        }
        twoBtn.setOnClickListener { applyTwo(!prefs.two) }
        findViewById<View>(R.id.bookmarkBtn).setOnClickListener { openBookmarks() }
        findViewById<View>(R.id.historyBtn).setOnClickListener { openHistory() }
        findViewById<View>(R.id.editBtn).setOnClickListener { editMode = !editMode; applyEditVisual() }
        findViewById<View>(R.id.settingsBtn).setOnClickListener { openSettings() }
        autoBtn.setOnClickListener { applyAuto(!auto) }
        nextBtn.setOnClickListener { goNext() }
        findViewById<View>(R.id.downBtn).setOnClickListener { pageScroll(1) }
        findViewById<View>(R.id.videoBtn).setOnClickListener { enterVideoFullscreen() }
        findViewById<View>(R.id.topBtn).setOnClickListener { pageAnim?.cancel(); applyAuto(false); web.scrollTo(0, 0) }
        findViewById<View>(R.id.addTabBtn).setOnClickListener { addTab() }
    }

    // ---- 멀티 탭 바 ----
    private fun renderTabs() {
        tabRow.removeAllViews()
        val activeId = tabStore.activeId
        val multi = tabStore.tabs.size > 1
        var activeChip: View? = null
        tabStore.tabs.forEach { t ->
            val isAct = t.id == activeId
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isAct) R.drawable.bg_btn_small_accent else R.drawable.bg_field_small)
                setPadding(dp(11), 0, if (multi) dp(4) else dp(11), 0)
                isClickable = true; isFocusable = true
                setOnClickListener { if (!isAct) switchTab(t.id) }
            }
            val label = TextView(this).apply {
                text = t.label()
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(128)
                setTextColor(col(if (isAct) R.color.on_accent else R.color.txt2))
                if (isAct) setTypeface(null, Typeface.BOLD)
            }
            chip.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            if (multi) {
                val close = ImageView(this).apply {
                    setImageResource(R.drawable.ic_close)
                    imageTintList = ColorStateList.valueOf(col(if (isAct) R.color.on_accent else R.color.txt3))
                    setPadding(dp(5), dp(5), dp(5), dp(5))
                    contentDescription = "탭 닫기"
                    setOnClickListener { closeTab(t.id) }
                }
                chip.addView(close, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(2) })
            }
            tabRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(24)).apply { marginEnd = dp(5) })
            if (isAct) activeChip = chip
        }
        activeChip?.let { c -> tabScroll.post { tabScroll.smoothScrollTo((c.left - dp(24)).coerceAtLeast(0), 0) } }
    }

    private fun switchTab(id: Long) {
        savePosNow(sync = true)
        val t = tabStore.select(id) ?: return
        renderTabs()
        go(t.url)
    }

    private fun addTab() {
        savePosNow(sync = true)
        val t = tabStore.add()
        renderTabs()
        go(t.url)
        urlInput.requestFocus()
    }

    private fun closeTab(id: Long) {
        val wasActive = tabStore.remove(id)
        renderTabs()
        if (wasActive) go(tabStore.active.url)
    }

    private fun onWidthChanged() {
        if (videoView != null) return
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

    private var videoView: View? = null
    @Volatile private var streamUrl: String? = null
    @Volatile private var streamKind = ""
    @Volatile private var streamHeaders: Map<String, String> = emptyMap()
    @Volatile private var drmSeen = false
    @Volatile private var lastVideoTime = 0.0
    private val reqHeaders = object : LinkedHashMap<String, Map<String, String>>(256, 0.75f, false) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Map<String, String>>?) = size > 400
    }

    /**
     * 가장 최근 영상의 주소를 기억해 전체화면 때 앱 플레이어로 재생.
     * 같은 폴더(또는 하위 폴더)의 목록은 그 영상의 화질별 목록이라 처음(마스터) 주소를 유지한다.
     */
    private fun noteStream(u: String, kind: String, headers: Map<String, String>) {
        val cur = streamUrl
        if (cur != null && kind != "file" && streamKind != "file" && u.startsWith(cur.substringBefore('?').substringBeforeLast('/') + "/")) return
        streamHeaders = headers; streamKind = kind; streamUrl = u
    }
    private var native: NativePlayer? = null

    /** 전체화면 영상을 앱 플레이어(ExoPlayer)로 이어 재생. 주소를 못 얻으면(blob 등) 웹 플레이어 그대로 */
    private fun startNative(layer: VideoLayer) {
        web.evaluateJavascript(WebScripts.VIDEO_INFO) { r ->
            if (videoLayer !== layer || native != null) return@evaluateJavascript
            val o = runCatching { JSONObject(JSONTokener(r).nextValue() as String) }.getOrNull() ?: return@evaluateJavascript
            val src = o.optString("s")
            val url = if (src.startsWith("http")) src else streamUrl ?: return@evaluateJavascript
            val headers = if (url == streamUrl) streamHeaders else mapOf("Referer" to (web.url ?: ""))
            val p = NativePlayer(this, url, headers, web.settings.userAgentString, (o.optDouble("t", 0.0) * 1000).toLong(),
                prefs.videoMaxH, prefs.videoFit) {
                appHandler.post { stopNative(resumeWeb = true) }
                Toast.makeText(this, "앱 플레이어로 재생할 수 없어 웹 플레이어로 재생해요", Toast.LENGTH_SHORT).show()
            }
            native = p
            layer.addView(p.view, 1, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            layer.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
                if (r - l != orr - ol || b - t != ob - ot) layer.post { native?.layout() }
            }
            layer.onTap = { native?.toggle() }
            layer.addQuality(prefs.videoMaxH) { h -> prefs.videoMaxH = h; native?.setMaxHeight(h) }
            web.evaluateJavascript(WebScripts.VIDEO_PAUSE, null)
        }
    }

    private fun stopNative(resumeWeb: Boolean) {
        val p = native ?: return
        native = null
        if (resumeWeb) web.evaluateJavascript(WebScripts.videoResume(p.positionSec, p.playing), null)
        videoLayer?.let { it.removeView(p.view); it.onTap = null; it.removeQuality() }
        p.release()
    }
    private var videoLayer: VideoLayer? = null

    private fun videoOrientation() = when (prefs.videoOrient) {
        0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    /** 페이지에서 가장 큰 <video>를 찾아 전체화면 요청 (User Gesture 확보용 합성 탭 전달) */
    private fun enterVideoFullscreen() {
        web.evaluateJavascript(WebScripts.VIDEO_PICK + ";window.__cvWantFs=1;") {
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
            val up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, 1f, 1f, 0)
            web.dispatchTouchEvent(down)
            web.dispatchTouchEvent(up)
            down.recycle(); up.recycle()
        }
    }

    private fun seekVideo(sec: Int) {
        native?.let { it.seekBy(sec); return }
        web.evaluateJavascript(WebScripts.videoSeek(sec), null)
    }
    private var videoCb: WebChromeClient.CustomViewCallback? = null
    private var prevOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var videoShownAt = 0L
    private var videoRetried = false
    private var videoReentering = false
    private val videoRestoreRun = Runnable {
        videoReentering = false
        videoRetried = false
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        requestedOrientation = prevOrientation
        applySystemBars(full)
    }

    /** 웹 영상 전체화면 종료: 회전 직후 반응형 사이트가 <video>를 갈아끼워 닫힌 경우 가로 유지 후 1회 재진입 */
    private fun exitVideo(fromWeb: Boolean = false): Boolean {
        if (videoView == null && !videoReentering) return false
        stopNative(resumeWeb = true)
        appHandler.removeCallbacks(videoRestoreRun)
        videoLayer?.removeAllViews()
        videoLayer?.let { (window.decorView as ViewGroup).removeView(it) }
        videoLayer = null
        videoView = null
        videoCb?.onCustomViewHidden(); videoCb = null
        val quickDrop = fromWeb && !videoRetried && SystemClock.uptimeMillis() - videoShownAt < 1500 && requestedOrientation != prevOrientation
        if (quickDrop) {
            videoRetried = true
            videoReentering = true
            appHandler.postDelayed({ if (videoReentering && videoView == null) enterVideoFullscreen() }, 180)
            appHandler.postDelayed(videoRestoreRun, 1000)
            return true
        }
        videoReentering = false
        videoRetried = false
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        requestedOrientation = prevOrientation
        applySystemBars(full)
        return true
    }

    override fun onDestroy() {
        exitVideo()
        tickRunnable?.let { track.removeCallbacks(it) }
        activeDialog?.dismiss()
        activeDialog = null
        regionEditor.close()
        pageAnim?.cancel()
        menuAnim?.cancel()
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
        native?.player?.pause()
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
        if (exitVideo()) return
        if (regionEditor.close()) return
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean = if (!prefs.volScroll) super.onKeyDown(k, e) else when (k) {
        KeyEvent.KEYCODE_VOLUME_DOWN -> { if (e.repeatCount == 0 && !regionEditor.isOpen) pageScroll(1); true }
        KeyEvent.KEYCODE_VOLUME_UP -> { if (e.repeatCount == 0 && !regionEditor.isOpen) pageScroll(-1); true }
        else -> super.onKeyDown(k, e)
    }

    private fun syncUrl(u: String?) {
        if (u.isNullOrEmpty() || u == "about:blank") return
        prefs.lastUrl = u
        prefs.addVisit(u)
        if (tabStore.updateActive(url = u)) renderTabs()
        showUrl(u)
    }

    // 웹브라우저처럼: 입력 중 이전에 방문한 최상위 주소를 추천
    private fun setupUrlSuggest() {
        val items = ArrayList<String>()
        val ad = object : BaseAdapter(), Filterable {
            // 필터링은 TextWatcher에서 직접 하므로 AutoCompleteTextView의 필터는 통과만 시킨다
            override fun getFilter() = object : Filter() {
                override fun performFiltering(c: CharSequence?) = FilterResults()
                override fun publishResults(c: CharSequence?, r: FilterResults?) {}
            }
            override fun getCount() = items.size
            override fun getItem(i: Int) = items.getOrNull(i) ?: ""
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, cv: View?, p: ViewGroup): View =
                ((cv as? TextView) ?: TextView(this@MainActivity).apply {
                    setTextColor(getColor(R.color.txt)); textSize = 14f
                    setPadding((14 * density).toInt(), (11 * density).toInt(), (14 * density).toInt(), (11 * density).toInt())
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }).also { it.text = (items.getOrNull(i) ?: "").removePrefix("https://").removePrefix("http://").removeSuffix("/") }
        }
        urlInput.setAdapter(ad)
        urlInput.setDropDownBackgroundDrawable(android.graphics.drawable.ColorDrawable(getColor(R.color.bar)))
        urlInput.setOnItemClickListener { _, _, _, _ -> go(urlInput.text.toString()) }
        urlInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                items.clear()
                if (urlInput.hasFocus()) items.addAll(prefs.suggest(s?.toString() ?: ""))
                ad.notifyDataSetChanged()
                if (items.isEmpty()) urlInput.dismissDropDown() else if (urlInput.windowToken != null) urlInput.showDropDown()
            }
        })
    }

    private var shownUrl: String? = null
    private fun showUrl(u: String?) {
        if (u.isNullOrEmpty() || u == "about:blank" || urlInput.hasFocus()) return
        if (shownUrl == u && urlInput.text.toString() == u) return
        shownUrl = u
        val sp = SpannableString(u)
        val a = u.indexOf("://").let { if (it >= 0) it + 3 else 0 }
        var b = u.indexOf('/', a); if (b < 0) b = u.length
        val dim = getColor(R.color.txt3)
        if (a > 0) sp.setSpan(ForegroundColorSpan(dim), 0, a, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (b < u.length) sp.setSpan(ForegroundColorSpan(dim), b, u.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        urlInput.setText(sp)
        findViewById<View>(R.id.urlLock).visibility = if (u.startsWith("https://")) View.VISIBLE else View.GONE
    }

    private fun go(raw: String) {
        resumeAuto = false
        urlInput.dismissDropDown()
        urlInput.clearFocus()
        var u = raw.trim(); if (u.isEmpty()) return
        val hasScheme = u.contains("://")
        val validWebScheme = u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)
        if (!hasScheme) {
            u = if (u.contains(".") && !u.contains(" ") && !u.startsWith(".") && !u.endsWith(".")) "https://$u"
            else "https://www.google.com/search?q=" + URLEncoder.encode(u, "utf-8")
        } else if (!validWebScheme || u.substringAfter("://").substringBefore('/').isBlank()) {
            u = "https://www.google.com/search?q=" + URLEncoder.encode(u, "utf-8")
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlInput.windowToken, 0)
        showUrl(u)
        web.stopLoading()
        web.loadUrl(u)
    }

    private fun applyCalm() { if (!prefs.calmMode) setMask(false) }

    private fun showLoad(p: Int) {
        val f = findViewById<View>(R.id.loadFill)
        f.pivotX = 0f; f.animate().cancel()
        if (p < 100) {
            f.alpha = 1f
            f.animate().scaleX(p / 100f).setDuration(120).start()
        } else {
            f.animate().scaleX(1f).setDuration(120).withEndAction {
                f.animate().alpha(0f).setDuration(220).withEndAction { f.scaleX = 0f }.start()
            }.start()
        }
    }

    private fun applyKeepOn() {
        if (prefs.keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---- 플로팅 버튼 ----
    private fun floatBtns(): List<View> = listOf(R.id.autoBtn, R.id.downBtn, R.id.videoBtn).map { findViewById<View>(it) }

    private fun applyBtnSize() {
        val px = (prefs.btnSize * density).toInt()
        floatBtns().forEach { v ->
            val lp = v.layoutParams
            if (lp.width != px || lp.height != px) { lp.width = px; lp.height = px; v.layoutParams = lp }
            if (v is ImageView) { val pd = (px * 0.17f).toInt(); v.setPadding(pd, pd, pd, pd) }
        }
        findViewById<View>(R.id.btnLayer).post { placeBtns() }
    }

    private fun placeBtns() {
        val layer = findViewById<View>(R.id.btnLayer)
        val w = layer.width.toFloat(); val h = layer.height.toFloat()
        if (w <= 0f) return
        val size = prefs.btnSize * density
        val startY = (h - floatBtns().size * (size + 2 * density)) / 2f
        floatBtns().forEachIndexed { i, v ->
            val (fx, fy) = prefs.getBtnPos(resources.getResourceEntryName(v.id))
            val x = if (fx >= 0f) fx * w else w - size - 40 * density
            val y = if (fy >= 0f) fy * h else startY + i * (size + 2 * density)
            v.x = x.coerceIn(0f, (w - size).coerceAtLeast(0f))
            v.y = y.coerceIn(0f, (h - size).coerceAtLeast(0f))
        }
    }

    private var editMode = false
    private var videoPicked = false  // 영상을 탭해야 ▶ 버튼 표시 (편집 모드에서는 위치 지정용으로 항상 표시)
    private fun applyEditVisual() {
        findViewById<View>(R.id.videoBtn).visibility = if (videoPicked || editMode) View.VISIBLE else View.GONE
        floatBtns().forEach { it.setBackgroundResource(if (editMode) R.drawable.bg_edit else 0) }
        findViewById<View>(R.id.editBtn).isSelected = editMode
    }

    // ---- 꾹 누름 연속 스크롤 ----
    private var holding = false
    private val holdFrame = object : Choreographer.FrameCallback {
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

    private fun startHold() {
        holding = true; applyAuto(false); pageAnim?.cancel(); setFull(true)
        holdFrame.last = 0L; holdFrame.acc = 0f; holdFrame.t0 = 0L
        applyCalm()
        Choreographer.getInstance().postFrameCallback(holdFrame)
    }

    private fun stopHold() {
        holding = false
        Choreographer.getInstance().removeFrameCallback(holdFrame)
        applyCalm()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initDraggableButtons() {
        val layer = findViewById<View>(R.id.btnLayer)
        layer.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
            if (r - l != orr - ol) placeBtns()
            else if (b - t != ob - ot) floatBtns().forEach { v -> v.y = v.y.coerceIn(0f, ((b - t) - v.height).toFloat().coerceAtLeast(0f)) }
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        floatBtns().forEach { v ->
            var offX = 0f; var offY = 0f; var downX = 0f; var downY = 0f
            var held = false; var cancelled = false
            val holdStart = Runnable { held = true; v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); startHold() }
            v.setOnTouchListener { view, e ->
                if (editMode) {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { offX = view.x - e.rawX; offY = view.y - e.rawY; view.scaleX = 1.15f; view.scaleY = 1.15f }
                        MotionEvent.ACTION_MOVE -> {
                            view.parent.requestDisallowInterceptTouchEvent(true)
                            val pw = layer.width.toFloat(); val ph = layer.height.toFloat()
                            view.x = (e.rawX + offX).coerceIn(0f, pw - view.width)
                            view.y = (e.rawY + offY).coerceIn(0f, ph - view.height)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            view.scaleX = 1f; view.scaleY = 1f
                            if (layer.width > 0 && layer.height > 0) {
                                prefs.setBtnPos(resources.getResourceEntryName(view.id), view.x / layer.width, view.y / layer.height)
                            }
                        }
                    }
                    return@setOnTouchListener true
                }
                if (view.id == R.id.downBtn) {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { held = false; cancelled = false; downX = e.rawX; downY = e.rawY; appHandler.postDelayed(holdStart, 400) }
                        MotionEvent.ACTION_MOVE -> if (!held && (abs(e.rawX - downX) > slop * 3 || abs(e.rawY - downY) > slop * 3)) {
                            cancelled = true; appHandler.removeCallbacks(holdStart)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            appHandler.removeCallbacks(holdStart)
                            if (held) { stopHold(); held = false }
                            else if (e.actionMasked == MotionEvent.ACTION_UP && !cancelled) view.performClick()
                        }
                    }
                } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                    view.performClick()
                }
                true
            }
        }
    }

    private fun resetBtnPositions() {
        prefs.clearBtnPositions()
        placeBtns()
    }

    private fun applyScale() {
        val rw = if (rootW > 0) rootW else resources.displayMetrics.widthPixels
        val m = (rw * (100 - prefs.getImgScale(expanded)) / 200f).toInt()
        val lp = web.layoutParams as ViewGroup.MarginLayoutParams
        if (lp.leftMargin != m + insetL || lp.rightMargin != m + insetR) {
            lp.leftMargin = m + insetL
            lp.rightMargin = m + insetR
            web.layoutParams = lp
        }
    }

    private fun applyBtnAlpha() { floatBtns().forEach { it.alpha = prefs.btnAlpha / 100f } }
    private fun updateTwoBtn() { twoBtn.isSelected = prefs.two }

    private fun applyTwo(v: Boolean) {
        val was = prefs.two; prefs.two = v; updateTwoBtn()
        if (was && !v) web.reload() else injectScript()
    }

    private fun injectScript() {
        snapInfo = null
        if (!prefs.two) { injectAdRules(); return }
        quietUntil = System.currentTimeMillis() + 9000
        web.evaluateJavascript(WebScripts.buildMainScript(prefs.two, prefs.rtl, prefs.gap), null)
    }

    /** 한쪽 보기에서도 이 사이트에 저장된 광고 제거 규칙이 있으면 규칙 적용 스크립트를 넣는다(없으면 아무것도 안 함) */
    private fun injectAdRules() {
        web.evaluateJavascript(WebScripts.HAS_AD_RULES) { r ->
            if (r == "true" && !prefs.two) web.evaluateJavascript(WebScripts.buildMainScript(false, prefs.rtl, prefs.gap), null)
        }
    }

    // ---- 전체화면 & 시스템 바 ----
    private var full = false
    private var fullLockUntil = 0L
    private var touching = false
    private var touchEndAt = 0L

    private fun userScrolling() = touching || System.currentTimeMillis() - touchEndAt < 1500

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && full) applySystemBars(true)
    }

    @Suppress("DEPRECATION")
    private fun setupEdgeToEdge() {
        val rootV = findViewById<View>(R.id.root)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        rootV.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int; val left: Int; val right: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = b.top; bottom = b.bottom; left = b.left; right = b.right
            } else {
                top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom
                left = insets.systemWindowInsetLeft; right = insets.systemWindowInsetRight
            }
            if (insetL != left || insetR != right) { insetL = left; insetR = right; applyScale() }
            (track.layoutParams as FrameLayout.LayoutParams).let {
                val bm = bottom + (16 * density).toInt()
                if (it.bottomMargin != bm || it.rightMargin != right) { it.bottomMargin = bm; it.rightMargin = right; track.layoutParams = it }
            }
            (nextBtn.layoutParams as FrameLayout.LayoutParams).let {
                val nb = bottom + (24 * density).toInt()
                if (it.bottomMargin != nb) { it.bottomMargin = nb; nextBtn.layoutParams = it }
            }
            findViewById<View>(R.id.noticeView).let { nv ->
                (nv.layoutParams as FrameLayout.LayoutParams).let {
                    val nb = bottom + (96 * density).toInt()
                    if (it.bottomMargin != nb) { it.bottomMargin = nb; nv.layoutParams = it }
                }
            }
            val bar = findViewById<View>(R.id.topBar)
            if (Build.VERSION.SDK_INT >= 30) {
                if (insets.isVisible(WindowInsets.Type.statusBars())) barInset = insets.getInsets(WindowInsets.Type.statusBars()).top
            } else if (!full && top > 0) barInset = top
            if (bottom > 0) navInset = bottom
            val padTop = if (barInset > 0) barInset else top
            if (bar.paddingTop != padTop || bar.paddingLeft != left || bar.paddingRight != right) {
                bar.setPadding(left, padTop, right, 0)
                if (!full && menuAnim?.isRunning != true) {
                    bar.post { if (!full && menuAnim?.isRunning != true) { val h = menuHeightPx(false).toFloat(); applyBarOffset(h, h) } }
                }
            }
            insets
        }
        rootV.requestApplyInsets()
    }

    private fun applySystemBars(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                if (hide) { it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
                else it.show(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (hide) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            } else {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
        }
    }

    private fun menuHeightPx(applyPadding: Boolean = true): Int {
        if (applyPadding) topBar.setPadding(insetL, barInset, insetR, 0)
        topBar.measure(
            View.MeasureSpec.makeMeasureSpec(sheetWidth(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return topBar.measuredHeight
    }

    private var barOffset = 0f // 0f = 완전 숨김, h = 완전 열림

    private fun applyBarOffset(offset: Float, h: Float, moveWeb: Boolean = true) {
        barOffset = offset.coerceIn(0f, h)
        topBar.translationY = barOffset - h
        topBar.alpha = (barOffset / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (moveWeb) web.translationY = barOffset
        topBar.visibility = if (barOffset <= 0.5f) View.INVISIBLE else View.VISIBLE
    }

    /** [v]: 손을 뗄 때 플링 속도(px/s). 주면 그 속도로 접고, 접힐 때 내용은 제자리(스크롤로 보정)라 튕기지 않는다 */
    private fun snapBar(hide: Boolean, h: Float, v: Float = 0f) {
        if (hide && editMode) return
        if (!hide && adBlockMode) return
        full = hide
        if (hide) urlInput.clearFocus()
        val target = if (hide) 0f else h
        menuAnim?.cancel()
        if (prefs.calmMode || abs(barOffset - target) < 1f) {
            applyBarOffset(target, h)
            applySystemBars(hide)
            return
        }
        topBar.visibility = View.VISIBLE
        var moveWeb = true
        if (hide && v > 0f && web.scrollY >= barOffset) {
            web.translationY = 0f
            web.scrollBy(0, -barOffset.roundToInt())
            moveWeb = false
        }
        menuAnim = ValueAnimator.ofFloat(barOffset, target).apply {
            val dist = abs(target - barOffset)
            if (v > 0f) {
                duration = (2000f * dist / v).toLong().coerceIn(100L, 300L) // 시작 속도 = 손가락 속도
                interpolator = DecelerateInterpolator()
            } else {
                duration = (360L * dist / h.coerceAtLeast(1f)).toLong().coerceIn(160L, 440L)
                interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            }
            addUpdateListener { applyBarOffset(it.animatedValue as Float, h, moveWeb) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true; if (!moveWeb) applyBarOffset(0f, h) }
                override fun onAnimationEnd(a: Animator) {
                    if (!cancelled) {
                        applyBarOffset(if (full) 0f else h, h)
                        applySystemBars(full)
                    }
                }
            })
            start()
        }
    }

    private fun setFull(v: Boolean) {
        if (v && editMode) return
        if (!v && adBlockMode) return
        if (full == v && abs(barOffset - (if (v) 0f else menuHeightPx(false).toFloat())) < 1f) return
        fullLockUntil = System.currentTimeMillis() + 300
        val h = menuHeightPx(applyPadding = !v).coerceAtLeast(1).toFloat()
        snapBar(hide = v, h = h)
    }

    private fun visibleH(fullState: Boolean = full): Int {
        if (fullState) return web.height
        val barH = if (!full && topBar.height > 0) topBar.height else menuHeightPx()
        return (web.height - barH - navInset).coerceAtLeast(1)
    }

    private var atBottomShown = false
    private fun atBottom() = web.contentHeight > 0 && web.scrollY > 0 &&
        web.scrollY + web.height - (if (full) 0 else navInset) >= web.contentHeight * density - 80

    // ---- 스크롤바 ----
    @SuppressLint("ClickableViewAccessibility")
    private fun initScrollBar() {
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

    private fun updateThumb() {
        val range = web.contentHeight * density - web.height
        if (range <= 0) { thumb.visibility = View.GONE; return }
        thumb.visibility = View.VISIBLE
        val avail = (track.height - thumb.height).coerceAtLeast(0)
        thumb.translationY = (web.scrollY / range).coerceIn(0f, 1f) * avail
    }

    private val saveRun = Runnable { savePosNow() }
    private var lastScrollWork = 0L
    private fun onScrolled() {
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

    private fun updateBottomState() {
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
    private var lastNextAt = 0L
    private fun goNext() {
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
    private var animTargetY = 0
    private var maskOn = false
    private var calmSeconds = 0
    private var snapInfo: SnapEngine.Parsed? = null
    private var snapInfoAt = 0L
    private var analyzeTick = 0
    private val analyzeRun = Runnable { scheduleAnalysis() }
    private val rescan = Runnable { analyzer.clear(); scheduleAnalysis() }

    private fun pageScroll(dir: Int, onDecided: ((Float, Int) -> Unit)? = null) {
        val finalFull = if (editMode) full else dir > 0
        val finalH = visibleH(finalFull)
        setFull(dir > 0)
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

    private fun setMask(on: Boolean) {
        maskOn = on
        findViewById<View>(R.id.refDot).visibility = if (on) View.VISIBLE else View.GONE
        listOf(R.id.maskTop, R.id.maskBottom).forEach {
            findViewById<View>(it).animate().alpha(if (on) 1f else 0f).setDuration(if (on) 150L else 400L).start()
        }
    }

    private val hideMask = Runnable { setMask(false) }
    private fun flowTick() {
        if (!prefs.calmMode) return
        if (!maskOn) setMask(true)
        appHandler.removeCallbacks(hideMask)
        appHandler.postDelayed(hideMask, 350)
    }

    private fun animateScroll(dist: Int, ms: Int = prefs.smoothMs) {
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

    private fun scheduleAnalysis() {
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
    private val frame = object : Choreographer.FrameCallback {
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

    private val pageAutoRun = object : Runnable {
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

    private fun applyAuto(v: Boolean) {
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
    private var curKey: String? = null
    private var saving = false
    private var lastTitle = ""
    private var titleStable = 0
    private var titleFresh = true

    private val hideNotice = Runnable {
        val v = findViewById<View>(R.id.noticeView)
        if (prefs.calmMode) v.visibility = View.GONE
        else v.animate().alpha(0f).translationY(12 * density).setDuration(180).withEndAction { v.visibility = View.GONE }.start()
    }

    private fun showNotice(title: String, sub: String? = null, action: String? = null, onAction: (() -> Unit)? = null) {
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

    private fun showSeriesNotice(key: String, seriesList: List<ViewerStore.Series>) {
        if (curKey != key) return
        val here = ViewerStore.cleanUrl(web.url) ?: return
        val sr = seriesList.firstOrNull { ViewerStore.baseOf(it).isNotEmpty() && ViewerStore.baseOf(it) == here } ?: return
        val lastUrl = sr.url
        showNotice(
            sr.name,
            "${sr.last}화까지 봄" + if (sr.max > sr.last) " · 최대 ${sr.max}화" else "",
            if (lastUrl.isNotEmpty() && ViewerStore.cleanUrl(lastUrl) != here) "이어보기" else null
        ) { go(lastUrl) }
    }

    private fun checkTitle() {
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

    private fun savePosNow(sync: Boolean = false) {
        val k = curKey ?: return
        if (!saving || web.scrollY <= 0) return
        val y = web.scrollY
        val h = (web.contentHeight * density).coerceAtLeast(1f)
        store.savePos(ViewerStore.Pos(k, y, y / h, expanded, prefs.two, prefs.getImgScale(expanded)), sync)
    }

    // ---- 시트 열기 ----
    private fun sheetWidth() = if (rootW > 0) rootW else resources.displayMetrics.widthPixels
    private fun rootHeight() = findViewById<View>(R.id.root).height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

    private fun openHistory() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showHistory(this, store, appHandler, sheetWidth(), rootHeight()) { go(it) }
    }

    private fun openBookmarks() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showBookmarks(this, store, appHandler, sheetWidth(), rootHeight(), { web.url }, { web.title }) { go(it) }
    }

    private fun openSettings() {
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
                    regionEditor.show(findViewById(R.id.root), web, insetL, insetR, if (full) 0 else navInset)
                },
                onBtnSizeChanged = { applyBtnSize() },
                onBtnAlphaChanged = { applyBtnAlpha() },
                onResetBtns = { resetBtnPositions() },
                onVideoOrientChanged = { if (videoView != null) requestedOrientation = videoOrientation() },
                onOpenAdBlocker = {
                    appHandler.postDelayed({
                        web.evaluateJavascript(WebScripts.buildMainScript(prefs.two, prefs.rtl, prefs.gap), null)
                        setFull(true)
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
