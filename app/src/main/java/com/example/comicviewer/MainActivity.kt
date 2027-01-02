package com.example.comicviewer

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import com.example.comicviewer.video.StreamCatcher
import com.example.comicviewer.video.VideoController
import kotlin.concurrent.thread
import android.webkit.WebView
import android.widget.Button
import com.example.comicviewer.browser.Browser
import com.example.comicviewer.browser.TabWebs
import com.example.comicviewer.chrome.Bars
import com.example.comicviewer.chrome.PortraitLock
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
import com.example.comicviewer.domain.UpdateManager
import com.example.comicviewer.domain.WebScripts
import com.example.comicviewer.ui.RegionEditor
import com.example.comicviewer.ui.Sheets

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
        prefs = AppPrefs(this) // 화면(웹뷰)을 만드는 동안 설정 파일을 함께 읽게 먼저 연다
        portrait.apply() // 화면을 만들기 전에 정해 켤 때 가로로 떴다가 도는 일이 없게
        setContentView(R.layout.activity_main)
        bars.setupEdgeToEdge()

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
        video = VideoController(this, { web }, prefs, { catcher }) { on ->
            bars.applySystemBars(if (on) true else bars.full)
            if (!on) portrait.apply()
        }
        urlBar.init()
        bars.init()
        autoBtn = findViewById(R.id.autoBtn)
        twoBtn = findViewById(R.id.twoBtn)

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
        // 공유 주소는 처음 만들 때만 연다. 화면이 다시 만들어지거나 최근 앱에서 돌아온 때의 인텐트는 이미 연 것
        val fresh = b == null && (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        val shared = if (fresh) sharedUrl(intent) else null
        val initialTab = if (shared != null) tabStore.add(shared) else tabStore.ensureInitial(prefs.lastUrl ?: "https://www.google.com")
        tabs.render()
        webs.attachFirst(initialTab.id)
        urlBar.go(initialTab.url)
    }

    /** 이미 떠 있는 화면으로 온 공유·링크: 새 탭으로 연다 */
    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        val shared = sharedUrl(i) ?: return // 아이콘으로 다시 연 때 등
        activeDialog?.dismiss()
        activeDialog = null
        closeRegionEditor()
        val t = tabStore.add(shared)
        tabs.render()
        webs.show(t.id)
    }

    /** 링크 주소, 또는 공유 글에 든 첫 http(s) 주소(없으면 글 그대로: 주소창 규칙에 따라 검색) */
    private fun sharedUrl(i: Intent?): String? {
        i?.dataString?.let { if (it.isNotBlank()) return it }
        val text = i?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return null
        var u = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE).find(text)?.value ?: return text
        // 문장 부호와 짝 없는 닫는 괄호는 주소가 아니라 글의 일부
        while (u.last() in ".,;:!?'”’」』…" || (u.last() == ')' && u.count { it == ')' } > u.count { it == '(' })) u = u.dropLast(1)
        return u
    }

    internal fun closeRegionEditor() = regionEditor.close()

    private fun setupToolbarButtons() {
        findViewById<View>(R.id.backBtn).setOnClickListener { if (web.canGoBack()) web.goBack() }
        twoBtn.setOnClickListener { browser.applyTwo(!prefs.two) }
        findViewById<View>(R.id.bookmarkBtn).setOnClickListener { openBookmarks() }
        findViewById<View>(R.id.historyBtn).setOnClickListener { openHistory() }
        findViewById<View>(R.id.editBtn).setOnClickListener { buttons.editMode = !buttons.editMode; buttons.applyEditVisual() }
        findViewById<View>(R.id.settingsBtn).setOnClickListener { openSettings() }
        autoBtn.setOnClickListener { reader.applyAuto(!reader.auto) }
        findViewById<View>(R.id.downBtn).setOnClickListener { reader.manualPage(1) }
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
    private val portrait by lazy { PortraitLock(this, { prefs.portraitLock }) { ::video.isInitialized && video.holdsOrientation } }
    internal var foreground = false; private set // onResume ~ onPause

    override fun onDestroy() {
        video.exit()
        reader.stopTick()
        activeDialog?.dismiss()
        activeDialog = null
        regionEditor.close()
        reader.pageAnim?.cancel()
        bars.menuAnim?.cancel()
        updater.unregister()
        analyzer.shutdown()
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
        foreground = false
        reader.stopTick()
        reader.calmSeconds = 0
        browser.syncUrl(web.url)
        reader.touching = false
        reader.applyAuto(false)
        reader.stopHold()
        video.pause()
        history.flushPos()
        web.onPause()
        thread(name = "cookie-flush") { runCatching { CookieManager.getInstance().flush() } } // 저장이 끝날 때까지 막으므로 뒤에서
        portrait.stop()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        portrait.start()
        video.resume()
        web.onResume()
        webs.onResume()
        reader.startTick()
    }

    @Deprecated("")
    override fun onBackPressed() {
        if (video.exit()) return
        if (regionEditor.close()) return
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    // 영상 전체화면에서는 음량 버튼을 시스템에 넘긴다(소리 조절)
    override fun onKeyDown(k: Int, e: KeyEvent): Boolean = if (!prefs.volScroll || video.isShowing) super.onKeyDown(k, e) else when (k) {
        KeyEvent.KEYCODE_VOLUME_DOWN -> { if (e.repeatCount == 0 && !regionEditor.isOpen) reader.manualPage(1); true }
        KeyEvent.KEYCODE_VOLUME_UP -> { if (e.repeatCount == 0 && !regionEditor.isOpen) reader.manualPage(-1); true }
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
                onAutoModeChanged = { reader.restartAuto() },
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
                    portrait.apply()
                    if (needReload) web.reload() else if (needInject) browser.injectScript()
                }
            )
        )
    }
}
