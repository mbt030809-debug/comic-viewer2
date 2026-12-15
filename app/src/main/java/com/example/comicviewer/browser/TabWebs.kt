package com.example.comicviewer.browser

import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import com.example.comicviewer.MainActivity
import com.example.comicviewer.video.StreamCatcher
import com.example.comicviewer.video.VideoScripts

/**
 * [browser] 탭마다 웹 화면을 따로 둔다(일반 브라우저처럼 탭을 바꿔도 새로 불러오지 않음).
 * - 가려진 탭은 영상·소리를 멈추고 쉬게 한다
 * - 오래([IDLE_MS]) 안 본 탭, 살아 있는 탭이 [MAX_LIVE]개를 넘을 때 가장 오래 안 본 탭,
 *   메모리가 모자랄 때 가려진 탭 전부를 내려놓는다. 내려놓은 탭은 다시 볼 때 뒤로가기 기록째 새로 연다
 * - 각 웹 화면의 콜백은 자기 탭에만 쓴다([Browser.setupWebView])
 */
class TabWebs(private val a: MainActivity) {
    companion object {
        const val MAX_LIVE = 4
        const val IDLE_MS = 30 * 60 * 1000L
        private const val CHECK_MS = 5 * 60 * 1000L
    }

    private class Live(val web: WebView, val catcher: StreamCatcher) {
        var usedAt = SystemClock.elapsedRealtime()
        var key: String? = null        // 읽던 회차(이어보기 기록용)
        var saving = false
    }

    private val live = HashMap<Long, Live>()
    private val saved = HashMap<Long, Bundle>()
    private val check = object : Runnable {
        override fun run() { trim(); a.appHandler.postDelayed(this, CHECK_MS) }
    }

    /** 레이아웃에 있는 첫 웹 화면을 처음 탭에 붙인다 */
    fun attachFirst(tabId: Long) {
        live[tabId] = Live(a.web, a.catcher)
        a.browser.setupWebView(a.web, tabId, a.catcher)
        a.appHandler.postDelayed(check, CHECK_MS)
    }

    /** 탭 전환. 살아 있는 탭은 그대로 보여 주고, 처음이거나 내려놓은 탭만 불러온다 */
    fun show(tabId: Long) {
        val t = a.tabStore.tabs.firstOrNull { it.id == tabId } ?: return
        val old = a.web
        val target = live[tabId]
        if (target?.web === old) return
        a.video.exit()
        a.history.savePosNow(sync = true)
        a.reader.applyAuto(false)
        a.reader.resumeAuto = false
        live.values.firstOrNull { it.web === old }?.let { l ->
            l.key = a.history.curKey; l.saving = a.history.saving
            l.usedAt = SystemClock.elapsedRealtime()
            old.evaluateJavascript(VideoScripts.TAB_HIDE, null)
            old.onPause()
            old.settings.offscreenPreRaster = false // 가려진 탭이 계속 미리 그리며 보이는 탭과 GPU·메모리를 다투지 않게
            old.visibility = View.GONE
        }
        val l = target ?: create(tabId, old)
        l.usedAt = SystemClock.elapsedRealtime()
        a.web = l.web
        a.catcher = l.catcher
        a.browser.resetPageState()
        a.history.curKey = l.key
        a.history.saving = l.saving
        a.history.titleStable = 0
        l.web.translationY = old.translationY
        l.web.settings.offscreenPreRaster = true
        l.web.visibility = View.VISIBLE
        l.web.onResume()
        a.applyScale()
        if (target != null) {
            l.web.evaluateJavascript(VideoScripts.TAB_SHOW, null)
            a.history.titleFresh = true
            a.browser.syncUrl(l.web.url)
            a.urlBar.showLoad(l.web.progress)
            a.reader.onScrolled()
        } else {
            val st = saved.remove(tabId)
            if (st == null || l.web.restoreState(st) == null) a.urlBar.go(t.url)
            else a.browser.syncUrl(t.url)
        }
        trim()
    }

    /** 탭 닫기: 그 탭의 웹 화면을 없앤다(보이는 탭이면 먼저 다른 탭을 보여 줄 것) */
    fun close(tabId: Long) {
        saved.remove(tabId)
        val l = live[tabId] ?: return
        if (l.web === a.web) return
        live.remove(tabId)
        destroy(l.web)
    }

    /** 앱이 다시 보일 때: 오래 안 본 탭 정리 */
    fun onResume() = trim()

    /**
     * 메모리가 모자랄 때: 조금 모자라면(앱을 잠깐 내려놓은 때 포함) 가장 최근에 본 가려진 탭 하나는 남기고,
     * 아주 모자랄 때만 가려진 탭을 모두 내려놓는다(앱이 뒤로 가기만 한 때는 그대로 둠)
     */
    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        val all = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        @Suppress("DEPRECATION")
        val some = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
        if (!all && !some) return
        live.entries.filter { it.value.web !== a.web }.sortedByDescending { it.value.usedAt }
            .map { it.key }.drop(if (all) 0 else 1).forEach { drop(it) }
    }

    fun destroyAll() {
        a.appHandler.removeCallbacks(check)
        live.values.forEach { if (it.web !== a.web) destroy(it.web) }
        live.clear()
    }

    private fun create(tabId: Long, like: WebView): Live {
        val w = WebView(a)
        val parent = like.parent as ViewGroup
        parent.addView(w, parent.indexOfChild(like), FrameLayout.LayoutParams(like.layoutParams as FrameLayout.LayoutParams))
        val c = StreamCatcher()
        a.browser.setupWebView(w, tabId, c)
        return Live(w, c).also { live[tabId] = it }
    }

    /** 오래 안 본 탭과, 개수를 넘는 가장 오래 안 본 탭을 내려놓는다(보이는 탭은 제외) */
    private fun trim() {
        val now = SystemClock.elapsedRealtime()
        var extra = live.size - MAX_LIVE
        live.entries.filter { it.value.web !== a.web }.sortedBy { it.value.usedAt }.forEach { (id, l) ->
            if (extra > 0 || now - l.usedAt > IDLE_MS) { drop(id); extra-- }
        }
    }

    private fun drop(tabId: Long) {
        val l = live.remove(tabId) ?: return
        val b = Bundle()
        if (l.web.saveState(b) != null) saved[tabId] = b
        destroy(l.web)
    }

    private fun destroy(w: WebView) {
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
    }
}
