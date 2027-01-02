package com.example.comicviewer.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.example.comicviewer.R
import com.example.comicviewer.data.AppPrefs
import com.example.comicviewer.data.ViewerStore
import com.example.comicviewer.domain.BypassProxy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 기록, 북마크, 설정 바텀 시트 UI */
object Sheets {
    private fun listSheetHeight(activity: Activity, rootHeight: Int, rows: Int, rowDp: Int): Int =
        minOf((rootHeight * 0.78f).toInt(), maxOf(activity.dp(260), activity.dp(86) + rows * activity.dp(rowDp) + activity.dp(12)))

    fun showHistory(
        activity: Activity,
        store: ViewerStore,
        handler: Handler,
        sheetWidth: Int,
        rootHeight: Int,
        onOpenUrl: (String) -> Unit
    ): Dialog {
        val l = store.loadSeries().sortedByDescending { it.time }.toMutableList()
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.KOREA)
        val ui = activity.createSheet("기록", if (l.isEmpty()) null else "${l.size}개", sheetWidth, listSheetHeight(activity, rootHeight, l.size, 78))
        val dlg = ui.dialog
        fun empty() = ui.root.addView(activity.emptyState(R.drawable.ic_history, "기록 없음"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (l.isEmpty()) { empty(); dlg.show(); return dlg }

        var armed: String? = null
        val list = activity.newSheetList()
        val ad = object : BaseAdapter() {
            override fun getCount() = l.size
            override fun getItem(i: Int) = l[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, cv: View?, p: ViewGroup): View {
                val s = l[i]
                val row = (cv as? LinearLayout) ?: activity.newListRow(true)
                val h = row.tag as RowHolder
                h.title.text = s.name
                h.sub.text = "${s.last}화까지 · 최대 ${s.max}화 · ${fmt.format(Date(s.time))}"
                val r = if (s.max > 0) (s.last.toFloat() / s.max).coerceIn(0f, 1f) else 0f
                (h.fill.layoutParams as LinearLayout.LayoutParams).weight = r * 1000f
                (h.rest.layoutParams as LinearLayout.LayoutParams).weight = 1000f - r * 1000f
                h.track.requestLayout()
                bindRowDelete(h, armed == s.key) {
                    if (armed == s.key) {
                        val all = store.loadSeries(); all.removeAll { it.key == s.key }; store.saveSeries(all)
                        l.remove(s); armed = null; notifyDataSetChanged()
                        ui.subView.text = if (l.isEmpty()) "" else "${l.size}개"
                        ui.subView.visibility = if (l.isEmpty()) View.GONE else View.VISIBLE
                        if (l.isEmpty()) { ui.root.removeView(list); empty() }
                    } else {
                        armed = s.key; notifyDataSetChanged()
                        handler.postDelayed({ if (dlg.isShowing && armed == s.key) { armed = null; notifyDataSetChanged() } }, 3000)
                    }
                }
                return row
            }
        }
        list.adapter = ad
        list.setOnItemClickListener { _, _, i, _ ->
            if (armed != null) { armed = null; ad.notifyDataSetChanged(); return@setOnItemClickListener }
            if (l[i].url.isNotEmpty()) { dlg.dismiss(); onOpenUrl(l[i].url) }
            else Toast.makeText(activity, "저장된 주소 없음", Toast.LENGTH_SHORT).show()
        }
        ui.root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dlg.show()
        return dlg
    }

    fun showBookmarks(
        activity: Activity,
        store: ViewerStore,
        handler: Handler,
        sheetWidth: Int,
        rootHeight: Int,
        currentUrl: () -> String?,
        currentTitle: () -> String?,
        onOpenUrl: (String) -> Unit
    ): Dialog {
        val list = store.loadBookmarks()
        val addBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(12), 0, activity.dp(16), 0)
            setBackgroundResource(R.drawable.bg_btn_container); isClickable = true; isFocusable = true
            addView(
                ImageView(context).apply { setImageResource(R.drawable.ic_add); imageTintList = ColorStateList.valueOf(activity.col(R.color.accent)) },
                LinearLayout.LayoutParams(activity.dp(20), activity.dp(20))
            )
            addView(
                TextView(context).apply { text = "현재 페이지"; textSize = 14f; setTypeface(null, Typeface.BOLD); setTextColor(activity.col(R.color.accent)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = activity.dp(6) }
            )
        }
        val ui = activity.createSheet("북마크", null, sheetWidth, listSheetHeight(activity, rootHeight, maxOf(list.size, 3), 66), addBtn)
        (addBtn.layoutParams as LinearLayout.LayoutParams).height = activity.dp(44)
        val dlg = ui.dialog
        var armed: Int? = null
        val listView = activity.newSheetList()
        val emptyView = activity.emptyState(R.drawable.ic_bookmark, "북마크 없음")
        fun refreshEmpty() {
            emptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        }
        val ad = object : BaseAdapter() {
            override fun getCount() = list.size
            override fun getItem(i: Int) = list[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, cv: View?, p: ViewGroup): View {
                val b = list[i]
                val row = (cv as? LinearLayout) ?: activity.newListRow(false)
                val h = row.tag as RowHolder
                h.title.text = b.first
                h.sub.text = try { Uri.parse(b.second).host ?: b.second } catch (_: Exception) { b.second }
                bindRowDelete(h, armed == i) {
                    if (armed == i) {
                        list.removeAt(i); store.saveBookmarks(list); armed = null; notifyDataSetChanged(); refreshEmpty()
                    } else {
                        armed = i; notifyDataSetChanged()
                        handler.postDelayed({ if (dlg.isShowing && armed == i) { armed = null; notifyDataSetChanged() } }, 3000)
                    }
                }
                return row
            }
        }
        listView.adapter = ad
        listView.setOnItemClickListener { _, _, i, _ ->
            if (armed != null) { armed = null; ad.notifyDataSetChanged(); return@setOnItemClickListener }
            dlg.dismiss(); onOpenUrl(list[i].second)
        }
        addBtn.setOnClickListener {
            val u = currentUrl() ?: return@setOnClickListener
            val t = currentTitle()?.takeIf { it.isNotBlank() } ?: u
            val parsed = ViewerStore.parseTitle(t)
            val label = parsed?.let { (n, e) -> "$n ${e}화" } ?: t
            val key = parsed?.let { ViewerStore.norm(it.first) }
            val idx = list.indexOfFirst { b -> b.second == u || (key != null && ViewerStore.parseTitle(b.first)?.let { ViewerStore.norm(it.first) } == key) }
            val at = if (idx >= 0) {
                list[idx] = label to u; Toast.makeText(activity, "덮어씀 · $label", Toast.LENGTH_SHORT).show(); idx
            } else {
                list.add(label to u); Toast.makeText(activity, "추가 · $label", Toast.LENGTH_SHORT).show(); list.size - 1
            }
            store.saveBookmarks(list); armed = null; ad.notifyDataSetChanged(); refreshEmpty(); listView.setSelection(at)
        }
        ui.root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        ui.root.addView(emptyView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        refreshEmpty()
        dlg.show()
        return dlg
    }

    class SettingsCallbacks(
        val expanded: Boolean,
        val onScaleChanged: () -> Unit,
        val onKeepOnChanged: () -> Unit,
        val onCalmChanged: () -> Unit,
        val onSnapEnabled: () -> Unit,
        val onAutoModeChanged: () -> Unit,
        val onColorTolChanged: () -> Unit,
        val onOpenRegionEditor: () -> Unit,
        val onBtnSizeChanged: () -> Unit,
        val onBtnAlphaChanged: () -> Unit,
        val onResetBtns: () -> Unit,
        val onVideoOrientChanged: () -> Unit,
        val onOpenAdBlocker: () -> Unit,
        val onDismiss: (needReload: Boolean, needInject: Boolean) -> Unit
    )

    fun showSettings(
        activity: Activity,
        prefs: AppPrefs,
        sheetWidth: Int,
        rootHeight: Int,
        cb: SettingsCallbacks
    ): Dialog {
        var needInject = false
        var needReload = false
        val ver = try { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName } catch (_: Exception) { "" }
        val ui = activity.createSheet("설정", "v$ver", sheetWidth, (rootHeight * 0.84f).toInt())
        val dlg = ui.dialog
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(14), activity.dp(4), activity.dp(14), activity.dp(8))
        }
        var cur: LinearLayout = box
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun tint(c: Int) = ColorStateList.valueOf(c)

