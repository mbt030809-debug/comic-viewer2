package com.example.comicviewer.browser

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import com.example.comicviewer.data.AdHosts
import com.example.comicviewer.domain.BandAnalyzer
import com.example.comicviewer.domain.BypassProxy
import com.example.comicviewer.domain.NavGuard
import com.example.comicviewer.domain.WebScripts
import com.example.comicviewer.video.StreamCatcher
import com.example.comicviewer.video.VideoScripts
import java.util.WeakHashMap

/**
 * [browser] 웹뷰 자체: 설정, 앱↔페이지 연결(__cvBridge), 페이지 이벤트(시작·끝·오류)를 각 기능에 전달,
 * 차단 사이트 우회 학습, 두쪽 보기·광고 제거 스크립트 주입, 주소 기록.
 */
class Browser(private val a: MainActivity) {
    private var lastNavUrl: String? = null

    private val bypassReload = Runnable {
        val u = lastNavUrl
        if (a.web.url?.contains("warning.or.kr") == true && u != null) load(a.web, u) else a.web.reload()
    }

    private val BLOCK_ERRORS = intArrayOf(
        WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
    ) // 시간 초과는 느린 서버·약한 신호에서도 나서 차단 신호로 보지 않음

    /** 인터넷이 실제로 되는 상태인지(오프라인·인증 전 와이파이에서 난 오류를 차단으로 학습하지 않게) */
    private fun online(): Boolean {
        val cm = a.getSystemService(ConnectivityManager::class.java) ?: return false
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * 차단으로 보이는 오류면 우회 목록에 넣는다(호스트당 1회). 우회 적용 뒤
     * - 본문 페이지([reload])면 페이지를 다시 불러오고
     * - 그림 등 하위 요소면 페이지는 그대로 두고 그 서버의 못 받은 그림만 다시 받는다(읽던 페이지가 새로 로딩되지 않게)
     * 광고 서버는 이미 앱이 막으므로 배우지 않는다.
     */
    private fun learnBlocked(w: WebView, host: String?, mainFrame: Boolean, reload: Boolean = mainFrame): Boolean {
        if (!online() || AdHosts.isAd(host)) return false
        val dom = BypassProxy.domainOf(host ?: return false) ?: return false
        val added = BypassProxy.learn(host) {
            a.runOnUiThread {
                if (!reload) w.evaluateJavascript(WebScripts.retryImages(dom), null)
                else if (w === a.web) { a.pageHandler.removeCallbacks(bypassReload); a.pageHandler.postDelayed(bypassReload, 300) }
                else w.reload()
            }
        }
        if (added && mainFrame && w === a.web) Toast.makeText(a, "차단 사이트로 확인돼 우회해서 다시 불러와요", Toast.LENGTH_SHORT).show()
        return added
    }

    private var lastVisit: String? = null

    /** 사용자가 누르지 않고 페이지가 시작한 이동이 진행 중인 웹 화면. 이 이동에서 이어진 서버 이동(redirect)만 다른 사이트인지 검사한다 */
    private val pageNav = WeakHashMap<WebView, Boolean>()

    /** 웹 화면마다 마지막으로 누른 시각(넘김·길게 누르기 제외) */
    private val tapAt = WeakHashMap<WebView, Long>()
    fun tapped(w: WebView) { tapAt[w] = SystemClock.uptimeMillis() }

    /** 앱(주소창 등)이 시작하는 이동. 여기서 이어진 서버 이동은 막지 않는다 */
    fun load(w: WebView, u: String) {
        pageNav.remove(w)
        a.webs.onLoad(w)
        w.loadUrl(u)
    }

    var adBlockMode = false

    /** 광고 숨김·차단 규칙을 문서 시작 시점에 적용하는 스크립트(한 번만 만든다) */
    private val adStart by lazy { WebScripts.adStartScript(AdHosts.CSS) }

    /** 문서 시작 스크립트를 지원하는 기기인지. 지원하면 [adStart]는 문서마다 저절로 실행되므로 따로 보내지 않는다 */
    private val docStart by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }

