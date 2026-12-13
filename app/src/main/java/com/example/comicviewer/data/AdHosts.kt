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

    private val IMG_EXT = Regex("\\.(gif|png|jpe?g|webp|avif|bmp|svg|ico)$")
    private val GIF = android.util.Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", android.util.Base64.DEFAULT)

    /**
     * 막은 요청에 줄 대신 응답. 예전엔 빈 204를 줘서, 광고·분석 스크립트가 "다 받았다"는 신호를 기다리는 사이트 코드
     * (링크 누르면 분석 전송 끝난 뒤 이동, 광고 스크립트 로딩 확인 뒤 이동 등)가 영영 멈출 수 있었다.
     * 이제 요청 종류에 맞는 정상(200) 빈 응답을 주고, 자주 쓰는 구글 광고·분석 스크립트는 기다리는 콜백을 바로 불러 주는 대역을 준다.
     */
    fun stub(r: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse {
        val host = r.url?.host?.lowercase() ?: ""
        val path = r.url?.path?.lowercase() ?: ""
        val hd = r.requestHeaders ?: emptyMap()
        fun h(k: String) = hd.entries.firstOrNull { it.key.equals(k, true) }?.value
        val accept = h("Accept") ?: ""
        val origin = h("Origin")
        val headers = HashMap<String, String>()
        headers["Cache-Control"] = "no-store"
        if (origin.isNullOrEmpty() || origin == "null") headers["Access-Control-Allow-Origin"] = "*"
        else { headers["Access-Control-Allow-Origin"] = origin; headers["Access-Control-Allow-Credentials"] = "true" }
        val (mime, body) = when {
            accept.contains("text/html") -> "text/html" to "<!doctype html><html><head></head><body></body></html>".toByteArray()
            accept.startsWith("image/") || IMG_EXT.containsMatchIn(path) -> "image/gif" to GIF
            accept.startsWith("text/css") || path.endsWith(".css") -> "text/css" to ByteArray(0)
            else -> "application/javascript" to scriptFor(host, path).toByteArray()
        }
        return android.webkit.WebResourceResponse(mime, "utf-8", 200, "OK", headers, java.io.ByteArrayInputStream(body))
    }

    private fun under(host: String, d: String) = host == d || host.endsWith(".$d")

    private fun scriptFor(host: String, path: String): String = when {
        under(host, "google-analytics.com") && path.endsWith("/ga.js") -> GA_LEGACY
        under(host, "google-analytics.com") -> GA
        under(host, "googlesyndication.com") && path.contains("adsbygoogle") -> ADSBYGOOGLE
        under(host, "doubleclick.net") && path.contains("gpt") -> GPT
        else -> "/* blocked */"
    }

    /** analytics.js 대역: ga(...) 호출의 hitCallback·준비 콜백을 바로 부름(이동을 분석 전송 뒤로 미루는 사이트용) */
    private const val GA = """(function(){var n=window.GoogleAnalyticsObject||'ga',old=window[n];
function cb(o){if(o&&typeof o==='object'&&typeof o.hitCallback==='function'){var f=o.hitCallback;setTimeout(function(){try{f()}catch(e){}},1)}}
var tr={get:function(){},set:function(){},send:function(){for(var i=0;i<arguments.length;i++)cb(arguments[i])}};
var ga=function(){var a=arguments;if(typeof a[0]==='function'){try{a[0](tr)}catch(e){}return}for(var i=0;i<a.length;i++)cb(a[i])};
ga.create=function(){return tr};ga.getByName=function(){return tr};ga.getAll=function(){return [tr]};ga.remove=function(){};ga.loaded=true;
window[n]=ga;if(old&&old.q)old.q.forEach(function(a){try{ga.apply(null,a)}catch(e){}})})();"""

    /** ga.js(_gaq) 대역 */
    private const val GA_LEGACY = """(function(){var old=window._gaq;
var tk={_trackPageview:function(){},_trackEvent:function(){},_setAccount:function(){},_setDomainName:function(){},_set:function(){}};
window._gat={_getTracker:function(){return tk},_createTracker:function(){return tk},_anonymizeIp:function(){}};
var q={push:function(){for(var i=0;i<arguments.length;i++){var a=arguments[i];
 if(typeof a==='function'){try{a()}catch(e){}}
 else if(a&&a[0]==='_set'&&a[1]==='hitCallback'&&typeof a[2]==='function'){var f=a[2];setTimeout(function(){try{f()}catch(e){}},1)}}return 0}};
window._gaq=q;if(old&&old.length)q.push.apply(q,old)})();"""

    /** adsbygoogle.js 대역: "구글 광고 스크립트 받음"으로 보이게(광고 차단 감지로 이동을 막는 사이트용) */
    private const val ADSBYGOOGLE = """(function(){var old=window.adsbygoogle;
var p={loaded:true,push:function(){[].forEach.call(document.querySelectorAll('ins.adsbygoogle:not([data-adsbygoogle-status])'),function(e){e.setAttribute('data-adsbygoogle-status','done');e.setAttribute('data-ad-status','unfilled')})}};
window.adsbygoogle=p;if(old&&old.length)p.push()})();"""

    /** gpt.js(googletag) 대역: cmd에 넣은 함수는 바로 실행, 나머지 호출은 아무 일 없이 이어지게 */
    private const val GPT = """(function(){var g=window.googletag=window.googletag||{},old=g.cmd||[];
function any(){var f=function(){return p};var p=new Proxy(f,{get:function(t,k){if(typeof k==='symbol'||k==='then'||k==='toJSON')return undefined;
 if(/^get(Slots|Targeting|TargetingKeys|AdUnitPath)$/.test(k))return function(){return k==='getAdUnitPath'?'':[]};return f}});return p}
var x=any();['pubads','companionAds','content','defineSlot','defineOutOfPageSlot','sizeMapping','enableServices','display','destroySlots','setAdIframeTitle','openConsole','disablePublisherConsole'].forEach(function(k){g[k]=function(){return x}});
g.apiReady=true;g.pubadsReady=true;g.cmd={push:function(){for(var i=0;i<arguments.length;i++)if(typeof arguments[i]==='function')try{arguments[i]()}catch(e){}return 0}};
if(old&&old.length)g.cmd.push.apply(g.cmd,old)})();"""
}
