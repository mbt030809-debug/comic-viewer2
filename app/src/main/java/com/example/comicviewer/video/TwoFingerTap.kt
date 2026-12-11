package com.example.comicviewer.video

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs

/** 두 손가락으로 동시에 톡: 거의 같이 닿고, 움직이지 않고, 짧게 뗐을 때 두 손가락 가운데 좌표로 [onTap] */
class TwoFingerTap(ctx: Context, private val onTap: (Float, Float) -> Unit) {
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop * 2
    private var downAt = 0L
    private var ok = false
    private var two = false
    private val sx = FloatArray(2)
    private val sy = FloatArray(2)

    fun onTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downAt = e.eventTime; ok = true; two = false; sx[0] = e.x; sy[0] = e.y }
            MotionEvent.ACTION_POINTER_DOWN ->
                if (e.pointerCount == 2 && e.eventTime - downAt < 200) { two = true; sx[1] = e.getX(1); sy[1] = e.getY(1) } else ok = false
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 2 && two) for (i in 0..1)
                if (abs(e.getX(i) - sx[i]) > slop || abs(e.getY(i) - sy[i]) > slop) ok = false
            MotionEvent.ACTION_UP -> {
                if (ok && two && e.eventTime - downAt < 400) onTap((sx[0] + sx[1]) / 2, (sy[0] + sy[1]) / 2)
                ok = false
            }
            MotionEvent.ACTION_CANCEL -> ok = false
        }
    }
}