    /**
     * 웹 화면 하나를 설정한다. 탭마다 따로 부르며, 콜백은 자기 탭([tabId])에만 쓰고
     * 화면에 보이는 웹([MainActivity.web])일 때만 주소창·읽기·영상 등 화면 기능을 건드린다.
     */
    @androidx.annotation.OptIn(markerClass = [WebSettingsCompat.ExperimentalBackForwardCache::class])
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun setupWebView(w: WebView, tabId: Long, catcher: StreamCatcher) {
        var earlyAdInjected = false
        var pageHost: String? = null // 지금 열려 있는 페이지의 호스트
        var pageAuthority: String? = null // 지금 열려 있는 페이지의 호스트:포트(페이지의 location.host와 같은 형식)
        var waitingRules: Triple<String, String, Long>? = null // 페이지가 바뀐 것보다 먼저 온 규칙(호스트, 목록, 받은 시각)
        val noticed = HashSet<String>() // 이 페이지에서 막았다고 알린 호스트(광고가 되풀이해도 한 번만 알림)
        fun shown() = w === a.web // 지금 화면에 보이는 탭인지(가려진 탭은 자기 탭 기록만 고치고 화면 기능은 건드리지 않음)
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            offscreenPreRaster = true                  // 화면 밖도 미리 그려 빠른 스크롤 시 빈 화면 줄임
            mediaPlaybackRequiresUserGesture = false   // 영상 play()가 탭 없이 바로 시작
        }
        if (Build.VERSION.SDK_INT >= 26) w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        if (docStart) {
            // 뒤로·앞으로 가면 떠난 페이지를 메모리에서 그대로 되살린다(다시 받지 않음). 되살아난 것은 RESTORED가 알린다
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
                WebSettingsCompat.setBackForwardCacheEnabled(w.settings, true)
                WebViewCompat.addDocumentStartJavaScript(w, WebScripts.RESTORED, setOf("*"))
            }
            WebViewCompat.addDocumentStartJavaScript(w, VideoScripts.MEDIA_HOOK, setOf("*")) // 모든 프레임, 페이지 스크립트보다 먼저
            WebViewCompat.addDocumentStartJavaScript(w, VideoScripts.FOCUS_STILL, setOf("*")) // 저절로 가져간 초점으로 화면이 내려가지 않게
            WebViewCompat.addDocumentStartJavaScript(w, adStart, setOf("*"))              // 광고: 첫 그리기 전에 숨김·차단
        }
        /** 새 페이지를 보기 시작할 때 영상·읽기 상태를 비운다 */
        fun beginPage(u: String) {
            noticed.clear()
            catcher.reset(u)
            syncUrl(u, tabId, shown())
            if (!shown()) return
            a.video.exit()
            resetPageState()
            a.history.curKey = null
            a.history.saving = false
            a.history.titleStable = 0
            a.history.titleFresh = false
        }
        /** 페이지를 다 불러온 뒤(또는 메모리에서 되살린 뒤) 화면 기능을 잇는다 */
        fun pageReady(v: WebView, u: String) {
            syncUrl(u, tabId, shown())
            if (a.tabStore.update(tabId, title = v.title)) a.tabs.render()
            injectScript(v)
            v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
            v.evaluateJavascript(WebScripts.IMG_FAST, null)
            v.evaluateJavascript(VideoScripts.VIDEO_PICK, null)
            v.evaluateJavascript(VideoScripts.VIDEO_PRELOAD, null)
            v.evaluateJavascript(WebScripts.NEXT_PREP, null)
            if (!shown()) return
            a.history.titleFresh = true
            a.pageHandler.postDelayed({ a.history.checkTitle() }, 300)
            if (a.reader.auto && a.prefs.autoPageMode) {
                a.pageHandler.removeCallbacks(a.reader.pageAutoRun)
                a.pageHandler.postDelayed(a.reader.pageAutoRun, 1500)
            }
        }
        /** 메모리에서 되살아난 페이지: 페이지 시작·끝 알림이 안 올 수 있어 여기서 잇는다. 알림이 주소 변경보다 먼저 오면 잠깐 기다림 */
        fun restored(u: String, tries: Int) {
            if (w.url != u) { if (tries < 10) w.postDelayed({ restored(u, tries + 1) }, 50); return }
            beginPage(u)
            catcher.restore(u)
            if (shown()) { lastNavUrl = u; a.urlBar.showLoad(100) }
            w.evaluateJavascript(VideoScripts.TAB_SHOW, null) // 떠날 때 멈춰 잡아 둔 영상이 있으면 풀기
            // 떠난 사이 두쪽 보기를 껐으면 그 페이지는 아직 두쪽이므로 새로 불러온다
            w.evaluateJavascript("!!(window.__cvOpts&&window.__cvOpts.two)") { r ->
                if (w.url == u) { if (r == "true" && !a.prefs.two) w.reload() else pageReady(w, u) }
            }
        }
        w.addJavascriptInterface(object {
            @JavascriptInterface
            fun pageRestored(url: String) { a.runOnUiThread { restored(url, 0) } }
            @JavascriptInterface
            fun syncUrls(host: String, urlsJson: String) {
                // 지금 페이지의 호스트일 때만 받는다(다른 사이트의 차단 목록을 바꾸지 못하게). 문서 시작 때 부르므로
                // 페이지가 바뀐 알림(doUpdateVisitedHistory)보다 먼저 올 수 있다: 하나만 맡아 뒀다가 그때 호스트가 맞으면 적용
                a.runOnUiThread {
                    if (host.equals(pageAuthority, ignoreCase = true)) { waitingRules = null; a.adStore.syncHost(host, urlsJson) }
                    else waitingRules = Triple(host, urlsJson, SystemClock.uptimeMillis())
                }
            }
            /** 영상 주소 수집기(MEDIA_HOOK) 알림: kind = hls / dash / file / drm */
            @JavascriptInterface
            fun mediaFound(url: String, kind: String, frame: String) {
                catcher.onFound(url, kind, frame)
                if (kind != "drm" && shown() && a.prefs.videoApp) StreamCatcher.warm(url)
            }
            @JavascriptInterface
            fun videoTime(t: Double) { catcher.lastTime = t; catcher.lastTimeAt = SystemClock.uptimeMillis() }
            @JavascriptInterface
            fun videoPos(t: Double, dur: Double) { if (shown()) a.runOnUiThread { a.video.onWebPos(t, dur) } }
            /** 전체화면이 된 프레임이 알린 영상 세션(대상 영상의 주소·위치·목록·길이) */
            @JavascriptInterface
            fun videoSession(json: String) { if (shown()) a.runOnUiThread { a.video.onSession(json) } }
            @JavascriptInterface
            fun videoHold(json: String) { if (shown()) a.runOnUiThread { a.video.onHold(json) } }
            /** 꾹 눌러 열기 경과: swap / gone / reject (정해진 값만, 문구는 앱이 정함) */
            @JavascriptInterface
            fun videoHoldNote(code: String) { if (shown()) a.runOnUiThread { a.video.onHoldNote(code) } }
            @JavascriptInterface
            fun setAdMode(on: Boolean) {
                if (shown()) a.runOnUiThread {
                    adBlockMode = on
                    if (on) a.bars.showFull(true) else a.bars.showFull(false)
                }
            }
        }, "__cvBridge")
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        BandAnalyzer.userAgent = w.settings.userAgentString
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) {
                if (shown()) a.urlBar.showLoad(p)
                if (p >= 20 && !earlyAdInjected) {
                    earlyAdInjected = true
                    if (!docStart) v.evaluateJavascript(adStart, null)
                    v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
                }
            }
            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                if (shown()) a.video.show(view, cb) else cb.onCustomViewHidden()
            }
            override fun onHideCustomView() { if (shown()) a.video.exit(fromWeb = true) }
            override fun onReceivedTitle(v: WebView, t: String?) {
                if (shown()) a.history.titleFresh = true
                if (a.tabStore.update(tabId, title = t)) a.tabs.render()
            }
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                // 내장 광고 서버 목록 + 이 사이트에서 지운 광고 주소: 보내지 않고 종류에 맞는 빈 응답·대역 스크립트
                // (빈 204는 광고·분석 스크립트를 기다리는 사이트의 이동 코드를 멈추게 함)
                if (!r.isForMainFrame && (AdHosts.isAd(r.url?.host) || a.adStore.isBlocked(r.url?.toString()))) {
                    return AdHosts.stub(r)
                }
                // 요청 헤더(Referer·Origin·토큰 등)를 기억해 두고 앱 플레이어가 같은 헤더로 받게 한다
                catcher.onRequest(r.url.toString(), r.url?.path, r.requestHeaders)
                return null
            }
            override fun onPageCommitVisible(v: WebView, u: String) {
                earlyAdInjected = true
                if (!docStart) v.evaluateJavascript(adStart, null)
                v.evaluateJavascript(VideoScripts.AUTOPLAY_MUTE, null)
                v.evaluateJavascript(WebScripts.IMG_FAST, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PICK, null)
                v.evaluateJavascript(VideoScripts.VIDEO_PRELOAD, null)
                if (!a.prefs.two) injectAdRules(v)
            }
            override fun onPageStarted(v: WebView, u: String, f: Bitmap?) {
                earlyAdInjected = false
                beginPage(u)
                if (!shown()) return
                if (Uri.parse(u).host?.endsWith("warning.or.kr") == true) learnBlocked(w, lastNavUrl?.let { Uri.parse(it).host }, true)
                else lastNavUrl = u
                a.pageHandler.postDelayed({ if (w.progress < 100) a.urlBar.showLoad(100) }, 15000)
                for (i in 1..8) a.pageHandler.postDelayed({ a.history.checkTitle() }, 1000L * i)
            }
            override fun doUpdateVisitedHistory(v: WebView, u: String, isReload: Boolean) {
                val page = Uri.parse(u)
                pageHost = page.host
                pageAuthority = page.encodedAuthority?.substringAfterLast('@')
                waitingRules?.let { (host, urlsJson, at) ->
                    if (host.equals(pageAuthority, ignoreCase = true) && SystemClock.uptimeMillis() - at < 10_000) a.adStore.syncHost(host, urlsJson)
                }
                waitingRules = null
                pageNav.remove(v)
                syncUrl(u, tabId, shown())
            }
            override fun onPageFinished(v: WebView, u: String) = pageReady(v, u)
            /** 렌더러가 죽음(API 26+). true를 돌려주지 않으면 앱까지 함께 종료된다 */
            @TargetApi(26)
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                a.webs.onRendererGone(tabId, v)
                return true
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (e.errorCode in BLOCK_ERRORS && learnBlocked(w, r.url.host, r.isForMainFrame)) return
                if (r.isForMainFrame && shown()) Toast.makeText(a, "로드 실패 · ${e.description}", Toast.LENGTH_SHORT).show()
            }
            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                // 통신사 DNS 변조로 다른 서버 인증서가 온 경우. 본문 주소의 서버면 다시 불러오고, 하위 요소면 그림만 다시 받음
                val sh = Uri.parse(e.url).host
                val main = sh != null && (sh == Uri.parse(v.url ?: "").host || sh == Uri.parse(lastNavUrl ?: "").host)
                learnBlocked(w, sh, false, reload = main)
                h.cancel()
            }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val s = r.url.scheme
                if (s != "http" && s != "https") return true
                if (!r.isForMainFrame) return false
                if (r.isRedirect && pageNav[v] != true) return false // 주소창·뒤로 가기·누른 이동에서 이어진 서버 이동
                // 사용자가 누른 이동·팝업은 허용. 표시를 지워 여기서 이어진 서버 이동도 막지 않게 한다
                if (r.hasGesture()) { pageNav.remove(v); return false }
                if (a.prefs.blockRedirect && NavGuard.shouldBlock(pageHost, r.url.host)) {
                    if (NavGuard.fromTap(tapAt[v], SystemClock.uptimeMillis())) { pageNav.remove(v); return false }
                    if (shown() && noticed.add(r.url.host ?: "")) noticeBlocked(v, r.url)
                    return true
                }
                pageNav[v] = true
                return false
            }
        }
        a.bars.attachDrag(w)
        w.setOnScrollChangeListener { _, _, _, _, _ -> if (shown()) a.reader.onScrolled() }
    }

    /** 막은 이동을 알리고 [열기]로 열 수 있게 한다. 다른 알림(이어보기)이 떠 있으면 그것이 사라진 뒤에 알린다 */
    private fun noticeBlocked(w: WebView, url: Uri) {
        if (w !== a.web || a.video.isShowing) return
        if (a.history.noticeShown) { a.pageHandler.postDelayed({ noticeBlocked(w, url) }, 1000); return }
        a.history.showNotice("다른 사이트로 이동을 막았어요", url.host, "열기", R.drawable.ic_go) {
            if (w === a.web) { tapped(w); load(w, url.toString()) }
        }
    }

    /** 페이지가 바뀌거나 다른 탭으로 넘어갈 때 읽기·영상 버튼 상태를 비운다 */
    fun resetPageState() {
        adBlockMode = false
        a.pageHandler.removeCallbacksAndMessages(null)
        a.reader.snapInfo = null
        a.analyzer.cancelPending()
        a.reader.pageAnim?.cancel()
        a.reader.stopHold()
    }

    /** 주소를 그 탭에만 기록. 보이는 탭이면 주소창·방문 기록도 갱신 */
    fun syncUrl(u: String?, tabId: Long = a.tabStore.activeId, shown: Boolean = true) {
        if (u.isNullOrEmpty() || u == "about:blank") return
        if (a.tabStore.update(tabId, url = u)) a.tabs.render()
        if (!shown) return
        a.urlBar.showUrl(u)
        if (u == lastVisit) return // 한 번 이동에 시작·기록·끝 세 번 불림: 같은 주소면 저장·방문 횟수를 다시 하지 않음
        lastVisit = u
        a.prefs.lastUrl = u
        a.prefs.addVisit(u)
    }

    fun applyTwo(v: Boolean) {
        val was = a.prefs.two; a.prefs.two = v; a.updateTwoBtn()
        if (was && !v) a.web.reload() else injectScript()
    }

    fun injectScript(w: WebView = a.web) {
        if (w === a.web) a.reader.snapInfo = null
        if (!a.prefs.two) { injectAdRules(w); return }
        if (w === a.web) a.reader.quietUntil = System.currentTimeMillis() + 9000
        w.evaluateJavascript(WebScripts.buildMainScript(a.prefs.two, a.prefs.rtl, a.prefs.gap), null)
    }

    /** 한쪽 보기에서도 이 사이트에 저장된 광고 제거 규칙이 있으면 규칙 적용 스크립트를 넣는다(없으면 아무것도 안 함) */
    fun injectAdRules(w: WebView = a.web) {
        w.evaluateJavascript(WebScripts.HAS_AD_RULES) { r ->
            if (r == "true" && !a.prefs.two) w.evaluateJavascript(WebScripts.buildMainScript(false, a.prefs.rtl, a.prefs.gap), null)
        }
    }
}
