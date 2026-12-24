package com.example.comicviewer.chrome

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AutoCompleteTextView
import android.widget.BaseAdapter
import android.widget.Filter
import android.widget.Filterable
import android.widget.TextView
import com.example.comicviewer.MainActivity
import com.example.comicviewer.R
import java.net.URLEncoder

/**
 * [chrome] 주소창: 주소 표시(도메인 강조), 입력 중 방문 주소 추천, 이동(검색어면 구글 검색), 로딩 막대.
 */
class UrlBar(private val a: MainActivity) {
    val input: AutoCompleteTextView by lazy { a.findViewById<AutoCompleteTextView>(R.id.urlInput) }

    fun init() {
        setupSuggest()
        input.setOnFocusChangeListener { _, has ->
            if (has) {
                val t = input.text.toString()
                input.setText(t)
                input.selectAll()
            } else {
                shownUrl = null
                showUrl(a.web.url)
            }
        }
        a.findViewById<View>(R.id.goBtn).setOnClickListener { go(input.text.toString()) }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO || id == EditorInfo.IME_ACTION_DONE) { go(input.text.toString()); true } else false
        }
    }

    // 웹브라우저처럼: 입력 중 이전에 방문한 최상위 주소를 추천
    private fun setupSuggest() {
        val items = ArrayList<String>()
        val ad = object : BaseAdapter(), Filterable {
            // 필터링은 TextWatcher에서 직접 하므로 AutoCompleteTextView의 필터는 통과만 시킨다
            override fun getFilter() = object : Filter() {
                override fun performFiltering(c: CharSequence?) = FilterResults()
                override fun publishResults(c: CharSequence?, r: FilterResults?) {}
            }
            override fun getCount() = items.size
            override fun getItem(i: Int) = items.getOrNull(i) ?: ""
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, cv: View?, p: ViewGroup): View =
                ((cv as? TextView) ?: TextView(a).apply {
                    setTextColor(a.getColor(R.color.txt)); textSize = 14f
                    setPadding((14 * a.density).toInt(), (11 * a.density).toInt(), (14 * a.density).toInt(), (11 * a.density).toInt())
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }).also { it.text = (items.getOrNull(i) ?: "").removePrefix("https://").removePrefix("http://").removeSuffix("/") }
        }
        input.setAdapter(ad)
        input.setDropDownBackgroundDrawable(android.graphics.drawable.ColorDrawable(a.getColor(R.color.bar)))
        input.setOnItemClickListener { _, _, _, _ -> go(input.text.toString()) }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                items.clear()
                if (input.hasFocus()) items.addAll(a.prefs.suggest(s?.toString() ?: ""))
                ad.notifyDataSetChanged()
                if (items.isEmpty()) input.dismissDropDown() else if (input.windowToken != null) input.showDropDown()
            }
        })
    }

    var shownUrl: String? = null

    fun showUrl(u: String?) {
        if (u.isNullOrEmpty() || u == "about:blank" || input.hasFocus()) return
        if (shownUrl == u && input.text.toString() == u) return
        shownUrl = u
        val sp = SpannableString(u)
        val h = u.indexOf("://").let { if (it >= 0) it + 3 else 0 }
        var b = u.indexOf('/', h); if (b < 0) b = u.length
        val dim = a.getColor(R.color.txt3)
        if (h > 0) sp.setSpan(ForegroundColorSpan(dim), 0, h, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (b < u.length) sp.setSpan(ForegroundColorSpan(dim), b, u.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        input.setText(sp)
        a.findViewById<View>(R.id.urlLock).visibility = if (u.startsWith("https://")) View.VISIBLE else View.GONE
    }

    fun go(raw: String) {
        input.dismissDropDown()
        input.clearFocus()
        val t = raw.trim(); if (t.isEmpty()) return
        val u = resolve(t)
        (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        showUrl(u)
        a.web.stopLoading()
        a.browser.load(a.web, u)
    }

    fun showLoad(p: Int) {
        val f = a.findViewById<View>(R.id.loadFill)
        f.pivotX = 0f; f.animate().cancel()
        if (p < 100) {
            f.alpha = 1f
            f.animate().scaleX(p / 100f).setDuration(120).start()
        } else {
            f.animate().scaleX(1f).setDuration(120).withEndAction {
                f.animate().alpha(0f).setDuration(220).withEndAction { f.scaleX = 0f }.start()
            }.start()
        }
    }

    private companion object {
        /** 맨 앞에 있는 스킴만(example.com/go?u=https://… 의 뒤쪽 :// 는 스킴이 아님) */
        val RE_SCHEME = Regex("^[A-Za-z0-9+.-]*://")
        /** 점이 든 호스트로 시작하는지 */
        val RE_HOST = Regex("^[^\\s/?#:]+\\.[^\\s/?#:]+(:\\d+)?([/?#]|$)")

        /** 입력한 글 → 열 주소. 주소가 아니면 구글 검색 */
        fun resolve(t: String): String {
            val isUrl = if (RE_SCHEME.containsMatchIn(t)) {
                val web = t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)
                if (web && t.substringAfter("://").substringBefore('/').isNotBlank()) return t
                false
            } else {
                t.contains(".") && !t.contains(" ") && !t.startsWith(".") && !t.endsWith(".") &&
                    // 중간에 :// 가 있으면 "글https://주소"일 수 있어 앞부분이 호스트 모양일 때만 주소로 본다
                    (!t.contains("://") || RE_HOST.containsMatchIn(t))
            }
            return if (isUrl) "https://$t" else "https://www.google.com/search?q=" + URLEncoder.encode(t, "utf-8")
        }
    }
}
