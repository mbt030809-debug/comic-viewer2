package com.example.comicviewer.video

/**
 * [영상 계층 1: 주소 수집] 지금 페이지에서 재생되는 영상의 주소·종류·요청 헤더를 기억한다(앱 플레이어용).
 * - 웹뷰 요청([onRequest]): 모든 요청의 헤더(Referer·Origin·토큰)를 기억, .m3u8/.mpd 주소 기록
 * - 페이지 수집기([onFound], VideoScripts.MEDIA_HOOK): 내용으로 판별한 HLS/DASH 목록, 실제 재생 주소(mp4 등), DRM 사용
 * 화면·플레이어는 모른다. 페이지가 바뀌면 [reset].
 */
class StreamCatcher {
    class Stream(val url: String, val kind: String, val headers: Map<String, String>)

    @Volatile var stream: Stream? = null; private set
    @Volatile var drm = false; private set
    /** 웹 영상의 마지막 재생 위치(초). iframe 안 영상은 바로 읽을 수 없어 수집기가 알려 준다 */
    @Volatile var lastTime = 0.0

    private val reqHeaders = object : LinkedHashMap<String, Map<String, String>>(256, 0.75f, false) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Map<String, String>>?) = size > 400
    }

    fun reset() { stream = null; drm = false; lastTime = 0.0 }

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
        val cur = stream
        if (cur != null && kind != "file" && cur.kind != "file" &&
            u.startsWith(cur.url.substringBefore('?').substringBeforeLast('/') + "/")) return
        stream = Stream(u, kind, headers)
    }
}
