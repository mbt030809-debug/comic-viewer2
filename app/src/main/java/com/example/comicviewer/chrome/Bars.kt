package com.example.comicviewer.chrome

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Build
import android.view.MotionEvent
import android.view.VelocityTracker
import android.webkit.WebView
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * [chrome] 상단 메뉴바 접힘/펼침(스크롤 드래그·플링 속도에 맞춤), 전체화면·시스템 바, 화면 가장자리 여백(insets).
 */
class Bars(private val a: MainActivity) {
    val topBar: View by lazy { a.findViewById<View>(R.id.topBar) }

    /** 처음 그려질 때 메뉴바를 펼친 위치로 */
    fun init() {
        topBar.post { if (!full) { val h = topBar.height.takeIf { it > 0 }?.toFloat() ?: menuHeightPx(false).toFloat(); applyBarOffset(h, h) } }
    }

    var insetL = 0

    var insetR = 0

    var navInset = 0

    var barInset = 0

    var menuAnim: ValueAnimator? = null

    // ---- 전체화면 & 시스템 바 ----
    var full = false

    var fullLockUntil = 0L

    @Suppress("DEPRECATION")
    fun setupEdgeToEdge() {
        val rootV = a.findViewById<View>(R.id.root)
        if (Build.VERSION.SDK_INT >= 30) a.window.setDecorFitsSystemWindows(false)
        else a.window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        rootV.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int; val left: Int; val right: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = b.top; bottom = b.bottom; left = b.left; right = b.right
            } else {
                top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom
                left = insets.systemWindowInsetLeft; right = insets.systemWindowInsetRight
            }
            if (insetL != left || insetR != right) { insetL = left; insetR = right; a.applyScale() }
            (a.track.layoutParams as FrameLayout.LayoutParams).let {
                val bm = bottom + (16 * a.density).toInt()
                if (it.bottomMargin != bm || it.rightMargin != right) { it.bottomMargin = bm; it.rightMargin = right; a.track.layoutParams = it }
            }
            (a.nextBtn.layoutParams as FrameLayout.LayoutParams).let {
                val nb = bottom + (24 * a.density).toInt()
                if (it.bottomMargin != nb) { it.bottomMargin = nb; a.nextBtn.layoutParams = it }
            }
            a.findViewById<View>(R.id.noticeView).let { nv ->
                (nv.layoutParams as FrameLayout.LayoutParams).let {
                    val nb = bottom + (96 * a.density).toInt()
                    if (it.bottomMargin != nb) { it.bottomMargin = nb; nv.layoutParams = it }
                }
            }
            val bar = a.findViewById<View>(R.id.topBar)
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

