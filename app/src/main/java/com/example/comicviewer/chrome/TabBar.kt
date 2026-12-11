package com.example.comicviewer.chrome

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import com.example.comicviewer.ui.col
import com.example.comicviewer.ui.dp

/** [chrome] 멀티 탭 바: 탭 칩 그리기, 전환·추가·닫기 */
class TabBar(private val a: MainActivity) {
    private val scroll: HorizontalScrollView by lazy { a.findViewById<HorizontalScrollView>(R.id.tabScroll) }
    private val row: LinearLayout by lazy { a.findViewById<LinearLayout>(R.id.tabRow) }

    fun render() {
        row.removeAllViews()
        val activeId = a.tabStore.activeId
        val multi = a.tabStore.tabs.size > 1
        var activeChip: View? = null
        a.tabStore.tabs.forEach { t ->
            val isAct = t.id == activeId
            val chip = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isAct) R.drawable.bg_btn_small_accent else R.drawable.bg_field_small)
                setPadding(a.dp(11), 0, if (multi) a.dp(4) else a.dp(11), 0)
                isClickable = true; isFocusable = true
                setOnClickListener { if (!isAct) switchTo(t.id) }
            }
            val label = TextView(a).apply {
                text = t.label()
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = a.dp(128)
                setTextColor(a.col(if (isAct) R.color.on_accent else R.color.txt2))
                if (isAct) setTypeface(null, Typeface.BOLD)
            }
            chip.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            if (multi) {
                val close = ImageView(a).apply {
                    setImageResource(R.drawable.ic_close)
                    imageTintList = ColorStateList.valueOf(a.col(if (isAct) R.color.on_accent else R.color.txt3))
                    setPadding(a.dp(5), a.dp(5), a.dp(5), a.dp(5))
                    contentDescription = "탭 닫기"
                    setOnClickListener { closeTab(t.id) }
                }
                chip.addView(close, LinearLayout.LayoutParams(a.dp(24), a.dp(24)).apply { marginStart = a.dp(2) })
            }
            row.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(24)).apply { marginEnd = a.dp(5) })
            if (isAct) activeChip = chip
        }
        activeChip?.let { c -> scroll.post { scroll.smoothScrollTo((c.left - a.dp(24)).coerceAtLeast(0), 0) } }
    }

    private fun switchTo(id: Long) {
        a.history.savePosNow(sync = true)
        val t = a.tabStore.select(id) ?: return
        render()
        a.urlBar.go(t.url)
    }

    fun add() {
        a.history.savePosNow(sync = true)
        val t = a.tabStore.add()
        render()
        a.urlBar.go(t.url)
        a.urlBar.input.requestFocus()
    }

    private fun closeTab(id: Long) {
        val wasActive = a.tabStore.remove(id)
        render()
        if (wasActive) a.urlBar.go(a.tabStore.active.url)
    }
}
