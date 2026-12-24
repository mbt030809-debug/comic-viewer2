package com.example.comicviewer.video

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.abs

/**
 * [영상 계층 3: 화면 층] 영상 전체화면 컨테이너. 층 순서는 고정이고 이 클래스만 바꾼다:
 *   검은 바탕 → 앱 플레이어 화면([setNative]) → 웹 전체화면 화면([setWeb]) → 컨트롤(칩·안내 글자)
 * 앱 플레이어는 웹 화면 아래에서 준비하다가 첫 화면이 나오면 웹 화면을 숨긴다([showNative]).
 * 그래서 넘어가는 동안 검은 화면 없이 웹 영상이 계속 보이고, 넘어간 뒤에는 웹 화면(옆 영상 등)이 비쳐 보이지 않는다.
 * - 가로 스와이프: 탐색(±초, 속도는 [seekSec]로 조절)
 * - 세로 스와이프: 왼쪽 절반 = 화면 밝기, 오른쪽 절반 = 음량
 * - 상단 칩: 화면 맞춤(가로/세로/전체) · 탐색 속도 순환
 * - 하단 진행바(앱 플레이어 재생 중): 현재/전체 시간, 끌어서 이동, 라이브면 LIVE
 * - 꾹 누르기: 전체화면 닫기
 * - 칩·진행바는 2초 뒤 자동 숨김, 한 번 톡하면 다시 표시(진행바 끄는 동안은 유지)
 * 탭 등 나머지 터치는 영상 페이지의 자체 컨트롤로 그대로 전달한다(앱 플레이어로 재생 중이면 탭 = 재생/일시정지).
 */
