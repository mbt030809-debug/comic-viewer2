package com.example.comicviewer.data

import android.content.Context
import android.content.SharedPreferences

/** SharedPreferences("cv") 기반 앱 설정 저장소. 기존 키 이름을 그대로 유지한다. */
class AppPrefs(context: Context) {
    val raw: SharedPreferences = context.getSharedPreferences("cv", Context.MODE_PRIVATE)

    var lastUrl: String?
        get() = raw.getString("last", null)
        set(v) = raw.edit().putString("last", v).apply()

    var two: Boolean
        get() = raw.getBoolean("two", false)
        set(v) = raw.edit().putBoolean("two", v).apply()

    var rtl: Boolean
        get() = raw.getBoolean("rtl", false)
        set(v) = raw.edit().putBoolean("rtl", v).apply()

    var gap: Int
        get() = raw.getInt("gap", 8)
        set(v) = raw.edit().putInt("gap", v).apply()

    var keepOn: Boolean
        get() = raw.getBoolean("keepOn", true)
        set(v) = raw.edit().putBoolean("keepOn", v).apply()

    var autoPageMode: Boolean
        get() = raw.getBoolean("autoPage", false)
        set(v) = raw.edit().putBoolean("autoPage", v).apply()

    var autoWait: Int
        get() = raw.getInt("autoWait", 30)
        set(v) = raw.edit().putInt("autoWait", v).apply()

    var autoWaitScale: Boolean
        get() = raw.getBoolean("autoWaitScale", false)
        set(v) = raw.edit().putBoolean("autoWaitScale", v).apply()

    var autoWaitMin: Int
        get() = raw.getInt("autoWaitMin", 5)
        set(v) = raw.edit().putInt("autoWaitMin", v).apply()

    var calmMode: Boolean
        get() = raw.getBoolean("calm", false)
        set(v) = raw.edit().putBoolean("calm", v).apply()

    var nextWait: Int
        get() = raw.getInt("nextWait", 20)
        set(v) = raw.edit().putInt("nextWait", v).apply()

    var autoNext: Boolean
        get() = raw.getBoolean("autoNext", true)
        set(v) = raw.edit().putBoolean("autoNext", v).apply()

    var foldAutoTwo: Boolean
        get() = raw.getBoolean("foldTwo", false)
        set(v) = raw.edit().putBoolean("foldTwo", v).apply()

    var smoothMs: Int
        get() = raw.getInt("ms", 500)
        set(v) = raw.edit().putInt("ms", v).apply()

    var pageRatio: Int
        get() = raw.getInt("ratio", 95)
        set(v) = raw.edit().putInt("ratio", v).apply()

    var pageRatio2: Int
        get() = raw.getInt("ratio2", 100)
        set(v) = raw.edit().putInt("ratio2", v).apply()

    /** 영상 전체화면 방향: 0=가로 고정, 1=세로 고정, 2=자동 회전 */
    var videoOrient: Int
        get() = raw.getInt("videoOrient", 0)
        set(v) = raw.edit().putInt("videoOrient", v).apply()

    var btnSize: Int
        get() = raw.getInt("btnSize", 52)
        set(v) = raw.edit().putInt("btnSize", v).apply()

    var holdSpeed: Int
        get() = raw.getInt("holdSpeed", 800)
        set(v) = raw.edit().putInt("holdSpeed", v).apply()

    var snapImg: Boolean
        get() = raw.getBoolean("snapImg", false)
        set(v) = raw.edit().putBoolean("snapImg", v).apply()

    var colorTol: Int
        get() = raw.getInt("colorTol", 8)
        set(v) = raw.edit().putInt("colorTol", v).apply()

    var ignorePct: Int
        get() = raw.getInt("ignorePct", 30)
        set(v) = raw.edit().putInt("ignorePct", v).apply()

    var stopBottomPct: Int
        get() = raw.getInt("stopBottomPct", 5)
        set(v) = raw.edit().putInt("stopBottomPct", v).apply()

    var skipTopPct: Int
        get() = raw.getInt("skipTopPct", 10)
        set(v) = raw.edit().putInt("skipTopPct", v).apply()

    var skipBand: Boolean
        get() = raw.getBoolean("skipBand", true)
        set(v) = raw.edit().putBoolean("skipBand", v).apply()

    var blackL: Int
        get() = raw.getInt("blackL", 0)
        set(v) = raw.edit().putInt("blackL", v).apply()

    var blackW: Int
        get() = raw.getInt("blackW", 100)
        set(v) = raw.edit().putInt("blackW", v).apply()

    var blackH: Int
        get() = raw.getInt("blackH", 60)
        set(v) = raw.edit().putInt("blackH", v).apply()

    var btnAlpha: Int
        get() = raw.getInt("alpha", 70)
        set(v) = raw.edit().putInt("alpha", v).apply()

    var autoSpeed: Int
        get() = raw.getInt("speed", 120)
        set(v) = raw.edit().putInt("speed", v).apply()

    fun getImgScale(expanded: Boolean): Int = raw.getInt(if (expanded) "scale_e" else "scale_c", 100)
    fun setImgScale(expanded: Boolean, v: Int) = raw.edit().putInt(if (expanded) "scale_e" else "scale_c", v).apply()

    fun getBtnPos(entryName: String): Pair<Float, Float> =
        raw.getFloat("bx_$entryName", -1f) to raw.getFloat("by_$entryName", -1f)

    fun setBtnPos(entryName: String, fx: Float, fy: Float) {
        raw.edit().putFloat("bx_$entryName", fx).putFloat("by_$entryName", fy).apply()
    }

    fun clearBtnPositions() {
        val ed = raw.edit()
        raw.all.keys.filter { it.startsWith("bx_") || it.startsWith("by_") }.forEach { ed.remove(it) }
        ed.apply()
    }
}
