package com.example.comicviewer.video

import android.content.Context
import android.view.MotionEvent
import kotlin.math.hypot

/**
 * 두 손가락 벌리기/오므리기: 두 손가락 사이 거리가 처음보다 [RATIO]배 이상, [MIN_DP]dp 이상 변하면 그 방향으로 정하고,
 * 손가락을 모두 뗄 때 [onPinch](벌림이면 true, 두 손가락이 처음 닿은 가운데 좌표). 세 손가락 이상이면 무시
 */
class Pinch(ctx: Context, private val onPinch: (out: Boolean, x: Float, y: Float) -> Unit) {
    private val min = MIN_DP * ctx.resources.displayMetrics.density
    private var d0 = 0f; private var mx = 0f; private var my = 0f
    private var active = false
    private var dir = 0 // 0=아직 1=벌림 -1=오므림

    private fun dist(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))

    fun onTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { active = false; dir = 0 }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2 && dir == 0) {
                d0 = dist(e); mx = (e.getX(0) + e.getX(1)) / 2; my = (e.getY(0) + e.getY(1)) / 2; active = true
            } else active = false
            MotionEvent.ACTION_MOVE -> if (active && dir == 0 && e.pointerCount == 2) {
                val d = dist(e)
                if (d >= d0 * RATIO && d - d0 >= min) dir = 1
                else if (d * RATIO <= d0 && d0 - d >= min) dir = -1
            }
            MotionEvent.ACTION_UP -> { if (active && dir != 0) onPinch(dir > 0, mx, my); active = false }
            MotionEvent.ACTION_CANCEL -> active = false
        }
    }

    companion object {
        const val RATIO = 1.4f
        const val MIN_DP = 40f
    }
}