class VideoLayer(
    context: Context,
    var seekSec: Int,
    fit: Int,
    private val onSeek: (Int) -> Unit,
    private val onFit: (Int) -> Unit,
    private val onSeekSecChanged: (Int) -> Unit
) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val d = context.resources.displayMetrics.density
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val win = (context as Activity).window
    private val label = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 22f
        gravity = Gravity.CENTER
    }
    /** 스와이프 조절 중 수준 바: 탐색은 가로, 밝기·음량은 세로(손가락 방향과 같게) */
    private val hBar = LevelBar(context, false)
    private val vBar = LevelBar(context, true)
    private val hud: android.widget.LinearLayout = android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = android.graphics.drawable.GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = 14 * d }
        val pad = (16 * d).toInt(); setPadding(pad, pad, pad, pad)
        addView(label)
        addView(hBar, android.widget.LinearLayout.LayoutParams((280 * d).toInt(), (24 * d).toInt()).apply { topMargin = (10 * d).toInt() })
        addView(vBar, android.widget.LinearLayout.LayoutParams((24 * d).toInt(), (160 * d).toInt()).apply { topMargin = (10 * d).toInt() })
        visibility = GONE
    }
    private var downX = 0f; private var downY = 0f
    private var mode = 0 // 0=없음 1=탐색 2=밝기 3=음량
    private var sec = 0
    /** 탐색 스냅: 처음 누른 자리에서 이 거리 안이면 지금 위치에 달라붙고, 손을 떼도 이동하지 않는다 */
    private val snapPx = 24 * d
    private var seekX = 0f
    private var snapped = true
    /** 웹 플레이어의 재생 위치를 페이지에 묻는다(답은 [setWebPos]로 옴) */
    var onAskPos: (() -> Unit)? = null
    private var webNow = -1L; private var webDur = 0L
    /** 탐색 중에는 손가락이 멈춰 있어도 지금 위치를 갱신한다 */
    private val seekTick = object : Runnable {
        override fun run() {
            if (mode != 1) return
            if (player == null) onAskPos?.invoke()
            showSeek()
            postDelayed(this, 500)
        }
    }

    /** 웹 플레이어의 재생 위치·길이(초). 길이를 모르면(라이브 등) 0 */
    fun setWebPos(t: Double, dur: Double) {
        if (mode != 1 || player != null) return
        webNow = (t * 1000).toLong(); webDur = (dur * 1000).toLong()
        showSeek()
    }
    private var startBright = 0f; private var startVol = 0

    private val fitNames = arrayOf("가로", "세로", "전체")
    private val speeds = intArrayOf(30, 60, 120, 240, 480)
    private var fit = fit.coerceIn(0, 2)
    private var tapX = 0f; private var tapY = 0f
    private var tapMoved = false; private var tapOnUi = false
    var onTap: (() -> Unit)? = null
    /** 꾹 누르기(전체화면 닫기) */
    var onHold: (() -> Unit)? = null
    private val holdRun = Runnable {
        if (mode == 0 && !tapMoved && !multi) { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); onHold?.invoke() }
    }
    private var multi = false

    private fun chip(onClick: (android.view.View) -> Unit): TextView = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 12f; setBackgroundColor(0x88000000.toInt())
        setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        setOnClickListener { onClick(it) }
    }
    private val fitChip: TextView = chip {
        this.fit = (this.fit + 1) % 3; refreshChips(); onFit(this.fit); showControls()
    }
    /** 재생기 칩: 누르면 앱 플레이어 ↔ 웹 플레이어 */
    var onPlayerMode: ((Boolean) -> Unit)? = null
    private var appMode = true
    private val playerChip: TextView = chip {
        appMode = !appMode; refreshChips(); onPlayerMode?.invoke(appMode); showControls()
    }
    /** 지금 재생 중인 재생기를 칩에 표시 */
    fun setAppMode(app: Boolean) { appMode = app; refreshChips() }
    private val speedChip: TextView = chip {
        val i = speeds.indexOf(seekSec).let { if (it < 0) 2 else it }
        seekSec = speeds[(i + 1) % speeds.size]; refreshChips(); onSeekSecChanged(seekSec); showControls()
    }
    private val row: android.widget.LinearLayout = android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        addView(playerChip)
        addView(fitChip, android.widget.LinearLayout.LayoutParams(-2, -2).apply { leftMargin = (8 * d).toInt() })
        addView(speedChip, android.widget.LinearLayout.LayoutParams(-2, -2).apply { leftMargin = (8 * d).toInt() })
    }

    private fun timeText(): TextView = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 12f; setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }
    private val posText: TextView = timeText()
    private val durText: TextView = timeText()
    private var player: ExoPlayer? = null
    private var dragging = false
    private val seekBar: SeekBar = SeekBar(context).apply {
        max = 1000
        progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) durMs()?.let { posText.text = fmt(it * p / 1000) }
            }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true; this@VideoLayer.removeCallbacks(hideRun) }
            override fun onStopTrackingTouch(s: SeekBar) {
                dragging = false
                durMs()?.let { d -> player?.seekTo(d * s.progress / 1000) }
                showControls()
            }
        })
    }
    private val bar: android.widget.LinearLayout = android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0x66000000)
        setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
        addView(posText)
        addView(seekBar, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
        addView(durText)
        visibility = GONE
    }

    private fun live(): Boolean = player?.isCurrentMediaItemLive == true
    private fun durMs(): Long? = player?.duration?.takeIf { it > 0 && it != androidx.media3.common.C.TIME_UNSET && !live() }

    private fun fmt(ms: Long): String {
        val t = (ms / 1000).coerceAtLeast(0)
        val h = t / 3600; val m = t % 3600 / 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            val dur = durMs()
            seekBar.isEnabled = dur != null
            if (!dragging) {
                posText.text = fmt(p.currentPosition)
                seekBar.progress = if (dur != null) (p.currentPosition * 1000 / dur).toInt() else 0
                seekBar.secondaryProgress = if (dur != null) (p.bufferedPosition * 1000 / dur).toInt() else 0
            }
            durText.text = when { live() -> "LIVE"; dur != null -> fmt(dur); else -> "--:--" }
            postDelayed(this, 500)
        }
    }

    /** 앱 플레이어 연결(진행바 표시). null이면 진행바 걷어냄 */
    fun setPlayer(p: ExoPlayer?) {
        player = p
        removeCallbacks(tick)
        if (p != null) { post(tick); showControls() } else bar.visibility = GONE
    }

    private val hideRun: Runnable = Runnable {
        if (!dragging) { row.visibility = GONE; bar.visibility = GONE }
    }

    private fun showControls() {
        row.visibility = VISIBLE
        if (player != null) bar.visibility = VISIBLE
        removeCallbacks(hideRun)
        postDelayed(hideRun, 2000)
    }

    private var webView: android.view.View? = null
    private var nativeView: android.view.View? = null

    /** 웹이 전체화면으로 넘긴 화면(맨 아래 층). null = 사이트가 전체화면을 닫아 웹 화면이 빠짐 */
    fun setWeb(v: android.view.View?) {
        webView?.let { removeView(it) }
        webView = v
        if (v == null) return
        addView(v, 0, LayoutParams(-1, -1))
        if (nativeView != null && player != null) v.visibility = INVISIBLE // 앱 플레이어 재생 중이면 가린 채로
    }

    /** 앱 플레이어 화면(웹 화면 바로 위 층). null이면 걷어냄 */
    fun setNative(v: android.view.View?) {
        nativeView?.let { removeView(it) }
        nativeView = v
        webView?.visibility = VISIBLE
        if (v != null) addView(v, 0, LayoutParams(-1, -1)) // 처음엔 웹 화면 아래에서 준비
    }

    /** 앱 플레이어 첫 화면이 나오면 웹 화면을 가려 앱 플레이어가 보이게(층을 옮기지 않아 화면이 다시 만들어지지 않음) */
    fun showNative() { if (nativeView != null) webView?.visibility = INVISIBLE }

    init {
        setBackgroundColor(Color.BLACK)
        addView(hud, LayoutParams(-2, -2, Gravity.CENTER))
        addView(row, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = (12 * d).toInt(); rightMargin = (12 * d).toInt() })
        addView(bar, LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = (12 * d).toInt() })
        refreshChips()
        showControls()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick); removeCallbacks(seekTick); removeCallbacks(hideRun); removeCallbacks(holdRun)
        super.onDetachedFromWindow()
    }

    private var qualityChip: TextView? = null

    /** 앱 플레이어 재생 시 화질 상한 칩(자동/720p/480p/360p) */
    fun addQuality(cur: Int, onChange: (Int) -> Unit) {
        val hs = intArrayOf(0, 720, 480, 360)
        var i = hs.indexOf(cur).coerceAtLeast(0)
        fun name() = if (hs[i] == 0) "화질 자동" else "${hs[i]}p"
        val c = chip { i = (i + 1) % hs.size; (it as TextView).text = name(); onChange(hs[i]); showControls() }
        c.text = name()
        qualityChip = c
        row.addView(c, android.widget.LinearLayout.LayoutParams(-2, -2).apply { leftMargin = (8 * d).toInt() })
    }

    /** 웹 플레이어로 돌아가면 화질 칩 제거 */
    fun removeQuality() { qualityChip?.let { row.removeView(it) }; qualityChip = null }

    private fun refreshChips() {
        playerChip.text = if (appMode) "앱 플레이어" else "웹 플레이어"
        fitChip.text = fitNames[fit]
        speedChip.text = "${seekSec}초"
    }

    private fun isInside(v: android.view.View, x: Float, y: Float) =
        v.visibility == VISIBLE && x >= v.left && x <= v.right && y >= v.top && y <= v.bottom

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> { multi = true; removeCallbacks(holdRun) }
            MotionEvent.ACTION_DOWN -> {
                tapX = e.x; tapY = e.y; tapMoved = false; multi = false
                tapOnUi = isInside(row, e.x, e.y) || isInside(bar, e.x, e.y)
                removeCallbacks(holdRun)
                if (!tapOnUi) postDelayed(holdRun, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - tapX) > slop || abs(e.y - tapY) > slop) { tapMoved = true; removeCallbacks(holdRun) }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(holdRun)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(holdRun)
                if (!tapMoved && !multi && mode == 0 && !tapOnUi) {
                    if (row.visibility == VISIBLE) hideRun.run() else showControls()
                    onTap?.invoke()
                }
            }
        }
        return super.dispatchTouchEvent(e)
    }

    /** 스냅 구간을 벗어난 거리만 초로 바꾼다(구간을 나올 때 갑자기 건너뛰지 않게) */
    private fun secFor(dx: Float): Int {
        if (width <= 0 || abs(dx) <= snapPx) return 0
        return ((if (dx > 0) dx - snapPx else dx + snapPx) / width * seekSec).toInt()
    }

    /** 탐색 표시: 지금 위치(노란 눈금)와 손을 떼면 갈 위치(흰 점). 스냅되면 취소 표시 */
    private fun showSeek() {
        sec = secFor(seekX - downX)
        val snap = sec == 0
        if (snap && !snapped) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        snapped = snap
        val t = when { sec > 0 -> "▶ 앞으로 ${sec}초"; sec < 0 -> "◀ 뒤로 ${-sec}초"; else -> "취소" }
        val p = player
        val dur = if (p != null) durMs() ?: 0L else webDur
        val pos = p?.currentPosition ?: webNow
        if (dur <= 0 || pos < 0) { show(t); return }
        val now = pos.coerceIn(0, dur)
        val to = (now + sec * 1000L).coerceIn(0, dur)
        val times = if (snap) "지금 ${fmt(now)} / ${fmt(dur)}" else "${fmt(now)} → ${fmt(to)} / ${fmt(dur)}"
        show("$t\n$times", to.toFloat() / dur, now.toFloat() / dur, false)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; mode = 0 }
            MotionEvent.ACTION_MOVE -> if (mode == 0 && e.pointerCount == 1 && !tapOnUi) {
                val dx = e.x - downX; val dy = e.y - downY
                if (abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) {
                    mode = 1; seekX = e.x; snapped = true; webNow = -1L; webDur = 0L
                    removeCallbacks(seekTick); seekTick.run()
                }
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
                1 -> { seekX = e.x; showSeek() }
                2 -> if (height > 0) {
                    val v = (startBright + (downY - e.y) / height * 1.2f).coerceIn(0.02f, 1f)
                    win.attributes = win.attributes.apply { screenBrightness = v }
                    show("밝기 ${(v * 100).toInt()}%" + arrow(v, startBright), v, startBright, true)
                }
                3 -> if (height > 0) {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val v = (startVol + (downY - e.y) / height * 1.2f * max).toInt().coerceIn(0, max)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                    show("음량 ${v * 100 / max}%" + arrow(v.toFloat(), startVol.toFloat()), v.toFloat() / max, startVol.toFloat() / max, true)
                }
            }
            MotionEvent.ACTION_UP -> { if (mode == 1 && sec != 0) onSeek(sec); reset() }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }

    private fun arrow(v: Float, from: Float) = when { v > from + 0.001f -> " ▲"; v < from - 0.001f -> " ▼"; else -> "" }

    /** [frac] 지금 값, [from] 시작 값(눈금), [vertical] 세로 바 */
    private fun show(t: String, frac: Float? = null, from: Float? = null, vertical: Boolean = false) {
        label.text = t; hud.visibility = VISIBLE
        hBar.visibility = if (frac != null && !vertical) VISIBLE else GONE
        vBar.visibility = if (frac != null && vertical) VISIBLE else GONE
        if (frac != null) (if (vertical) vBar else hBar).set(frac, from)
    }
    private fun reset() { mode = 0; sec = 0; removeCallbacks(seekTick); hud.visibility = GONE }
}

