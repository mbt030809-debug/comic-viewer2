package com.example.comicviewer.data

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 웹툰 기록(Series), 읽던 위치(Pos), 북마크 영속화 및 제목/URL 파싱 유틸리티 */
class ViewerStore(private val prefs: SharedPreferences) {
    class Series(
        var name: String,
        val key: String,
        var last: Int,
        var max: Int,
        val eps: MutableSet<Int>,
        var url: String,
        var time: Long,
        var base: String = ""
    ) {
        fun copy() = Series(name, key, last, max, eps.toMutableSet(), url, time, base)
    }

    data class Pos(
        val key: String,
        val y: Int,
        val ratio: Float,
        val exp: Boolean,
        val two: Boolean,
        val sc: Int
    )

    // ---- 웹툰 기록 ----
    // 제목 확인이 1초마다 기록을 보므로, 저장된 JSON(최대 5000개)을 매번 다시 읽지 않고 메모리에 한 번만 둔다
    @Volatile private var seriesSnap: List<Series>? = null

    /** 읽기 전용(고치지 말 것). 고쳐서 저장하려면 [loadSeries] */
    fun seriesSnapshot(): List<Series> = seriesSnap ?: parseSeries().also { seriesSnap = it }

    /** 고쳐도 되는 복사본 */
    fun loadSeries(): MutableList<Series> = seriesSnapshot().mapTo(ArrayList()) { it.copy() }

    private fun parseSeries(): List<Series> = try {
        val a = JSONArray(prefs.getString("series", "[]"))
        List(a.length()) {
            val o = a.getJSONObject(it)
            val e = o.getJSONArray("eps")
            Series(
                o.getString("n"), o.getString("k"), o.getInt("last"), o.getInt("max"),
                MutableList(e.length()) { i -> e.getInt(i) }.toMutableSet(),
                o.getString("u"), o.getLong("t"), o.optString("b", "")
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun saveSeries(all: List<Series>) {
        val l = if (all.size > 5000) all.sortedByDescending { it.time }.take(5000) else all
        seriesSnap = l.map { it.copy() }
        val a = JSONArray()
        l.forEach {
            a.put(
                JSONObject()
                    .put("n", it.name).put("k", it.key).put("last", it.last).put("max", it.max)
                    .put("eps", JSONArray(it.eps.sorted())).put("u", it.url).put("t", it.time).put("b", it.base)
            )
        }
        prefs.edit().putString("series", a.toString()).apply()
    }

    // ---- 읽던 위치 ----
    /** 메모리의 목록만 고친다(파일에는 [flushPos]가 쓴다) */
    fun savePos(pos: Pos) = posExec.execute {
        val m = posMap ?: parsePos().also { posMap = it }
        if (m.remove(pos.key) != pos) posDirty = true
        m[pos.key] = pos // 가장 최근 것이 맨 뒤
        while (m.size > 3000) m.remove(m.keys.first())
    }

    /** 바뀐 위치가 있으면 뒤 스레드에서 한 번 쓴다(탭 전환·앱 나가기) */
    fun flushPos() = posExec.execute {
        val m = posMap
        if (m != null && posDirty) {
            val a = JSONArray()
            m.values.forEach {
                a.put(
                    JSONObject()
                        .put("k", it.key).put("y", it.y).put("r", it.ratio.toDouble())
                        .put("e", it.exp).put("t", it.two).put("s", it.sc)
                )
            }
            prefs.edit().putString("pos", a.toString()).apply()
            posDirty = false
        }
    }

    private fun parsePos(): LinkedHashMap<String, Pos> {
        val m = LinkedHashMap<String, Pos>()
        try {
            val a = JSONArray(prefs.getString("pos", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val k = o.getString("k")
                m.remove(k)
                m[k] = Pos(k, o.getInt("y"), o.getDouble("r").toFloat(), o.getBoolean("e"), o.optBoolean("t", false), o.optInt("s", 100))
            }
        } catch (_: Exception) {
            m.clear()
        }
        return m
    }

    // ---- 북마크 ----
    fun loadBookmarks(): MutableList<Pair<String, String>> = try {
        val a = JSONArray(prefs.getString("bookmarks", "[]"))
        MutableList(a.length()) { a.getJSONObject(it).let { o -> o.getString("t") to o.getString("u") } }
    } catch (_: Exception) {
        mutableListOf()
    }

    fun saveBookmarks(l: List<Pair<String, String>>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("t", it.first).put("u", it.second)) }
        prefs.edit().putString("bookmarks", a.toString()).apply()
    }

    companion object {
        // 읽던 위치 목록은 이 스레드 하나에서만 읽고 고치고 쓴다(맡긴 순서대로 처리되어 늦은 쓰기가 새 값을 덮지 않음).
        // 화면이 다시 만들어져도 앱에 하나만 둔다. 할 일이 없으면 스레드는 저절로 끝난다
        private val posExec = ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
            Thread(r).apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }
        private var posMap: LinkedHashMap<String, Pos>? = null // posExec 에서만
        private var posDirty = false                           // posExec 에서만. 파일에 아직 안 쓴 변경이 있음

        // "2회차 인생"의 회차는 화수가 아니다
        private val RE_EP_KO = Regex("(\\d+)\\s*(화|회(?!차)|편|話|话)")
        private val RE_EP_EN = Regex("(?i)(?:ep\\.?|episode|chapter|ch\\.?)\\s*(\\d+)")
        private val RE_SPLIT = Regex("\\s*[>|·–—:/«»_]\\s*|\\s-\\s")
        private val RE_NORM = Regex("[\\s\\p{Punct}·]")
        private val RE_JE = Regex("\\s제$")

        fun norm(s: String): String = s.lowercase().replace(RE_NORM, "")

        /** 탭 제목 → (웹툰명, 화수). "웹툰명 12화 - 사이트", "1화, 소제목 > 웹툰명 > 사이트" 등 */
        fun parseTitle(t: String): Pair<String, Int>? {
            val segs = t.split(RE_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }
            val idx = segs.indexOfFirst { RE_EP_KO.containsMatchIn(it) || RE_EP_EN.containsMatchIn(it) }
            if (idx < 0) return null
            val seg = segs[idx]
            val m = RE_EP_KO.find(seg) ?: RE_EP_EN.find(seg) ?: return null
            val ep = m.groupValues[1].toIntOrNull() ?: return null
            var name = seg.substring(0, m.range.first).trim().trimEnd(',', ' ', '-').replace(RE_JE, "").trim()
            if (name.isEmpty()) name = segs.getOrNull(idx - 1) ?: segs.getOrNull(idx + 1) ?: ""
            if (name.isEmpty()) return null
            return name to ep
        }

        fun cleanUrl(u: String?): String? = u?.substringBefore('#')?.substringBefore('?')?.trimEnd('/')

        fun parentUrl(u: String?): String? {
            val x = cleanUrl(u) ?: return null
            val i = x.lastIndexOf('/')
            val schemeEnd = x.indexOf("://") + 2
            return if (i > schemeEnd + 1 && x.substring(schemeEnd + 1, i).contains('/')) x.substring(0, i) else null
        }

        fun baseOf(sr: Series): String = sr.base.ifEmpty { parentUrl(sr.url) ?: "" }
    }
}
