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

    /** 저장할 주소: 물음표가 있으면 전체 주소(# 뒤는 뺌). WebScripts 의 key() 와 같은 규칙 */
    private fun key(url: String): String = if (url.contains('?')) url.substringBefore('#') else url

    /** 전체 주소가 같거나, 물음표 없는 규칙이 물음표 앞부분과 같으면 막는다 */
    fun isBlocked(url: String?): Boolean {
        if (url.isNullOrEmpty() || allUrls.isEmpty()) return false
        return allUrls.contains(key(url)) || allUrls.contains(url.substringBefore('?'))
    }

    fun syncHost(host: String, urlsJson: String) {
        if (host.isBlank() || host.length > MAX_HOST_LEN || urlsJson.length > MAX_JSON_LEN) return
        try {
            val arr = JSONArray(urlsJson)
            val set = HashSet<String>()
            for (i in 0 until arr.length()) {
                if (set.size >= MAX_URLS_PER_HOST) break
                val u = arr.optString(i, "")
                if (u.isNotEmpty() && u.length <= MAX_URL_LEN) set.add(key(u))
            }
            if (set == (byHost[host] ?: emptySet<String>())) return // 바뀐 게 없으면 저장 안 함(페이지마다 불림)
            // 전체 한도를 넘게 늘리는 목록만 거절한다. 줄이기·초기화는 항상 받고, 다른 사이트 규칙은 지우지 않는다
            val size = chars(host, set)
            val others = byHost.entries.sumOf { (h, s) -> if (h == host) 0 else chars(h, s) }
            if (size > chars(host, byHost[host].orEmpty()) && others + size > MAX_TOTAL_CHARS) return
            if (set.isEmpty()) byHost.remove(host) else byHost[host] = set
            rebuildAll()
            save()
        } catch (_: Exception) {
        }
    }

    private fun chars(host: String, urls: Set<String>): Int = host.length + urls.sumOf { it.length }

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

    /**
     * 웹 페이지가 보내는 목록의 한도. 넘친 주소는 요청 차단에서만 빠지고, 페이지 쪽 규칙(localStorage)의 숨김은 그대로 동작한다.
     */
    private companion object {
        /** 도메인 이름 최대 253자 + ":포트" */
        const val MAX_HOST_LEN = 260
        /** 흔한 웹 서버의 요청 줄 한도(8KB). 더 긴 것은 대부분 data: 그림이라 요청 차단과 상관없다 */
        const val MAX_URL_LEN = 8192
        /** 자동으로 배운 주소는 사이트마다 최대 100개. 나머지는 사용자가 손으로 지운 것이라 여기에 닿기 어렵다 */
        const val MAX_URLS_PER_HOST = 2000
        /** 규칙은 localStorage(사이트마다 약 5MB)에서 오므로 정상 목록은 이보다 길 수 없다 */
        const val MAX_JSON_LEN = 5 * 1024 * 1024
        /** 모든 사이트 합계. 200자 주소로 약 1만 개 */
        const val MAX_TOTAL_CHARS = 2_000_000
    }
}
