package com.example.comicviewer.video

import android.webkit.CookieManager
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * [영상 계층 1: 주소 수집] 지금 페이지에서 재생되는 영상의 주소·종류·요청 헤더를 기억한다(앱 플레이어용).
 * - 웹뷰 요청([onRequest]): 모든 요청의 헤더(Referer·Origin·토큰)를 기억, .m3u8/.mpd 주소 기록
 * - 페이지 수집기([onFound], VideoScripts.MEDIA_HOOK): 내용으로 판별한 HLS/DASH 목록, 실제 재생 주소(mp4 등), DRM 사용
 * - 여러 영상 페이지: 최근 목록들([lists]) 중 대상 영상과 길이가 같은 것을 찾는다([matchDuration])
 * 화면·플레이어는 모른다. 페이지가 바뀌면 [reset].
 */
class StreamCatcher {
    class Stream(val url: String, val kind: String, val headers: Map<String, String>)

    @Volatile var stream: Stream? = null; private set
    @Volatile var drm = false; private set
    /** 웹 영상의 마지막 재생 위치(초). iframe 안 영상은 바로 읽을 수 없어 수집기가 알려 준다 */
    @Volatile var lastTime = 0.0
    @Volatile var lastTimeAt = 0L
    /** 재생 중인 웹 영상의 지금 위치 추정(초): 마지막 보고 + 지난 시간. 3초 넘게 보고가 없으면 null */
    fun liveTime(): Double? {
        val dt = android.os.SystemClock.uptimeMillis() - lastTimeAt
        return if (lastTimeAt > 0 && dt < 3000) lastTime + dt / 1000.0 else null
    }

    private val reqHeaders = object : LinkedHashMap<String, Map<String, String>>(256, 0.75f, false) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Map<String, String>>?) = size > 400
    }

    /** 최근 HLS/DASH 목록(영상마다 하나, 화질별 하위 목록은 빼고). 최신이 뒤 */
    private val lists = ArrayList<Stream>()

    fun reset() { stream = null; drm = false; lastTime = 0.0; lastTimeAt = 0L; synchronized(lists) { lists.clear() } }

    fun onRequest(url: String, path: String?, headers: Map<String, String>?) {
        if (headers != null) synchronized(reqHeaders) { reqHeaders[url] = headers }
        val p = path?.lowercase() ?: return
        if (p.endsWith(".m3u8")) note(url, "hls", headers ?: emptyMap())
        else if (p.endsWith(".mpd")) note(url, "dash", headers ?: emptyMap())
    }

    /** kind = hls / dash / file / drm, frame = 알린 프레임 주소(요청 헤더를 못 찾으면 Referer로 사용) */
    fun onFound(url: String, kind: String, frame: String) {
        if (kind == "drm") { drm = true; return }
        note(url, kind, headersFor(url) ?: mapOf("Referer" to frame))
    }

    fun headersFor(url: String): Map<String, String>? = synchronized(reqHeaders) { reqHeaders[url] }

    /** 같은 폴더(또는 하위 폴더)의 목록은 그 영상의 화질별 목록이라 처음(마스터) 주소를 유지한다 */
    private fun note(u: String, kind: String, headers: Map<String, String>) {
        if (kind != "file") synchronized(lists) {
            if (lists.none { u == it.url || u.startsWith(it.url.substringBefore('?').substringBeforeLast('/') + "/") }) {
                lists += Stream(u, kind, headers)
                if (lists.size > 12) lists.removeAt(0)
            }
        }
        val cur = stream
        if (cur != null && kind != "file" && cur.kind != "file" &&
            u.startsWith(cur.url.substringBefore('?').substringBeforeLast('/') + "/")) return
        stream = Stream(u, kind, headers)
    }

    /**
     * 여러 영상 페이지에서 대상 영상의 목록 찾기: [first](그 영상이 불러온 목록)부터, 그다음 최근 목록 순으로
     * 목록의 전체 길이를 받아 보고 영상 길이([dur]초)와 맞는 첫 목록. 네트워크를 쓰므로 백그라운드에서 부를 것
     */
    fun matchDuration(first: Stream?, dur: Double, ua: String): Stream? {
        val cands = (listOfNotNull(first) + synchronized(lists) { lists.reversed() }).distinctBy { it.url }.take(8)
        if (cands.isEmpty()) return null
        val tol = maxOf(1.0, dur * 0.02)
        // 후보를 한꺼번에 받아 보고(최대 4초), 앞 순서(그 영상 자신의 목록 먼저)부터 길이가 맞는 것
        val pool = java.util.concurrent.Executors.newFixedThreadPool(cands.size)
        try {
            val fs = cands.map { s -> pool.submit<Double?> { durationOf(s, ua) } }
            val end = System.currentTimeMillis() + 4000
            val i = cands.indices.firstOrNull { i ->
                runCatching { fs[i].get(maxOf(0L, end - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS) }
                    .getOrNull()?.let { abs(it - dur) <= tol } == true
            }
            return i?.let { cands[it] }
        } finally { pool.shutdownNow() }
    }

    private fun durationOf(s: Stream, ua: String): Double? {
        return runCatching {
            var u = s.url
            var t = get(u, s.headers, ua)
            if (t.contains("<MPD")) {
                val m = Regex("mediaPresentationDuration=\"PT(?:([\\d.]+)H)?(?:([\\d.]+)M)?(?:([\\d.]+)S)?\"").find(t) ?: return null
                val (h, mi, se) = m.destructured
                return (h.toDoubleOrNull() ?: 0.0) * 3600 + (mi.toDoubleOrNull() ?: 0.0) * 60 + (se.toDoubleOrNull() ?: 0.0)
            }
            if (t.contains("#EXT-X-STREAM-INF")) { // 화질 목록이면 첫 화질의 목록으로
                val ls = t.lines().map { it.trim() }
                val i = ls.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
                u = URL(URL(u), ls.drop(i + 1).first { it.isNotEmpty() && !it.startsWith("#") }).toString()
                t = get(u, s.headers, ua)
            }
            if (!t.contains("#EXT-X-ENDLIST")) return null // 실시간 방송은 길이로 못 맞춤
            Regex("#EXTINF:([\\d.]+)").findAll(t).sumOf { it.groupValues[1].toDouble() }
        }.getOrNull()
    }

    private fun get(u: String, headers: Map<String, String>, ua: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000
        headers.forEach { (k, v) -> if (!k.equals("Range", true) && !k.equals("Accept-Encoding", true)) c.setRequestProperty(k, v) }
        c.setRequestProperty("User-Agent", ua)
        CookieManager.getInstance().getCookie(u)?.let { c.setRequestProperty("Cookie", it) }
        return try { c.inputStream.use { String(it.readBytes()) } } finally { c.disconnect() }
    }
}
