package com.example.comicviewer.domain

/** [domain] 사이트가 보던 화면을 다른 사이트로 보내는 이동(광고 팝업·강제 이동)인지 판단한다. */
object NavGuard {
    private val SEARCH = setOf("naver", "daum", "bing", "duckduckgo")

    private const val TAP_MS = 10_000L

    /** 누른 지 10초 안의 이동은 누른 것에서 이어진 이동으로 본다(중간 페이지를 거치거나 조금 뒤에 넘기는 링크). [tapAt] = 마지막으로 누른 시각, 없으면 null */
    fun fromTap(tapAt: Long?, now: Long): Boolean = tapAt != null && now - tapAt < TAP_MS

    /** 지금 페이지([from])에서 [to]로 가는 이동을 막아야 하면 true. 둘 다 호스트 이름 */
    fun shouldBlock(from: String?, to: String?): Boolean {
        if (from.isNullOrEmpty() || to.isNullOrEmpty()) return false
        if (from.equals(to, ignoreCase = true)) return false
        val t = BypassProxy.domainOf(to)
        if (t == "warning.or.kr") return false // 통신사 차단 안내: 우회 학습이 이 이동을 보고 동작함
        val f = BypassProxy.domainOf(from) ?: return true
        if (isSearch(f)) return false          // 검색 결과를 누르면 다른 사이트로 가는 것이 정상
        return t == null || !sameSite(f, t)
    }

    /** 같은 도메인이거나 숫자만 다른 도메인(site123.com → site124.com) */
    private fun sameSite(f: String, t: String): Boolean {
        if (f == t) return true
        val a = f.filterNot { it.isDigit() }
        return a.substringBefore('.').any { it.isLetter() } && a == t.filterNot { it.isDigit() }
    }

    private fun isSearch(domain: String): Boolean {
        val n = domain.substringBefore('.')
        return n == "google" || (n in SEARCH && domain.substringAfter('.') in setOf("com", "net"))
    }
}
