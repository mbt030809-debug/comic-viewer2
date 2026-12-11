package com.example.comicviewer.controls

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import kotlin.math.abs

/**
 * [controls] 화면 위에 떠 있는 버튼(자동·아래로·영상): 크기·투명도·위치, 드래그 배치, 편집 모드 표시.
 * 아래로 버튼 꾹 누르기 = 연속 스크롤(스크롤 자체는 reader가 함).
 */
class FloatButtons(private val a: MainActivity) {
    var editMode = false
    var videoPicked = false  // 영상을 탭해야 ▶ 버튼 표시 (편집 모드에서는 위치 지정용으로 항상 표시)

    private fun btns(): List<View> = listOf(R.id.autoBtn, R.id.downBtn, R.id.videoBtn).map { a.findViewById<View>(it) }

    fun applyBtnSize() {
        val px = (a.prefs.btnSize * a.density).toInt()
        btns().forEach { v ->
            val lp = v.layoutParams
            if (lp.width != px || lp.height != px) { lp.width = px; lp.height = px; v.layoutParams = lp }
            if (v is ImageView) { val pd = (px * 0.17f).toInt(); v.setPadding(pd, pd, pd, pd) }
        }
        a.findViewById<View>(R.id.btnLayer).post { placeBtns() }
    }

    private fun placeBtns() {
        val layer = a.findViewById<View>(R.id.btnLayer)
        val w = layer.width.toFloat(); val h = layer.height.toFloat()
        if (w <= 0f) return
        val size = a.prefs.btnSize * a.density
        val startY = (h - btns().size * (size + 2 * a.density)) / 2f
        btns().forEachIndexed { i, v ->
            val (fx, fy) = a.prefs.getBtnPos(a.resources.getResourceEntryName(v.id))
            val x = if (fx >= 0f) fx * w else w - size - 40 * a.density
            val y = if (fy >= 0f) fy * h else startY + i * (size + 2 * a.density)
            v.x = x.coerceIn(0f, (w - size).coerceAtLeast(0f))
            v.y = y.coerceIn(0f, (h - size).coerceAtLeast(0f))
        }
    }

    fun applyEditVisual() {
        a.findViewById<View>(R.id.videoBtn).visibility = if (videoPicked || editMode) View.VISIBLE else View.GONE
        btns().forEach { it.setBackgroundResource(if (editMode) R.drawable.bg_edit else 0) }
        a.findViewById<View>(R.id.editBtn).isSelected = editMode
    }

    @SuppressLint("ClickableViewAccessibility")
    fun init() {
        val layer = a.findViewById<View>(R.id.btnLayer)
        layer.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
            if (r - l != orr - ol) placeBtns()
            else if (b - t != ob - ot) btns().forEach { v -> v.y = v.y.coerceIn(0f, ((b - t) - v.height).toFloat().coerceAtLeast(0f)) }
        }
        val slop = ViewConfiguration.get(a).scaledTouchSlop
        btns().forEach { v ->
            var offX = 0f; var offY = 0f; var downX = 0f; var downY = 0f
            var held = false; var cancelled = false
            val holdStart = Runnable { held = true; v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); a.reader.startHold() }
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
                                a.prefs.setBtnPos(a.resources.getResourceEntryName(view.id), view.x / layer.width, view.y / layer.height)
                            }
                        }
                    }
                    return@setOnTouchListener true
                }
                if (view.id == R.id.downBtn) {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { held = false; cancelled = false; downX = e.rawX; downY = e.rawY; a.appHandler.postDelayed(holdStart, 400) }
                        MotionEvent.ACTION_MOVE -> if (!held && (abs(e.rawX - downX) > slop * 3 || abs(e.rawY - downY) > slop * 3)) {
                            cancelled = true; a.appHandler.removeCallbacks(holdStart)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            a.appHandler.removeCallbacks(holdStart)
                            if (held) { a.reader.stopHold(); held = false }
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

    fun resetPositions() {
        a.prefs.clearBtnPositions()
        placeBtns()
    }

    fun applyAlpha() { btns().forEach { it.alpha = a.prefs.btnAlpha / 100f } }
}
