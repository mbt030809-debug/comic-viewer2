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

    private class Chip(val id: Long, val view: View, val label: TextView)

    private val chips = ArrayList<Chip>() // 지금 그려져 있는 칩(탭 순서대로)
    private var drawnActive = 0L
    private var drawnUi = 0

    /** 탭 구성(탭·순서·활성 탭)이나 테마가 바뀌면 새로 그리고, 글자만 바뀌면 그 칩의 글자만 고친다 */
    fun render() {
        val tabs = a.tabStore.tabs
        val activeId = a.tabStore.activeId
        val ui = a.resources.configuration.uiMode
        if (activeId == drawnActive && ui == drawnUi && tabs.size == chips.size && tabs.indices.all { tabs[it].id == chips[it].id }) {
            var changed = false
            tabs.forEachIndexed { i, t ->
                val s = t.label()
                if (chips[i].label.text.toString() != s) { chips[i].label.text = s; changed = true }
            }
            if (changed) scrollToActive()
            return
        }
        drawnActive = activeId
        drawnUi = ui
        chips.clear()
        row.removeAllViews()
        val multi = tabs.size > 1
        tabs.forEach { t ->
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
            chips.add(Chip(t.id, chip, label))
        }
        scrollToActive()
    }

    private fun scrollToActive() {
        chips.firstOrNull { it.id == drawnActive }?.view?.let { c -> scroll.post { scroll.smoothScrollTo((c.left - a.dp(24)).coerceAtLeast(0), 0) } }
    }

    private fun switchTo(id: Long) {
        a.tabStore.select(id) ?: return
        render()
        a.webs.show(id)
    }

    fun add() {
        val t = a.tabStore.add()
        render()
        a.webs.show(t.id)
        a.urlBar.input.requestFocus()
    }

    private fun closeTab(id: Long) {
        val wasActive = a.tabStore.remove(id)
        render()
        if (wasActive) a.webs.show(a.tabStore.activeId)
        a.webs.close(id)
    }
}
