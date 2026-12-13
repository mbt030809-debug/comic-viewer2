package com.example.comicviewer.data

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 사이트별 광고 차단 URL 저장소.
 * WebViewClient.shouldInterceptRequest(IO 스레드)에서 O(1) 메모리 조회로 즉시 차단한다.
 */
class AdBlockStore(private val prefs: SharedPreferences) {
    private val byHost = ConcurrentHashMap<String, Set<String>>()
    private val allUrls = ConcurrentHashMap.newKeySet<String>()

    init {
        load()
    }

    private fun key(url: String): String = url.substringBefore('?')

    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrEmpty() || allUrls.isEmpty()) return false
        return allUrls.contains(key(url))
    }

    fun syncHost(host: String, urlsJson: String) {
        if (host.isBlank()) return
        try {
            val arr = JSONArray(urlsJson)
            val set = HashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val u = arr.optString(i, "")
                if (u.isNotEmpty()) set.add(key(u))
            }
            if (set == (byHost[host] ?: emptySet<String>())) return // 바뀐 게 없으면 저장 안 함(페이지마다 불림)
            if (set.isEmpty()) byHost.remove(host) else byHost[host] = set
            rebuildAll()
            save()
        } catch (_: Exception) {
        }
    }

    private fun rebuildAll() {
        val next = HashSet<String>()
        byHost.values.forEach { next.addAll(it) }
        allUrls.clear()
        allUrls.addAll(next)
    }

    private fun load() {
        try {
            val raw = prefs.getString("ad_urls", null) ?: return
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val h = keys.next()
                val arr = obj.optJSONArray(h) ?: continue
                val set = HashSet<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i, "")
                    if (u.isNotEmpty()) set.add(u)
                }
                if (set.isNotEmpty()) byHost[h] = set
            }
            rebuildAll()
        } catch (_: Exception) {
        }
    }

    private fun save() {
        val obj = JSONObject()
        byHost.forEach { (h, set) ->
            obj.put(h, JSONArray(set.toList()))
        }
        prefs.edit().putString("ad_urls", obj.toString()).apply()
    }
}
