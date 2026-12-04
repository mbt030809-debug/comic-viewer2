package com.example.comicviewer.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.example.comicviewer.R

/** 화면 구성에 쓰는 공통 도우미 (바텀 시트, 버튼, 목록 행) */
internal fun Activity.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
internal fun Activity.col(id: Int): Int = getColor(id)

internal class SheetParts(val dialog: Dialog, val root: LinearLayout, val subView: TextView, val header: LinearLayout)

internal fun Activity.createSheet(title: String, sub: String?, widthPx: Int, heightPx: Int, headerExtra: View? = null): SheetParts {
    val dlg = Dialog(this, R.style.SheetDialog)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
    root.addView(
        View(this).apply { setBackgroundResource(R.drawable.sheet_grab) },
        LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(10); bottomMargin = dp(4) }
    )
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(6), dp(10), dp(10))
    }
    header.addView(
        TextView(this).apply { text = title; textSize = 20f; setTypeface(null, Typeface.BOLD); setTextColor(col(R.color.txt)); maxLines = 1 },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    )
    val subView = TextView(this).apply {
        textSize = 12f; setTextColor(col(R.color.txt3)); setPadding(dp(10), 0, 0, 0)
        text = sub ?: ""; visibility = if (sub.isNullOrEmpty()) View.GONE else View.VISIBLE
    }
    header.addView(subView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
    if (headerExtra != null) {
        header.addView(headerExtra, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) })
    }
    val close = ImageView(this).apply {
        setImageResource(R.drawable.ic_close); imageTintList = ColorStateList.valueOf(col(R.color.txt2))
        setPadding(dp(10), dp(10), dp(10), dp(10)); setBackgroundResource(R.drawable.bg_icon_btn); contentDescription = "닫기"
        setOnClickListener { dlg.dismiss() }
    }
    header.addView(close, LinearLayout.LayoutParams(dp(40), dp(40)))
    root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    dlg.setContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    dlg.window?.let { w ->
        w.setBackgroundDrawableResource(R.drawable.bg_sheet)
        w.setGravity(Gravity.BOTTOM)
        w.setLayout(minOf(widthPx, dp(560)), heightPx)
        w.setDimAmount(0.55f)
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
    }
    return SheetParts(dlg, root, subView, header)
}

internal fun Activity.emptyState(iconRes: Int, text: String): View {
    val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
    c.addView(ImageView(this).apply { setImageResource(iconRes); imageTintList = ColorStateList.valueOf(col(R.color.txt3)) }, LinearLayout.LayoutParams(dp(44), dp(44)))
    c.addView(
        TextView(this).apply { this.text = text; textSize = 14f; setTextColor(col(R.color.txt3)) },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
    )
    return c
}

internal fun Activity.pillButton(text: String, bgRes: Int, textColor: Int, heightDp: Int = 50, sizeSp: Float = 16f): TextView = TextView(this).apply {
    this.text = text; textSize = sizeSp; setTypeface(null, Typeface.BOLD); setTextColor(textColor); gravity = Gravity.CENTER
    setBackgroundResource(bgRes); isClickable = true; isFocusable = true; minHeight = dp(heightDp); setPadding(dp(18), 0, dp(18), 0)
}

internal class RowHolder(
    val title: TextView,
    val sub: TextView,
    val track: LinearLayout,
    val fill: View,
    val rest: View,
    val delIcon: ImageView,
    val confirm: TextView
)

internal fun Activity.newListRow(withProgress: Boolean): LinearLayout {
    val density = resources.displayMetrics.density
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(12), 0, dp(12)); setBackgroundResource(R.drawable.bg_row)
    }
    val colm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val title = TextView(this).apply {
        textSize = 16f; setTextColor(col(R.color.txt)); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    val sub = TextView(this).apply {
        textSize = 13f; setTextColor(col(R.color.txt2)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    colm.addView(title)
    colm.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
    val track = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; weightSum = 1000f
        visibility = if (withProgress) View.VISIBLE else View.GONE
        background = GradientDrawable().apply { cornerRadius = 2 * density; setColor(col(R.color.surface3)) }
    }
    val fill = View(this).apply { background = GradientDrawable().apply { cornerRadius = 2 * density; setColor(col(R.color.accent)) } }
    val rest = View(this)
    track.addView(fill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
    track.addView(rest, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1000f))
    colm.addView(track, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(8) })
    row.addView(colm, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val cell = FrameLayout(this)
    val del = ImageView(this).apply {
        setImageResource(R.drawable.ic_delete); imageTintList = ColorStateList.valueOf(col(R.color.txt3))
        setPadding(dp(10), dp(10), dp(10), dp(10)); setBackgroundResource(R.drawable.bg_icon_btn); contentDescription = "삭제"
    }
    val confirm = TextView(this).apply {
        text = "삭제"; textSize = 13f; setTypeface(null, Typeface.BOLD); setTextColor(col(R.color.danger))
        gravity = Gravity.CENTER; setBackgroundResource(R.drawable.bg_danger_chip); setPadding(dp(14), 0, dp(14), 0); visibility = View.GONE
    }
    cell.addView(del, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
    cell.addView(confirm, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36), Gravity.CENTER))
    row.addView(cell, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(4) })
    row.tag = RowHolder(title, sub, track, fill, rest, del, confirm)
    return row
}

internal fun bindRowDelete(h: RowHolder, armed: Boolean, onTap: () -> Unit) {
    h.delIcon.visibility = if (armed) View.GONE else View.VISIBLE
    h.confirm.visibility = if (armed) View.VISIBLE else View.GONE
    val tap = View.OnClickListener { onTap() }
    h.delIcon.setOnClickListener(tap)
    h.confirm.setOnClickListener(tap)
}

internal fun Activity.newSheetList(): ListView = ListView(this).apply {
    divider = ColorDrawable(col(R.color.outline)); dividerHeight = 1
    setSelector(android.R.color.transparent); overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false
    setPadding(dp(16), 0, dp(10), dp(12)); clipToPadding = false; setFooterDividersEnabled(false)
}
