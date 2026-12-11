package com.example.comicviewer.video

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * [영상 계층 3: 화면 층] 영상 전체화면 컨테이너. 층 순서는 고정이고 이 클래스만 바꾼다:
 *   검은 바탕 → 웹 전체화면 화면([setWeb]) → 앱 플레이어 화면([setNative], 검은 바탕으로 웹 화면을 완전히 덮음) → 컨트롤(칩·안내 글자)
 * 그래서 앱 플레이어 재생 중에는 웹 화면(옆 영상 등)이 절대 비쳐 보이지 않는다.
 * - 가로 스와이프: 탐색(±초, 속도는 [seekSec]로 조절)
 * - 세로 스와이프: 왼쪽 절반 = 화면 밝기, 오른쪽 절반 = 음량
 * - 두 손가락: 확대·축소(1~4배), 두 손가락을 옮기면 확대한 곳 이동. 화면이 바뀌면 원래 크기로
 * - 상단 칩: 탐색 속도 순환 (처음 맞춤은 설정의 '화면 맞춤')
 * 탭 등 나머지 터치는 영상 페이지의 자체 컨트롤로 그대로 전달한다(앱 플레이어로 재생 중이면 탭 = 재생/일시정지).
 */
class VideoLayer(
    context: Context,
    var seekSec: Int,
    private val onSeek: (Int) -> Unit,
    private val onSeekSecChanged: (Int) -> Unit
) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val d = context.resources.displayMetrics.density
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val win = (context as Activity).window
    private val label = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 28f; setShadowLayer(8f, 0f, 0f, Color.BLACK)
        visibility = GONE
    }
    private var downX = 0f; private var downY = 0f
    private var mode = 0 // 0=없음 1=탐색 2=밝기 3=음량 4=확대
    private var sec = 0
    private var startBright = 0f; private var startVol = 0

    private val speeds = intArrayOf(30, 60, 120, 240, 480)
    private var tapX = 0f; private var tapY = 0f
    private var tapMoved = false; private var tapOnUi = false
    var onTap: (() -> Unit)? = null

    private fun chip(onClick: (android.view.View) -> Unit) = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 12f; setBackgroundColor(0x88000000.toInt())
        setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        setOnClickListener { onClick(it) }
    }
    private val speedChip = chip {
        val i = speeds.indexOf(seekSec).let { if (it < 0) 2 else it }
        seekSec = speeds[(i + 1) % speeds.size]; refreshChips(); onSeekSecChanged(seekSec)
    }
    private val row = android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        addView(speedChip)
    }

    private var webView: android.view.View? = null
    private var nativeView: android.view.View? = null

    /** 웹이 전체화면으로 넘긴 화면(맨 아래 층) */
    fun setWeb(v: android.view.View) {
        webView?.let { removeView(it) }
        webView = v
        addView(v, 0, LayoutParams(-1, -1))
        resetZoom()
    }

    /** 앱 플레이어 화면(웹 화면 바로 위 층). null이면 걷어냄 */
    fun setNative(v: android.view.View?) {
        nativeView?.let { removeView(it) }
        nativeView = v
        if (v != null) addView(v, if (webView != null) 1 else 0, LayoutParams(-1, -1))
        resetZoom()
    }

    // 확대: 보이는 영상 화면(앱 플레이어가 있으면 그것, 없으면 웹 화면)을 통째로 키우고 옮긴다
    private var zoom = 1f; private var panX = 0f; private var panY = 0f
    private var lastFx = 0f; private var lastFy = 0f
    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(g: ScaleGestureDetector): Boolean {
            mode = 4; sec = 0; lastFx = g.focusX; lastFy = g.focusY; return true
        }
        override fun onScale(g: ScaleGestureDetector): Boolean {
            val cx = width / 2f; val cy = height / 2f
            val ux = (lastFx - cx - panX) / zoom; val uy = (lastFy - cy - panY) / zoom // 손가락 아래 영상 위치
            zoom = (zoom * g.scaleFactor).coerceIn(1f, 4f)
            panX = g.focusX - cx - ux * zoom; panY = g.focusY - cy - uy * zoom
            lastFx = g.focusX; lastFy = g.focusY
            applyZoom()
            show("${(zoom * 100).toInt()}%")
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private fun applyZoom() {
        val mx = (zoom - 1) * width / 2; val my = (zoom - 1) * height / 2
        panX = panX.coerceIn(-mx, mx); panY = panY.coerceIn(-my, my)
        (nativeView ?: webView)?.apply { scaleX = zoom; scaleY = zoom; translationX = panX; translationY = panY }
    }

    private fun resetZoom() {
        zoom = 1f; panX = 0f; panY = 0f
        for (v in arrayOf(webView, nativeView)) v?.apply { scaleX = 1f; scaleY = 1f; translationX = 0f; translationY = 0f }
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(label, LayoutParams(-2, -2, Gravity.CENTER))
        addView(row, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = (12 * d).toInt(); rightMargin = (12 * d).toInt() })
        refreshChips()
    }

    private var qualityChip: TextView? = null

    /** 앱 플레이어 재생 시 화질 상한 칩(자동/720p/480p/360p) */
    fun addQuality(cur: Int, onChange: (Int) -> Unit) {
        val hs = intArrayOf(0, 720, 480, 360)
        var i = hs.indexOf(cur).coerceAtLeast(0)
        fun name() = if (hs[i] == 0) "화질 자동" else "${hs[i]}p"
        val c = chip { i = (i + 1) % hs.size; (it as TextView).text = name(); onChange(hs[i]) }
        c.text = name()
        qualityChip = c
        row.addView(c, android.widget.LinearLayout.LayoutParams(-2, -2).apply { leftMargin = (8 * d).toInt() })
    }

    /** 웹 플레이어로 돌아가면 화질 칩 제거 */
    fun removeQuality() { qualityChip?.let { row.removeView(it) }; qualityChip = null }

    private fun refreshChips() {
        speedChip.text = "${seekSec}초"
    }

    private fun isInside(v: android.view.View, x: Float, y: Float) =
        v.visibility == VISIBLE && x >= v.left && x <= v.right && y >= v.top && y <= v.bottom

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapX = e.x; tapY = e.y; tapMoved = false
                tapOnUi = isInside(row, e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - tapX) > slop || abs(e.y - tapY) > slop) tapMoved = true
            }
            MotionEvent.ACTION_UP -> {
                if (!tapMoved && mode == 0 && !tapOnUi) {
                    row.visibility = if (row.visibility == VISIBLE) GONE else VISIBLE
                    onTap?.invoke()
                }
            }
        }
        return super.dispatchTouchEvent(e)
    }

    private fun secFor(dx: Float) = if (width <= 0) 0 else (dx / width * seekSec).toInt()

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; mode = 0 }
            MotionEvent.ACTION_MOVE -> if (mode == 0 && e.pointerCount == 1) {
                val dx = e.x - downX; val dy = e.y - downY
                if (abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) mode = 1
                else if (abs(dy) > slop * 2 && abs(dy) > abs(dx) * 1.5f) {
                    mode = if (downX < width / 2f) 2 else 3
                    val cur = win.attributes.screenBrightness
                    startBright = if (cur < 0f) 0.5f else cur
                    startVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                }
            }
        }
        return mode != 0
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> when (mode) {
                1 -> {
                    sec = secFor(e.x - downX)
                    show((if (sec >= 0) "+" else "") + sec + "s")
                }
                2 -> if (height > 0) {
                    val v = (startBright + (downY - e.y) / height * 1.2f).coerceIn(0.02f, 1f)
                    win.attributes = win.attributes.apply { screenBrightness = v }
                    show("밝기 ${(v * 100).toInt()}%")
                }
                3 -> if (height > 0) {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val v = (startVol + (downY - e.y) / height * 1.2f * max).toInt().coerceIn(0, max)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                    show("음량 ${v * 100 / max}%")
                }
            }
            MotionEvent.ACTION_UP -> { if (mode == 1 && sec != 0) onSeek(sec); reset() }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }

    private fun show(t: String) { label.text = t; label.visibility = VISIBLE }
    private fun reset() { mode = 0; sec = 0; label.visibility = GONE }
}
