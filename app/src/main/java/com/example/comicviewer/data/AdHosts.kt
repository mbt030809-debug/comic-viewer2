package com.example.comicviewer.data

/**
 * 앱에 내장한 광고·추적 서버 목록. 이 서버로 가는 하위 요청(스크립트·이미지·iframe)은 보내지 않는다.
 * 하위 도메인까지 막는다(예: pagead2.googlesyndication.com). 웹툰 이미지·영상 서버는 넣지 않는다.
 */
object AdHosts {
    val HOSTS = listOf(
        // 구글 광고·분석
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com",
        // 해외 광고망
        "amazon-adsystem.com", "adnxs.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "adsrvr.org", "rubiconproject.com", "pubmatic.com", "openx.net", "casalemedia.com",
        "smartadserver.com", "moatads.com", "scorecardresearch.com", "3lift.com", "sharethrough.com",
        "teads.tv", "media.net", "mgid.com", "revcontent.com", "zemanta.com",
        // 팝업·성인 광고망
        "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "exosrv.com",
        "realsrv.com", "magsrv.com", "juicyads.com", "trafficjunky.net", "hilltopads.net", "adcash.com",
        "a-ads.com", "clickadu.com", "onclickads.net", "popmyads.com", "monetag.com", "galaksion.com",
        "tsyndicate.com",
        // 국내 광고망
        "mobon.net", "mediacategory.com", "dable.io", "realclick.co.kr", "interworksmedia.co.kr",
        "tenping.kr", "adop.cc",
    )
    private val set = HOSTS.toHashSet()

    /** 이 호스트(또는 상위 도메인)가 목록에 있는지 */
    fun isAd(host: String?): Boolean {
        var h = host ?: return false
        while (true) {
            if (h in set) return true
            val dot = h.indexOf('.')
            if (dot < 0 || dot == h.length - 1) return false
            h = h.substring(dot + 1)
        }
    }

    /** 막힌 광고 서버의 빈 iframe·구글 광고 자리를 처음부터 숨기는 CSS */
    val CSS: String = (HOSTS.flatMap { listOf("iframe[src*=\"//$it/\"]", "iframe[src*=\".$it/\"]") } + "ins.adsbygoogle")
        .joinToString(",") + "{display:none!important}"
}
