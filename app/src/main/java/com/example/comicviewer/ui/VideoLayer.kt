package com.example.comicviewer.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 영상 전체화면 컨테이너. 좌우 드래그를 가로채 탐색(±초)으로 처리하고,
 * 탭 등 나머지 터치는 영상 페이지의 자체 컨트롤로 그대로 전달한다.
 */
class VideoLayer(context: Context, private val onSeek: (Int) -> Unit) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val label = TextView(context).apply {
        setTextColor(Color.WHITE); textSize = 28f; setShadowLayer(8f, 0f, 0f, Color.BLACK)
        visibility = GONE
    }
    private var downX = 0f; private var downY = 0f
    private var dragging = false
    private var sec = 0

    init { addView(label, LayoutParams(-2, -2, Gravity.CENTER)) }

    private fun secFor(dx: Float) = (dx / width * 120f).toInt()

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> if (!dragging && e.pointerCount == 1) {
                val dx = e.x - downX; val dy = e.y - downY
                if (abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) dragging = true
            }
        }
        return dragging
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) {
                sec = secFor(e.x - downX)
                label.text = (if (sec >= 0) "+" else "") + sec + "s"; label.visibility = VISIBLE
            }
            MotionEvent.ACTION_UP -> { if (dragging && sec != 0) onSeek(sec); reset() }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }

    private fun reset() { dragging = false; sec = 0; label.visibility = GONE }
}