        fun divider() {
            cur.addView(
                View(activity).apply { setBackgroundResource(R.drawable.bg_divider) },
                LinearLayout.LayoutParams(match, 1).apply { topMargin = activity.dp(4); bottomMargin = activity.dp(4) }
            )
        }

        /** 연관 설정을 하나의 둥근 카드로 묶는 접이식 그룹 */
        fun group(t: String, icon: Int, open: Boolean = false, body: () -> Unit) {
            val card = column().apply { setBackgroundResource(R.drawable.bg_menu_card) }
            val c = column().apply {
                visibility = if (open) View.VISIBLE else View.GONE
                setPadding(activity.dp(12), 0, activity.dp(12), activity.dp(10))
            }
            val chev = ImageView(activity).apply {
                setImageResource(R.drawable.ic_chevron); imageTintList = tint(activity.col(R.color.txt3)); rotation = if (open) 180f else 0f
            }
            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(activity.dp(14), 0, activity.dp(12), 0); minimumHeight = activity.dp(54)
                isClickable = true; isFocusable = true; setBackgroundResource(R.drawable.bg_row)
                addView(ImageView(context).apply { setImageResource(icon); imageTintList = tint(activity.col(R.color.accent)) }, LinearLayout.LayoutParams(activity.dp(22), activity.dp(22)))
                addView(TextView(context).apply { text = t; textSize = 15.5f; setTypeface(null, Typeface.BOLD); setTextColor(activity.col(R.color.txt)) }, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = activity.dp(12) })
                addView(chev, LinearLayout.LayoutParams(activity.dp(22), activity.dp(22)))
                setOnClickListener {
                    val show = c.visibility != View.VISIBLE; c.visibility = if (show) View.VISIBLE else View.GONE
                    chev.animate().rotation(if (show) 180f else 0f).setDuration(180).start()
                }
            }
            card.addView(head, LinearLayout.LayoutParams(match, wrap))
            card.addView(c, LinearLayout.LayoutParams(match, wrap))
            box.addView(card, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = activity.dp(10) })
            cur = c; body(); cur = box
        }

        fun sub(show: Boolean, body: () -> Unit): LinearLayout {
            val inner = column()
            val outer = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(activity.dp(10), 0, 0, activity.dp(4))
                visibility = if (show) View.VISIBLE else View.GONE
            }
            outer.addView(View(activity).apply { setBackgroundResource(R.drawable.bg_sub_line) }, LinearLayout.LayoutParams(activity.dp(2), match).apply { topMargin = activity.dp(6); bottomMargin = activity.dp(6) })
            outer.addView(inner, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = activity.dp(12) })
            val prev = cur; prev.addView(outer); cur = inner; body(); cur = prev
            return outer
        }

        fun sw(t: String, v: Boolean, f: (Boolean) -> Unit): Switch {
            val s = Switch(activity).apply {
                setThumbDrawable(activity.getDrawable(R.drawable.switch_thumb))
                setTrackDrawable(activity.getDrawable(R.drawable.switch_track))
                showText = false; isChecked = v; setOnCheckedChangeListener { _, c -> f(c) }
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = activity.dp(48); setPadding(activity.dp(4), 0, activity.dp(2), 0)
                isClickable = true; isFocusable = true; setBackgroundResource(R.drawable.bg_row); setOnClickListener { s.toggle() }
            }
            row.addView(TextView(activity).apply { text = t; textSize = 14.5f; setTextColor(activity.col(R.color.txt)) }, LinearLayout.LayoutParams(0, wrap, 1f))
            row.addView(s, LinearLayout.LayoutParams(wrap, wrap))
            cur.addView(row, LinearLayout.LayoutParams(match, wrap))
            return s
        }

        fun bar(t: String, min: Int, max: Int, v: Int, fmt: (Int) -> String, f: (Int) -> Unit) {
            val value = TextView(activity).apply {
                text = fmt(v); textSize = 12.5f; setTypeface(null, Typeface.BOLD); setTextColor(activity.col(R.color.accent))
                setBackgroundResource(R.drawable.bg_chip); setPadding(activity.dp(10), activity.dp(3), activity.dp(10), activity.dp(3))
            }
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(activity.dp(4), activity.dp(8), activity.dp(4), 0) }
            row.addView(TextView(activity).apply { text = t; textSize = 14.5f; setTextColor(activity.col(R.color.txt)) }, LinearLayout.LayoutParams(0, wrap, 1f))
            row.addView(value)
            cur.addView(row, LinearLayout.LayoutParams(match, wrap))
            cur.addView(SeekBar(activity).apply {
                this.max = max - min; progress = v - min
                this.progressDrawable = activity.getDrawable(R.drawable.seek_track); setThumb(activity.getDrawable(R.drawable.seek_thumb))
                splitTrack = false; setPadding(activity.dp(14), 0, activity.dp(14), 0)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, u: Boolean) { value.text = fmt(p + min); f(p + min) }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(match, activity.dp(32)))
        }

        fun secs(t: String, tenths: Int, f: (Int) -> Unit) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(activity.dp(4), activity.dp(5), activity.dp(4), activity.dp(5)) }
            row.addView(TextView(activity).apply { text = t; textSize = 14.5f; setTextColor(activity.col(R.color.txt)) }, LinearLayout.LayoutParams(0, wrap, 1f))
            val field = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundResource(R.drawable.bg_field_small); setPadding(activity.dp(12), 0, activity.dp(12), 0) }
            field.addView(EditText(activity).apply {
                background = null; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(String.format(Locale.US, "%.1f", tenths / 10f)); gravity = Gravity.END or Gravity.CENTER_VERTICAL
                minWidth = activity.dp(40); textSize = 14.5f; setTextColor(activity.col(R.color.txt)); setPadding(0, 0, 0, 0)
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(e: Editable?) { e?.toString()?.toFloatOrNull()?.let { f((it * 10).toInt()) } }
                    override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                    override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                })
            }, LinearLayout.LayoutParams(wrap, activity.dp(36)))
            field.addView(TextView(activity).apply { text = "초"; textSize = 13.5f; setTextColor(activity.col(R.color.txt2)) }, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = activity.dp(5) })
            row.addView(field)
            cur.addView(row, LinearLayout.LayoutParams(match, wrap))
        }

        /** 값 칩이 오른쪽에 붙는 한 줄 액션 행 */
        fun actionRow(t: String, chip: String? = null, onClick: () -> Unit): TextView? {
            var chipView: TextView? = null
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = activity.dp(48); setPadding(activity.dp(4), 0, activity.dp(4), 0)
                isClickable = true; isFocusable = true; setBackgroundResource(R.drawable.bg_row)
                setOnClickListener { onClick() }
            }
            row.addView(TextView(activity).apply { text = t; textSize = 14.5f; setTextColor(activity.col(R.color.txt)) }, LinearLayout.LayoutParams(0, wrap, 1f))
            if (chip != null) {
                chipView = TextView(activity).apply {
                    text = chip; textSize = 12.5f; setTypeface(null, Typeface.BOLD); setTextColor(activity.col(R.color.accent))
                    setBackgroundResource(R.drawable.bg_chip); setPadding(activity.dp(10), activity.dp(3), activity.dp(10), activity.dp(3))
                }
                row.addView(chipView)
            }
            row.addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_chevron); rotation = -90f; imageTintList = tint(activity.col(R.color.txt3))
            }, LinearLayout.LayoutParams(activity.dp(18), activity.dp(18)).apply { marginStart = activity.dp(6) })
            cur.addView(row, LinearLayout.LayoutParams(match, wrap))
            return chipView
        }

        // 1. 보기 · 화면 (가장 자주 쓰는 표시 설정, 기본 펼침)
        group("보기 · 화면", R.drawable.ic_visibility, open = true) {
            lateinit var twoSub: LinearLayout
            sw("두쪽 보기", prefs.two) { val was = prefs.two; prefs.two = it; twoSub.visibility = if (it) View.VISIBLE else View.GONE; if (was && !it) needReload = true else needInject = true }
            twoSub = sub(prefs.two) {
                sw("오른쪽 → 왼쪽", prefs.rtl) { prefs.rtl = it; needInject = true }
                bar("가운데 여백", 0, 60, prefs.gap, { "${it}px" }) { prefs.gap = it; needInject = true }
            }
            sw("펼치면 두쪽", prefs.foldAutoTwo) { prefs.foldAutoTwo = it }
            bar(if (cb.expanded) "이미지 너비 · 펼침" else "이미지 너비 · 접힘", 30, 100, prefs.getImgScale(cb.expanded), { "$it%" }) {
                prefs.setImgScale(cb.expanded, it); cb.onScaleChanged()
            }
            divider()
            sw("웹툰 세로보기 고정", prefs.portraitLock) { prefs.portraitLock = it } // 창 크기가 어긋나지 않게 설정을 닫을 때 적용
            sw("화면 켜짐 유지", prefs.keepOn) { prefs.keepOn = it; cb.onKeepOnChanged() }
            sw("멀미 방지", prefs.calmMode) { prefs.calmMode = it; cb.onCalmChanged() }
        }

        // 2. 스크롤 · 이동 (수동·음량·자동 스크롤 + 경계 멈춤 통합)
        group("스크롤 · 이동", R.drawable.ic_swap_vert) {
            sw("음량 버튼으로 페이지 이동", prefs.volScroll) { prefs.volScroll = it }
            bar("이동 거리 (한쪽)", 10, 300, prefs.pageRatio, { "$it%" }) { prefs.pageRatio = it }
            bar("이동 거리 (두쪽)", 10, 300, prefs.pageRatio2, { "$it%" }) { prefs.pageRatio2 = it }
            bar("이동 시간", 0, 200, prefs.smoothMs / 10, { if (it == 0) "즉시" else "${it * 10}ms" }) { prefs.smoothMs = it * 10 }
            bar("꾹 누름 속도", 100, 5000, prefs.holdSpeed, { "${it}px/s" }) { prefs.holdSpeed = it / 50 * 50 }
            divider()
            lateinit var pageSub: LinearLayout; lateinit var flowSub: LinearLayout; lateinit var minSub: LinearLayout
            sw("자동: 한 페이지씩", prefs.autoPageMode) {
                prefs.autoPageMode = it
                pageSub.visibility = if (it) View.VISIBLE else View.GONE
                flowSub.visibility = if (it) View.GONE else View.VISIBLE
                cb.onAutoModeChanged()
            }
            pageSub = sub(prefs.autoPageMode) {
                secs("대기", prefs.autoWait) { prefs.autoWait = it.coerceIn(1, 3600) }
                sw("비율 대기", prefs.autoWaitScale) { prefs.autoWaitScale = it; minSub.visibility = if (it) View.VISIBLE else View.GONE }
                minSub = sub(prefs.autoWaitScale) { secs("최소 대기", prefs.autoWaitMin) { prefs.autoWaitMin = it.coerceIn(0, 3600) } }
            }
            flowSub = sub(!prefs.autoPageMode) { bar("자동 스크롤 속도", 20, 2000, prefs.autoSpeed, { "${it}px/s" }) { prefs.autoSpeed = it / 10 * 10 } }
            divider()
            lateinit var snapSub: LinearLayout; lateinit var skipSub: LinearLayout
            sw("경계 멈춤", prefs.snapImg) { prefs.snapImg = it; snapSub.visibility = if (it) View.VISIBLE else View.GONE; if (it) cb.onSnapEnabled() }
            snapSub = sub(prefs.snapImg) {
                bar("아래 여백", 0, 30, prefs.stopBottomPct, { "$it%" }) { prefs.stopBottomPct = it }
                sw("경계 건너뜀", prefs.skipBand) { prefs.skipBand = it; skipSub.visibility = if (it) View.VISIBLE else View.GONE }
                skipSub = sub(prefs.skipBand) { bar("위 여백", 0, 30, prefs.skipTopPct, { "$it%" }) { prefs.skipTopPct = it } }
                bar("무시 구간", 0, 90, prefs.ignorePct, { "${it}%" }) { prefs.ignorePct = it }
                bar("색 허용", 1, 40, prefs.colorTol, { "${it}%" }) { prefs.colorTol = it; cb.onColorTolChanged() }
                actionRow("판정 영역", "${prefs.blackL}% · ${prefs.blackW}% · ${prefs.blackH}dp") { dlg.dismiss(); cb.onOpenRegionEditor() }
            }
        }

        // 3. 동영상 (재생기 · 전체화면 방향 · 맞춤 · 탐색 속도)
        group("동영상", R.drawable.ic_video) {
            // 전체화면 칩과 같은 값(prefs.videoApp)
            lateinit var playerChip: TextView
            fun playerName() = if (prefs.videoApp) "앱 플레이어" else "웹 플레이어"
            playerChip = actionRow("재생기", playerName()) {
                prefs.videoApp = !prefs.videoApp
                playerChip.text = playerName()
            }!!
            val orients = listOf("가로 고정", "세로 고정", "자동 회전")
            lateinit var orientChip: TextView
            orientChip = actionRow("화면 방향", orients[prefs.videoOrient.coerceIn(0, 2)]) {
                prefs.videoOrient = (prefs.videoOrient + 1) % orients.size
                orientChip.text = orients[prefs.videoOrient]; cb.onVideoOrientChanged()
            }!!
            val fits = listOf("가로 맞춤", "세로 맞춤", "전체 보기")
            lateinit var fitChip: TextView
            fitChip = actionRow("화면 맞춤", fits[prefs.videoFit.coerceIn(0, 2)]) {
                prefs.videoFit = (prefs.videoFit + 1) % fits.size
                fitChip.text = fits[prefs.videoFit]
            }!!
            val speeds = intArrayOf(30, 60, 120, 240, 480)
            lateinit var speedChip: TextView
            speedChip = actionRow("탐색 스와이프 속도", "${prefs.videoSeekSec}초") {
                val i = speeds.indexOf(prefs.videoSeekSec).let { if (it < 0) 2 else it }
                prefs.videoSeekSec = speeds[(i + 1) % speeds.size]
                speedChip.text = "${prefs.videoSeekSec}초"
            }!!
        }

        // 4. 도구 · 버튼 (광고 제거 + 플로팅 버튼)
        group("도구 · 버튼", R.drawable.ic_apps) {
            actionRow("광고 제거") { dlg.dismiss(); cb.onOpenAdBlocker() }
            sw("저절로 뜨는 이동·팝업 차단", prefs.blockRedirect) { prefs.blockRedirect = it }
            sw("차단 사이트 우회", prefs.bypass) { prefs.bypass = it; if (!it) BypassProxy.forget(); BypassProxy.apply(it); needReload = true }
            divider()
            bar("플로팅 버튼 크기", 32, 96, prefs.btnSize, { "${it}dp" }) { prefs.btnSize = it; cb.onBtnSizeChanged() }
            bar("플로팅 버튼 투명도", 20, 100, prefs.btnAlpha, { "$it%" }) { prefs.btnAlpha = it; cb.onBtnAlphaChanged() }
            actionRow("버튼 위치 초기화") { cb.onResetBtns() }
        }

        // [테스트 자동넘김] 5. 테스트: 사람처럼 자동넘김 A·B·C (안 쓰면 이 블록째 삭제)
        (activity as? com.example.comicviewer.MainActivity)?.reader?.let { r ->
            val hu = r.human
            group("테스트", R.drawable.ic_scroll_down) {
                lateinit var common: LinearLayout
                val sws = ArrayList<Switch>()
                listOf("A 내용 맞춤 흐름", "B 읽고 튕기기", "C 섞기").forEachIndexed { i, n ->
                    sws += sw("자동넘김 $n", hu.mode == i + 1) { c ->
                        if (c) { hu.mode = i + 1; sws.forEachIndexed { j, s -> if (j != i && s.isChecked) s.isChecked = false } }
                        else if (hu.mode == i + 1) hu.mode = 0
                        common.visibility = if (hu.mode != 0) View.VISIBLE else View.GONE
                        if (r.auto) r.applyAuto(false)
                    }
                }
                common = sub(hu.mode != 0) {
                    lateinit var chip: TextView
                    sw("컷 경계에서 멈추기 (B)", hu.edge) { hu.edge = it }
                    sw("다음 그림 로딩 기다리기", hu.waitLoad) { hu.waitLoad = it }
                    sw("손 대면 잠깐 멈춤 (떼고 1초 뒤 이어서)", hu.touchPause) { hu.touchPause = it }
                    bar("보통 화면 머무는 시간", 3, 50, hu.readTenths, { String.format(Locale.US, "%.1f초", it / 10f) }) {
                        hu.readTenths = it; hu.learned = 0f; chip.text = "없음" // 직접 정한 시간이 바로 쓰이게 보정값을 지움
                    }
                    sw("내 넘김 간격으로 읽는 시간 맞추기", hu.learn) { hu.learn = it }
                    chip = actionRow("보정값 지우기", if (hu.learned > 0f) String.format(Locale.US, "%.1f초", hu.learned) else "없음") {
                        hu.learned = 0f; chip.text = "없음"
                    }!!
                    cur.addView(TextView(activity).apply {
                        text = "빈 화면은 0.4배, 글 꽉 찬 화면은 2.1배 머물러요. A·C 흐르는 속도도 이 시간에 맞춰요. 두쪽 보기에서는 기존 방식으로 넘겨요."
                        textSize = 12.5f; setTextColor(activity.col(R.color.txt2)); setPadding(activity.dp(4), activity.dp(6), activity.dp(4), activity.dp(4))
                    })
                }
            }
        }

        box.isFocusableInTouchMode = true; box.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS; box.requestFocus()
        val sv = ScrollView(activity).apply { addView(box); isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        ui.root.addView(sv, LinearLayout.LayoutParams(match, 0, 1f))
        ui.root.addView(
            activity.pillButton("완료", R.drawable.bg_btn_container, activity.col(R.color.accent), 50, 16f).apply { setOnClickListener { dlg.dismiss() } },
            LinearLayout.LayoutParams(match, activity.dp(50)).apply { setMargins(activity.dp(16), activity.dp(10), activity.dp(16), activity.dp(16)) }
        )
        dlg.setOnDismissListener { cb.onDismiss(needReload, needInject) }
        dlg.show()
        return dlg
    }
}