/**
 * 스와이프 수준 바: 회색 길 + 흰 채움 + 지금 값의 흰 점, 시작 값은 노란 눈금.
 * 가로(탐색)는 지금 위치까지 흰색, 지금 위치와 갈 위치 사이는 노란색으로 채운다.
 * 가로는 왼쪽 → 오른쪽, 세로는 아래 → 위가 커지는 쪽
 */
private class LevelBar(c: Context, private val vertical: Boolean) : android.view.View(c) {
    private val d = c.resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var value = 0f
    private var from: Float? = null

    fun set(v: Float, f: Float?) { value = v.coerceIn(0f, 1f); from = f?.coerceIn(0f, 1f); invalidate() }

    override fun onDraw(cv: android.graphics.Canvas) {
        val r = 9 * d; val th = 6 * d
        val len = (if (vertical) height else width) - 2 * r
        val mid = (if (vertical) width else height) / 2f
        fun at(f: Float) = if (vertical) height - r - f * len else r + f * len
        fun seg(a: Float, b: Float, color: Int) {
            paint.color = color
            val lo = minOf(at(a), at(b)); val hi = maxOf(at(a), at(b))
            if (vertical) cv.drawRoundRect(mid - th / 2, lo, mid + th / 2, hi, th / 2, th / 2, paint)
            else cv.drawRoundRect(lo, mid - th / 2, hi, mid + th / 2, th / 2, th / 2, paint)
        }
        seg(0f, 1f, 0x55FFFFFF)
        val start = from
        if (vertical || start == null) seg(0f, value, Color.WHITE)
        else { seg(0f, minOf(start, value), Color.WHITE); if (start != value) seg(start, value, 0xFFFFC107.toInt()) }
        from?.let { f ->
            paint.color = 0xFFFFC107.toInt(); val w = 1.5f * d; val h = 10 * d; val p = at(f)
            if (vertical) cv.drawRect(mid - h, p - w, mid + h, p + w, paint) else cv.drawRect(p - w, mid - h, p + w, mid + h, paint)
        }
        val p = at(value)
        val cx = if (vertical) mid else p; val cy = if (vertical) p else mid
        paint.color = 0x88000000.toInt(); cv.drawCircle(cx, cy, r, paint)
        paint.color = Color.WHITE; cv.drawCircle(cx, cy, r - 1.5f * d, paint)
    }
}
