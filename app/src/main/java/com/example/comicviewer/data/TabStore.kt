package com.example.comicviewer.data

import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** 경량 멀티 탭 저장소 (URL·제목 영속화) */
class TabStore(private val prefs: SharedPreferences) {
    class Tab(val id: Long, var url: String, var title: String = "") {
        fun label(): String {
            val t = title.trim()
            if (t.isNotEmpty() && t != "about:blank") {
                val parsed = ViewerStore.parseTitle(t)
                if (parsed != null) return "${parsed.first} ${parsed.second}화"
                return t
            }
            val host = try { Uri.parse(url).host } catch (_: Exception) { null }
            return host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: "새 탭"
        }
    }

    val tabs: MutableList<Tab> = mutableListOf()
    var activeId: Long = 0L
        private set

    private var nextId = 1L

    init {
        load()
    }

    val active: Tab
        get() = tabs.firstOrNull { it.id == activeId } ?: tabs.first()

    fun ensureInitial(fallbackUrl: String): Tab {
        if (tabs.isEmpty()) {
            val t = Tab(nextId++, fallbackUrl, "")
            tabs.add(t)
            activeId = t.id
            save()
        }
        return active
    }

    fun select(id: Long): Tab? {
        val t = tabs.firstOrNull { it.id == id } ?: return null
        activeId = t.id
        save()
        return t
    }

    fun add(url: String = "https://www.google.com", title: String = ""): Tab {
        val t = Tab(nextId++, url, title)
        tabs.add(t)
        activeId = t.id
        save()
        return t
    }

    /** 탭 삭제. 닫힌 탭이 활성 탭이었으면 true 반환 */
    fun remove(id: Long): Boolean {
        if (tabs.size <= 1) return false
        val idx = tabs.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val wasActive = (activeId == id)
        tabs.removeAt(idx)
        if (wasActive) {
            activeId = tabs[idx.coerceAtMost(tabs.lastIndex)].id
        }
        save()
        return wasActive
    }

    /** 그 탭(id)의 주소·제목만 고친다. 탭마다 웹 화면이 따로라 '지금 탭'이 아니라 자기 탭에 써야 한다 */
    fun update(id: Long, url: String? = null, title: String? = null): Boolean {
        val cur = tabs.firstOrNull { it.id == id } ?: return false
        var changed = false
        if (!url.isNullOrEmpty() && url != "about:blank" && cur.url != url) {
            cur.url = url
            changed = true
        }
        if (!title.isNullOrBlank() && title != "about:blank" && cur.title != title) {
            cur.title = title
            changed = true
        }
        if (changed) save()
        return changed
    }

    private fun load() {
        try {
            val arr = JSONArray(prefs.getString("tabs", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getLong("id")
                tabs.add(Tab(id, o.getString("u"), o.optString("t", "")))
                if (id >= nextId) nextId = id + 1
            }
            activeId = prefs.getLong("active_tab", tabs.firstOrNull()?.id ?: 0L)
            if (tabs.isNotEmpty() && tabs.none { it.id == activeId }) {
                activeId = tabs.first().id
            }
        } catch (_: Exception) {
            tabs.clear()
        }
    }

    private fun save() {
        val arr = JSONArray()
        tabs.forEach { t ->
            arr.put(JSONObject().put("id", t.id).put("u", t.url).put("t", t.title))
        }
        prefs.edit()
            .putString("tabs", arr.toString())
            .putLong("active_tab", activeId)
            .apply()
    }
}
