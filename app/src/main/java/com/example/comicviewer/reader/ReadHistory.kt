package com.example.comicviewer.reader

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import com.example.comicviewer.data.ViewerStore

/** [reader] 읽은 기록: 제목에서 작품·화 인식해 저장, 이어보기 알림, 읽던 위치 저장 */
class ReadHistory(private val a: MainActivity) {
    // ---- 웹툰 기록 / 이어보기 ----
    var curKey: String? = null

    var saving = false

    var lastTitle = ""

    var titleStable = 0

    var titleFresh = true

    val hideNotice = Runnable {
        val v = a.findViewById<View>(R.id.noticeView)
        if (a.prefs.calmMode) v.visibility = View.GONE
        else v.animate().alpha(0f).translationY(12 * a.density).setDuration(180).withEndAction { v.visibility = View.GONE }.start()
    }

    val noticeShown get() = a.findViewById<View>(R.id.noticeView).visibility == View.VISIBLE

    fun showNotice(title: String, sub: String? = null, action: String? = null, icon: Int = R.drawable.ic_bookmark, onAction: (() -> Unit)? = null) {
        val v = a.findViewById<View>(R.id.noticeView)
        a.findViewById<ImageView>(R.id.noticeIcon).setImageResource(icon)
        a.findViewById<TextView>(R.id.noticeTitle).text = title
        a.findViewById<TextView>(R.id.noticeSub).apply { text = sub ?: ""; visibility = if (sub.isNullOrEmpty()) View.GONE else View.VISIBLE }
        a.findViewById<TextView>(R.id.noticeAction).apply {
            if (action == null) { visibility = View.GONE; setOnClickListener(null) }
            else {
                text = action; visibility = View.VISIBLE
                setOnClickListener { a.appHandler.removeCallbacks(hideNotice); v.visibility = View.GONE; onAction?.invoke() }
            }
        }
        v.animate().cancel()
        v.visibility = View.VISIBLE
        if (a.prefs.calmMode) { v.alpha = 1f; v.translationY = 0f }
        else { v.alpha = 0f; v.translationY = 12 * a.density; v.animate().alpha(1f).translationY(0f).setDuration(220).start() }
        a.appHandler.removeCallbacks(hideNotice)
        a.appHandler.postDelayed(hideNotice, 7000)
    }

    fun showSeriesNotice(key: String, seriesList: List<ViewerStore.Series>) {
        if (curKey != key) return
        val here = ViewerStore.cleanUrl(a.web.url) ?: return
        val sr = seriesList.firstOrNull { ViewerStore.baseOf(it).isNotEmpty() && ViewerStore.baseOf(it) == here } ?: return
        val lastUrl = sr.url
        showNotice(
            sr.name,
            "${sr.last}화까지 봄" + if (sr.max > sr.last) " · 최대 ${sr.max}화" else "",
            if (lastUrl.isNotEmpty() && ViewerStore.cleanUrl(lastUrl) != here) "이어보기" else null
        ) { a.urlBar.go(lastUrl) }
    }

    fun checkTitle() {
        val url = a.web.url
        if (url.isNullOrEmpty() || url == "about:blank" || !titleFresh) return
        val title = a.web.title ?: ""
        if (title == lastTitle) titleStable++ else { lastTitle = title; titleStable = 0 }
        var parsed = ViewerStore.parseTitle(title)
        val seriesList = a.store.seriesSnapshot() // 읽기 전용(1초마다 불림). 저장할 때만 복사본
        val cleanHere = ViewerStore.cleanUrl(url)
        if (parsed != null && seriesList.any { ViewerStore.baseOf(it).isNotEmpty() && ViewerStore.baseOf(it) == cleanHere }) {
            parsed = null
        }
        if (parsed != null) {
            val par = ViewerStore.parentUrl(url)
            seriesList.firstOrNull { par != null && it.base == par }?.let { parsed = it.name to parsed!!.second }
        }
        val pr = parsed
        if (pr == null && (a.web.progress < 100 || titleStable < 2)) return
        val key = if (pr != null) ViewerStore.norm(pr.first) + "|" + pr.second else "u|" + url.substringBefore('#')
        if (key == curKey) return
        curKey = key; saving = false
        if (pr != null) {
            val (name, ep) = pr
            val normKey = ViewerStore.norm(name)
            val all = a.store.loadSeries()
            val sr = all.firstOrNull { it.key == normKey }
                ?: ViewerStore.Series(name, normKey, ep, ep, mutableSetOf(), "", 0L).also { all.add(it) }
            ViewerStore.parentUrl(a.web.url)?.let { sr.base = it }
            sr.name = name; sr.last = ep; sr.max = maxOf(sr.max, ep); sr.eps.add(ep)
            sr.url = a.web.url ?: sr.url; sr.time = System.currentTimeMillis()
            a.store.saveSeries(all)
        } else {
            showSeriesNotice(key, seriesList)
        }
        saving = true
    }

    /** 지금 위치까지 담아 파일에 쓴다(탭 전환·앱 나가기). 쓰기는 뒤 스레드에서 한다 */
    fun flushPos() {
        savePosNow()
        a.store.flushPos()
    }

    /** 지금 위치를 메모리에만 담는다(스크롤이 멈출 때마다 불림) */
    fun savePosNow() {
        val k = curKey ?: return
        if (!saving || a.web.scrollY <= 0) return
        val y = a.web.scrollY
        val h = (a.web.contentHeight * a.density).coerceAtLeast(1f)
        a.store.savePos(ViewerStore.Pos(k, y, y / h, a.expanded, a.prefs.two, a.prefs.getImgScale(a.expanded)))
    }
}
