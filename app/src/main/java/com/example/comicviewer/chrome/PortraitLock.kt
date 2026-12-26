package com.example.comicviewer.chrome

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Surface

/**
 * 웹툰 세로보기 고정(접은 화면·펼친 화면 모두).
 * - 접은 화면: 세로 요청이 그대로 통한다.
 * - 펼친 화면: 큰 화면은 앱의 세로 요청을 무시하지만 "지금 방향 유지"(LOCKED)는 지킨다. 그래서 화면이 세로일 때 LOCKED 로 붙잡는다.
 *   가로로 든 채 켜면 세로 요청을 해 두고(시스템이 가운데 세로 영역에 표시), 화면이 세로가 되는 순간 붙잡는다.
 * 접고 펼치거나 화면이 돌 때마다 다시 정한다. [busy] = 영상 전체화면이 방향을 정하는 중(건드리지 않음)
 */
class PortraitLock(private val act: Activity, private val on: () -> Boolean, private val busy: () -> Boolean) {
    private val dm = act.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    @Suppress("DEPRECATION")
    private val display get() = act.windowManager.defaultDisplay

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { if (id == display.displayId) apply() }
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
    }

    fun start() { dm.registerDisplayListener(listener, Handler(Looper.getMainLooper())); apply() }
    fun stop() = dm.unregisterDisplayListener(listener)

    fun apply() {
        if (busy()) return
        val d = display
        val m = d.mode // 앱이 좁은 영역에 표시될 때도 실제 화면 크기를 준다(돌리기 전 기준)
        val want = decide(on(), m.physicalWidth, m.physicalHeight, d.rotation, act.resources.displayMetrics.density)
        if (act.requestedOrientation != want) act.requestedOrientation = want
    }

    companion object {
        /** [w]·[h] = 돌리기 전 화면 픽셀, [rotation] = Surface.ROTATION_* */
        fun decide(on: Boolean, w: Int, h: Int, rotation: Int, density: Float): Int {
            if (!on) return ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            val turned = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
            val portrait = if (turned) w >= h else h >= w
            val large = minOf(w, h) / density >= 600f
            return if (large && portrait) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
}
