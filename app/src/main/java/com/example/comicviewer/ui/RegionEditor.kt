package com.example.comicviewer.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.comicviewer.R
import com.example.comicviewer.data.AppPrefs

/** 단색 판정 영역 편집기 오버레이 */
class RegionEditor(
    private val activity: Activity,
    private val prefs: AppPrefs,
    private val onSaved: () -> Unit
) {
    private var scrim: View? = null

    val isOpen: Boolean get() = scrim != null

    fun close(): Boolean {
        val v = scrim ?: return false
        (v.parent as? ViewGroup)?.removeView(v)
        scrim = null
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show(root: FrameLayout, web: WebView, insetL: Int, insetR: Int, bottomNavInset: Int) {
        close()
        val density = activity.resources.displayMetrics.density
        val lpw = web.layoutParams as android.view.ViewGroup.MarginLayoutParams
        val webL = lpw.leftMargin.toFloat()
        val fullW = web.width.toFloat().coerceAtLeast(1f)
        val webW = if (prefs.two) (fullW - prefs.gap * density) / 2f else fullW

        val overlay = FrameLayout(activity).apply {
            setBackgroundColor(activity.col(R.color.scrim))
            isClickable = true
            elevation = 30f
            clipChildren = false
        }
        val rect = FrameLayout(activity).apply {
            clipChildren = false
            background = GradientDrawable().apply {
                cornerRadius = 6 * density
                setColor(0x29A67B5B)
                setStroke((2 * density).toInt(), activity.col(R.color.accent))
            }
        }
        val minPx = 20 * density
        var rl = webL + webW * prefs.blackL / 100f
        var rw = webW * prefs.blackW / 100f
        var rh = prefs.blackH * density
        var rt = (root.height - rh) / 2f
        var infoRef: TextView? = null

        fun apply() {
            val lp = FrameLayout.LayoutParams(rw.toInt(), rh.toInt())
            lp.leftMargin = rl.toInt()
            lp.topMargin = rt.toInt()
            rect.layoutParams = lp
            infoRef?.text = "${((rl - webL) / webW * 100).toInt().coerceIn(0, 100)}% · ${(rw / webW * 100).toInt().coerceIn(0, 100)}% · ${(rh / density).toInt()}dp"
        }

        fun clamp() {
            rw = rw.coerceIn(minPx, webW)
            rh = rh.coerceIn(minPx, root.height.toFloat().coerceAtLeast(minPx))
            rl = rl.coerceIn(webL, (webL + webW - rw).coerceAtLeast(webL))
            rt = rt.coerceIn(0f, (root.height - rh).coerceAtLeast(0f))
        }

        clamp()
        overlay.addView(rect)
        apply()

        val hs = (44 * density).toInt()
        fun drag(v: View, onMove: (dx: Float, dy: Float, l: Float, t: Float, w: Float, h: Float) -> Unit) {
            var sx = 0f; var sy = 0f; var l0 = 0f; var t0 = 0f; var w0 = 0f; var h0 = 0f
            v.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; l0 = rl; t0 = rt; w0 = rw; h0 = rh }
                    MotionEvent.ACTION_MOVE -> { onMove(e.rawX - sx, e.rawY - sy, l0, t0, w0, h0); clamp(); apply() }
                }
                true
            }
        }

        drag(rect) { dx, dy, l, t, _, _ -> rl = l + dx; rt = t + dy }
        listOf("nw", "ne", "sw", "se").forEach { c ->
            val h = View(activity).apply {
                val dot = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFFFFFFF.toInt())
                    setStroke((3 * density).toInt(), activity.col(R.color.accent))
                }
                background = InsetDrawable(dot, (11 * density).toInt())
            }
            val lp = FrameLayout.LayoutParams(hs, hs)
            lp.gravity = (if (c[0] == 'n') Gravity.TOP else Gravity.BOTTOM) or (if (c[1] == 'w') Gravity.START else Gravity.END)
            lp.leftMargin = -hs / 3; lp.rightMargin = -hs / 3; lp.topMargin = -hs / 3; lp.bottomMargin = -hs / 3
            rect.addView(h, lp)
            drag(h) { dx, dy, l, t, w, hh ->
                if (c[1] == 'e') rw = w + dx else { val r = l + w; rl = (l + dx).coerceIn(webL, maxOf(webL, r - minPx)); rw = r - rl }
                if (c[0] == 's') rh = hh + dy else { val b = t + hh; rt = (t + dy).coerceIn(0f, maxOf(0f, b - minPx)); rh = b - rt }
            }
        }

        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_menu_card)
            setPadding(activity.dp(16), activity.dp(8), activity.dp(8), activity.dp(8))
        }
        val info = TextView(activity).apply {
            setTextColor(activity.col(R.color.txt2)); textSize = 14f; gravity = Gravity.CENTER_VERTICAL
        }
        infoRef = info
        apply()
        bar.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(
            activity.pillButton("취소", R.drawable.bg_btn_small_tonal, activity.col(R.color.txt), 40, 14f).apply {
                setOnClickListener { close() }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(40)).apply { marginEnd = activity.dp(6) }
        )
        bar.addView(
            activity.pillButton("확인", R.drawable.bg_btn_small_accent, activity.col(R.color.on_accent), 40, 14f).apply {
                setOnClickListener {
                    prefs.blackL = ((rl - webL) / webW * 100f).toInt().coerceIn(0, 90)
                    prefs.blackW = (rw / webW * 100f).toInt().coerceIn(10, 100)
                    prefs.blackH = (rh / density).toInt().coerceIn(10, 300)
                    onSaved()
                    close()
                    Toast.makeText(activity, "영역 ${prefs.blackL}% · ${prefs.blackW}% · ${prefs.blackH}dp", Toast.LENGTH_SHORT).show()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(40))
        )
        overlay.addView(
            bar,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = activity.dp(10) + insetL
                rightMargin = activity.dp(10) + insetR
                bottomMargin = activity.dp(10) + bottomNavInset
            }
        )
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        scrim = overlay
    }
}
