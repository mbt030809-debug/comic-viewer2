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
import com.example.comicviewer.browser.Browser
import com.example.comicviewer.browser.TabWebs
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
    private lateinit var updater: UpdateManager
    private lateinit var regionEditor: RegionEditor
    internal val analyzer = BandAnalyzer()
    internal val buttons = FloatButtons(this)
    internal val bars = Bars(this)
    internal val urlBar = UrlBar(this)
    internal val tabs = TabBar(this)
    internal val reader = Scroller(this)
    internal val history = ReadHistory(this)
    internal val browser = Browser(this)
    internal val webs = TabWebs(this)

    internal lateinit var web: WebView
    internal lateinit var autoBtn: Button
    private lateinit var twoBtn: View
    internal lateinit var nextBtn: View
    internal lateinit var track: View
    internal lateinit var thumb: View

    internal val pageHandler = Handler(Looper.getMainLooper()) // 페이지 이동 시 일괄 취소되는 작업
    internal val appHandler = Handler(Looper.getMainLooper())  // 앱 전역 타이머 (onDestroy에서 일괄 취소)

    internal val density get() = resources.displayMetrics.density
    private var rootW = 0
    internal val expanded get() = (if (rootW > 0) rootW / density else resources.configuration.screenWidthDp.toFloat()) >= 600f

    private var activeDialog: Dialog? = null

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
        video = VideoController(this, { web }, prefs, { catcher }) { on -> bars.applySystemBars(if (on) true else bars.full) }
        urlBar.init()
        bars.init()
        autoBtn = findViewById(R.id.autoBtn)
        twoBtn = findViewById(R.id.twoBtn)
        nextBtn = findViewById(R.id.nextBtn)

        applyKeepOn()
        reader.initScrollBar()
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
        webs.attachFirst(initialTab.id)
        urlBar.go(initialTab.url)
    }

    private fun setupToolbarButtons() {
        findViewById<View>(R.id.backBtn).setOnClickListener { if (web.canGoBack()) web.goBack() }
        twoBtn.setOnClickListener { browser.applyTwo(!prefs.two) }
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

    private fun onWidthChanged() {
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
        browser.injectScript()
    }

    internal var catcher = StreamCatcher()  // 보이는 탭의 것(탭마다 따로, [TabWebs]가 바꿈)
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
        webs.destroyAll()
        web.destroy()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        webs.onTrimMemory(level)
    }

    override fun onPause() {
        reader.calmSeconds = 0
        browser.syncUrl(web.url)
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
        webs.onResume()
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

    private fun applyKeepOn() {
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && bars.full) bars.applySystemBars(true)
    }


    // ---- 시트 열기 ----
    internal fun sheetWidth() = if (rootW > 0) rootW else resources.displayMetrics.widthPixels
    private fun rootHeight() = findViewById<View>(R.id.root).height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels

    private fun openHistory() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showHistory(this, store, appHandler, sheetWidth(), rootHeight()) { urlBar.go(it) }
    }

    private fun openBookmarks() {
        activeDialog?.dismiss()
        activeDialog = Sheets.showBookmarks(this, store, appHandler, sheetWidth(), rootHeight(), { web.url }, { web.title }) { urlBar.go(it) }
    }

    private fun openSettings() {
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
                        bars.showFull(true)
                        web.evaluateJavascript("window.__cvEx&&window.__cvEx(true)", null)
                    }, 400)
                },
                onDismiss = { needReload, needInject ->
                    updateTwoBtn()
                    if (needReload) web.reload() else if (needInject) browser.injectScript()
                }
            )
        )
    }
}