    fun applySystemBars(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            a.window.insetsController?.let {
                if (hide) { it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
                else it.show(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            a.window.decorView.systemUiVisibility = if (hide) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            } else {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
        }
    }

    fun menuHeightPx(applyPadding: Boolean = true): Int {
        if (applyPadding) topBar.setPadding(insetL, barInset, insetR, 0)
        topBar.measure(
            View.MeasureSpec.makeMeasureSpec(a.sheetWidth(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return topBar.measuredHeight
    }

    var barOffset = 0f // 0f = 완전 숨김, h = 완전 열림

    fun applyBarOffset(offset: Float, h: Float, moveWeb: Boolean = true) {
        barOffset = offset.coerceIn(0f, h)
        topBar.translationY = barOffset - h
        topBar.alpha = (barOffset / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (moveWeb) a.web.translationY = barOffset
        topBar.visibility = if (barOffset <= 0.5f) View.INVISIBLE else View.VISIBLE
    }

    /** [v]: 손을 뗄 때 플링 속도(px/s). 주면 그 속도로 접고, 접힐 때 내용은 제자리(스크롤로 보정)라 튕기지 않는다 */
    fun snapBar(hide: Boolean, h: Float, v: Float = 0f) {
        if (hide && a.buttons.editMode) return
        if (!hide && a.browser.adBlockMode) return
        full = hide
        if (hide) a.urlBar.input.clearFocus()
        val target = if (hide) 0f else h
        menuAnim?.cancel()
        if (a.prefs.calmMode || abs(barOffset - target) < 1f) {
            applyBarOffset(target, h)
            applySystemBars(hide)
            return
        }
        topBar.visibility = View.VISIBLE
        var moveWeb = true
        if (hide && v > 0f && a.web.scrollY >= barOffset) {
            a.web.translationY = 0f
            a.web.scrollBy(0, -barOffset.roundToInt())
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
                override fun onAnimationCancel(an: Animator) { cancelled = true; if (!moveWeb) applyBarOffset(0f, h) }
                override fun onAnimationEnd(an: Animator) {
                    if (!cancelled) {
                        applyBarOffset(if (full) 0f else h, h)
                        applySystemBars(full)
                    }
                }
            })
            start()
        }
    }

    fun showFull(v: Boolean) {
        if (v && a.buttons.editMode) return
        if (!v && a.browser.adBlockMode) return
        if (full == v && abs(barOffset - (if (v) 0f else menuHeightPx(false).toFloat())) < 1f) return
        fullLockUntil = System.currentTimeMillis() + 300
        val h = menuHeightPx(applyPadding = !v).coerceAtLeast(1).toFloat()
        snapBar(hide = v, h = h)
    }

    fun visibleH(fullState: Boolean = full): Int {
        if (fullState) return a.web.height
        val barH = if (!full && topBar.height > 0) topBar.height else menuHeightPx()
        return (a.web.height - barH - navInset).coerceAtLeast(1)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachDrag(w: WebView) {
        val vc = ViewConfiguration.get(a)
        val touchSlop = vc.scaledTouchSlop
        val minFling = vc.scaledMinimumFlingVelocity
        val maxFling = vc.scaledMaximumFlingVelocity.toFloat()
        var downRawX = 0f; var downRawY = 0f; var lastRawY = 0f; var lastDy = 0f
        var draggingBar = false; var barMoved = false; var barH = 0f
        var vt: VelocityTracker? = null
        w.setOnTouchListener { _, e ->
            // 영상을 꾹 눌러 연 뒤 손을 뗄 때까지는 웹·바로 보내지 않음
            if (a.video.onWebTouch(e)) {
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    a.reader.touching = false; a.reader.touchEndAt = System.currentTimeMillis()
                }
                return@setOnTouchListener true
            }
            // rawY 기준으로 속도 추적(툴바 이동 중에도 진짜 손가락 플링 속도 보존)
            val rawEv = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(rawEv) }
                    downRawX = e.rawX; downRawY = e.rawY; lastRawY = e.rawY; lastDy = 0f
                    draggingBar = false; barMoved = false
                    barH = menuHeightPx(applyPadding = !full).coerceAtLeast(1).toFloat()
                    a.reader.touching = true; a.reader.resumeAuto = false; a.reader.pageAnim?.cancel(); if (a.reader.auto) a.reader.applyAuto(false)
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
                        val canHide = !a.buttons.editMode
                        val canShow = !a.browser.adBlockMode
                        val minO = if (canHide) 0f else barH
                        val maxO = if (canShow) barH else 0f
                        val next = (barOffset + dy).coerceIn(minO, maxO)
                        val consumed = next - barOffset
                        if (consumed != 0f) {
                            barMoved = true
                            lastDy = dy
                            applyBarOffset(next, barH)
                            e.offsetLocation(0f, -consumed)
                            if (next < barH && a.urlBar.input.hasFocus()) a.urlBar.input.clearFocus()
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(rawEv)
                    val vy = vt?.let { it.computeCurrentVelocity(1000, maxFling); it.yVelocity } ?: 0f
                    vt?.recycle(); vt = null
                    a.reader.touching = false; a.reader.touchEndAt = System.currentTimeMillis()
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
                            a.web.post { a.web.flingScroll(0, (-vy).toInt()) }
                        }
                    }
                    barMoved = false
                }
            }
            rawEv.recycle()
            false
        }
    }
}
