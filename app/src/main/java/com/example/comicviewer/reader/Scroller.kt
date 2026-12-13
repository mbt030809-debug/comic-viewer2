package com.example.comicviewer.reader

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.Toast
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import com.example.comicviewer.domain.SnapEngine
import kotlin.math.abs

/**
 * [reader] 웹툰 읽기 스크롤: 한 화면 넘김(이미지 경계 멈춤), 자동 스크롤(연속·페이지), 꾹 눌러 연속 스크롤,
 * 스크롤바, 끝 도달 시 다음 화, 차분 모드 마스크, 이미지 띠 분석 예약.
 */
class Scroller(private val a: MainActivity) {
    var quietUntil = 0L

    var pageAnim: ValueAnimator? = null

    var tickRunnable: Runnable? = null

    var auto = false

    val human = HumanAuto(a) // [테스트 자동넘김]

    var resumeAuto = false

    val clearResume = Runnable { resumeAuto = false }

    fun armResume() {
        resumeAuto = true
        a.appHandler.removeCallbacks(clearResume)
        a.appHandler.postDelayed(clearResume, 20_000)
    }

    fun applyCalm() { if (!a.prefs.calmMode) setMask(false) }

    // ---- 꾹 누름 연속 스크롤 ----
    var holding = false

    private val holdFrame = object : Choreographer.FrameCallback {
        var last = 0L; var acc = 0f; var t0 = 0L
        override fun doFrame(t: Long) {
            if (!holding) return
            if (t0 == 0L) t0 = t
            if (last != 0L) {
                acc += a.prefs.holdSpeed * (if (a.prefs.calmMode) minOf(1f, (t - t0) / 1.0e9f) else 1f) * (t - last) / 1e9f
                val d = acc.toInt()
                if (d != 0) { a.web.scrollBy(0, d); acc -= d }
                if (atBottom()) { stopHold(); return }
            }
            last = t
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun startHold() {
        holding = true; applyAuto(false); pageAnim?.cancel(); a.bars.showFull(true)
        holdFrame.last = 0L; holdFrame.acc = 0f; holdFrame.t0 = 0L
        applyCalm()
        Choreographer.getInstance().postFrameCallback(holdFrame)
    }

    fun stopHold() {
        holding = false
        Choreographer.getInstance().removeFrameCallback(holdFrame)
        applyCalm()
    }

    var touching = false

    var touchEndAt = 0L

    fun userScrolling() = touching || System.currentTimeMillis() - touchEndAt < 1500

    var atBottomShown = false

    fun atBottom() = a.web.contentHeight > 0 && a.web.scrollY > 0 &&
        a.web.scrollY + a.web.height - (if (a.bars.full) 0 else a.bars.navInset) >= a.web.contentHeight * a.density - 80

    // ---- 스크롤바 ----
    @SuppressLint("ClickableViewAccessibility")
    fun initScrollBar() {
        a.track = a.findViewById(R.id.scrollTrack)
        a.thumb = a.findViewById(R.id.scrollThumb)
        val thumbBg = GradientDrawable().apply { cornerRadius = 3 * a.density; setColor(a.getColor(R.color.thumb_idle)) }
        a.thumb.background = thumbBg
        fun grabStyle(on: Boolean) {
            thumbBg.setColor(a.getColor(if (on) R.color.accent else R.color.thumb_idle))
            a.thumb.pivotX = a.thumb.width.toFloat()
            a.thumb.animate().scaleX(if (on) 1.8f else 1f).setDuration(if (a.prefs.calmMode) 0L else 120L).start()
        }
        var grab = 0f; var dragging = false
        a.track.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val top = a.thumb.translationY
                    if (a.thumb.visibility == View.VISIBLE && e.y >= top - 28 * a.density && e.y <= top + a.thumb.height + 28 * a.density) {
                        dragging = true; grab = e.y - top; grabStyle(true)
                        applyAuto(false); pageAnim?.cancel()
                        a.track.parent.requestDisallowInterceptTouchEvent(true)
                        true
                    } else false
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    val range = a.web.contentHeight * a.density - a.web.height
                    val avail = (a.track.height - a.thumb.height).coerceAtLeast(1)
                    val r = ((e.y - grab) / avail).coerceIn(0f, 1f)
                    if (range > 0) a.web.scrollTo(0, (r * range).toInt())
                    updateThumb(); true
                } else false
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val was = dragging; dragging = false; if (was) grabStyle(false); was }
                else -> dragging
            }
        }
        val tick = object : Runnable {
            override fun run() {
                if (a.isFinishing || a.isDestroyed) return
                try {
                    if (a.prefs.calmMode && ++calmSeconds >= 1200) {
                        calmSeconds = 0
                        Toast.makeText(a, "20분 지남 · 잠깐 쉬기", Toast.LENGTH_LONG).show()
                    }
                    updateThumb()
                    updateBottomState()
                    a.history.checkTitle()
                    if (++analyzeTick % 3 == 0) scheduleAnalysis()
                } catch (_: Exception) {
                }
                a.track.postDelayed(this, 1000)
            }
        }
        tickRunnable = tick
        a.track.postDelayed(tick, 1000)
    }

    fun updateThumb() {
        val range = a.web.contentHeight * a.density - a.web.height
        if (range <= 0) { a.thumb.visibility = View.GONE; return }
        a.thumb.visibility = View.VISIBLE
        val avail = (a.track.height - a.thumb.height).coerceAtLeast(0)
        a.thumb.translationY = (a.web.scrollY / range).coerceIn(0f, 1f) * avail
    }

    val saveRun = Runnable { a.history.savePosNow() }

    var lastScrollWork = 0L

    fun onScrolled() {
        if (System.currentTimeMillis() < quietUntil && !userScrolling()) { updateThumb(); return }
        val now = SystemClock.uptimeMillis()
        if (now - lastScrollWork < 33) return
        lastScrollWork = now
        flowTick()
        updateThumb()
        updateBottomState()
        if (a.prefs.snapImg) { a.pageHandler.removeCallbacks(analyzeRun); a.pageHandler.postDelayed(analyzeRun, 500) }
        if (a.history.saving && a.history.curKey != null) { a.pageHandler.removeCallbacks(saveRun); a.pageHandler.postDelayed(saveRun, 800) }
    }

    fun updateBottomState() {
        val b = atBottom()
        if (b != atBottomShown) {
            atBottomShown = b
            a.nextBtn.visibility = if (b) View.VISIBLE else View.GONE
            if (b && auto && a.prefs.autoNext) {
                applyAuto(false); armResume()
                a.pageHandler.postDelayed({ if (resumeAuto) goNext() }, 1200)
            }
        }
    }

    // ---- 다음화 ----
    var lastNextAt = 0L

    fun goNext() {
        if (System.currentTimeMillis() - lastNextAt < 3000) return
        lastNextAt = System.currentTimeMillis()
        a.nextBtn.visibility = View.GONE
        a.web.evaluateJavascript("window.__cvNext?window.__cvNext(true):''") { r ->
            if (r == null || r == "\"\"" || r == "null") {
                resumeAuto = false
                Toast.makeText(a, "다음화 없음", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- 페이지 스크롤 & 경계 멈춤 ----
    var animTargetY = 0

    var maskOn = false

    var calmSeconds = 0

    var snapInfo: SnapEngine.Parsed? = null

    var snapInfoAt = 0L

    var analyzeTick = 0

    val analyzeRun = Runnable { scheduleAnalysis() }

    val rescan = Runnable { a.analyzer.clear(); scheduleAnalysis() }

    fun pageScroll(dir: Int, onDecided: ((Float, Int) -> Unit)? = null) {
        if (!auto && dir > 0) human.onManualPage() // [테스트 자동넘김]
        val finalFull = if (a.buttons.editMode) a.bars.full else dir > 0
        val finalH = a.bars.visibleH(finalFull)
        a.bars.showFull(dir > 0)
        if (dir > 0 && a.prefs.autoNext && atBottom()) { goNext(); return }
        val dist = (finalH * (if (a.prefs.two) a.prefs.pageRatio2 else a.prefs.pageRatio) / 100f).toInt() * dir
        if (!a.prefs.snapImg) { animateScroll(dist); onDecided?.invoke(1f, a.prefs.smoothMs); return }
        val info = snapInfo
        if (info == null || System.currentTimeMillis() - snapInfoAt > 6000) {
            animateScroll(dist); onDecided?.invoke(1f, a.prefs.smoothMs); scheduleAnalysis(); return
        }
        val curPx = if (pageAnim?.isRunning == true) animTargetY else a.web.scrollY
        val d = SnapEngine.computeSnap(info, a.analyzer, a.prefs, curPx, dist, finalH, 0, a.density)
        val ms = if (d == null || dist == 0) a.prefs.smoothMs
        else (a.prefs.smoothMs * abs(d).toFloat() / abs(dist)).toInt().coerceIn(minOf(a.prefs.smoothMs, 120), a.prefs.smoothMs * 8)
        animateScroll(d ?: dist, ms)
        onDecided?.invoke(if (d == null || dist == 0) 1f else (abs(d).toFloat() / abs(dist)).coerceIn(0f, 1f), ms)
    }

    fun setMask(on: Boolean) {
        maskOn = on
        a.findViewById<View>(R.id.refDot).visibility = if (on) View.VISIBLE else View.GONE
        listOf(R.id.maskTop, R.id.maskBottom).forEach {
            a.findViewById<View>(it).animate().alpha(if (on) 1f else 0f).setDuration(if (on) 150L else 400L).start()
        }
    }

    val hideMask = Runnable { setMask(false) }

    fun flowTick() {
        if (!a.prefs.calmMode) return
        if (!maskOn) setMask(true)
        a.appHandler.removeCallbacks(hideMask)
        a.appHandler.postDelayed(hideMask, 350)
    }

    fun animateScroll(dist: Int, ms: Int = a.prefs.smoothMs) {
        pageAnim?.cancel()
        animTargetY = a.web.scrollY + dist
        if (ms == 0) { a.web.scrollBy(0, dist); return }
        var done = 0
        pageAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms.toLong()
            interpolator = if (a.prefs.calmMode) PathInterpolator(0.37f, 0f, 0.63f, 1f) else AccelerateDecelerateInterpolator()
            addUpdateListener {
                val target = (it.animatedValue as Float * dist).toInt()
                a.web.scrollBy(0, target - done)
                done = target
            }
            start()
        }
    }

    fun scheduleAnalysis() {
        if (!a.prefs.snapImg || a.web.progress < 100) return
        a.web.evaluateJavascript("window.__cvImgs?window.__cvImgs():''") { r ->
            val p = SnapEngine.parseImgs(r) ?: return@evaluateJavascript
            snapInfo = p; snapInfoAt = System.currentTimeMillis()
            val h = a.web.height / a.density; val cur = a.web.scrollY / a.density
            val vis = if (a.prefs.two) 2 * h else h
            val d = minOf(h * (if (a.prefs.two) a.prefs.pageRatio2 else a.prefs.pageRatio) / 100f, 3f * h)
            val lo = cur - 0.5f * h; val hi = cur + vis + d + 0.5f * h
            p.imgs.filter { it.t + it.h >= lo && it.t <= hi && it.src.startsWith("http") }
                .sortedBy { abs(it.t - cur) }
                .forEach { a.analyzer.enqueue(it.src, a.web.url ?: "", a.prefs.colorTol, a.prefs.blackL, a.prefs.blackW) }
        }
    }

    // ---- 자동 스크롤 ----
    private val frame = object : Choreographer.FrameCallback {
        var last = 0L; var acc = 0f; var t0 = 0L
        override fun doFrame(t: Long) {
            if (!auto) return
            if (t0 == 0L) t0 = t
            if (last != 0L) {
                val ramp = if (a.prefs.calmMode) minOf(1f, (t - t0) / 1.5e9f) else 1f
                acc += a.prefs.autoSpeed * ramp * (t - last) / 1e9f
                val d = acc.toInt()
                if (d != 0) { a.web.scrollBy(0, d); acc -= d }
            }
            last = t
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    val pageAutoRun = object : Runnable {
        override fun run() {
            if (!auto || human.running) return // [테스트 자동넘김]
            if (atBottom()) {
                applyAuto(false)
                if (a.prefs.autoNext) { armResume(); goNext() }
                return
            }
            pageScroll(1) { ratio, ms ->
                val maxW = a.prefs.autoWait * 100L
                val minW = minOf(a.prefs.autoWaitMin * 100L, maxW)
                val wait = if (a.prefs.autoWaitScale) minW + (maxW - minW) * ratio else maxW.toFloat()
                if (auto && a.prefs.autoPageMode) {
                    a.pageHandler.removeCallbacks(this)
                    a.pageHandler.postDelayed(this, wait.toLong() + ms)
                }
            }
        }
    }

    fun applyAuto(v: Boolean) {
        if (auto == v) return
        auto = v
        a.autoBtn.text = if (v) "stop" else "auto"
        applyCalm()
        if (v) {
            pageAnim?.cancel()
            if (human.on) human.start() // [테스트 자동넘김]
            else if (a.prefs.autoPageMode) a.pageHandler.post(pageAutoRun)
            else { frame.last = 0L; frame.acc = 0f; frame.t0 = 0L; Choreographer.getInstance().postFrameCallback(frame) }
        } else {
            Choreographer.getInstance().removeFrameCallback(frame)
            a.pageHandler.removeCallbacks(pageAutoRun)
            human.stop() // [테스트 자동넘김]
        }
    }
}
