package com.example.comicviewer.domain

import android.content.SharedPreferences
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/**
 * 통신사 차단(DNS·SNI) 우회용 로컬 프록시.
 * WebView 요청을 127.0.0.1 프록시로 돌려 DoH로 주소를 풀고, TLS ClientHello(SNI)·HTTP Host를 TCP 조각으로 나눠 보낸다.
 * 역방향 우회(reverse bypass)를 지원하는 WebView에서는 차단으로 학습된 도메인만 프록시를 거치고, 나머지는 직접 연결(HTTP/3 포함)한다.
 */
object BypassProxy {
    private var server: ServerSocket? = null
    private val dnsCache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
    private val inflight = ConcurrentHashMap<String, Future<List<InetAddress>>>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    private val now get() = System.currentTimeMillis()
    private var prefs: SharedPreferences? = null
    private val hosts = ConcurrentHashMap.newKeySet<String>() // 프록시를 거칠(차단된) 도메인
    @Volatile private var on = false
    @Volatile private var reverse = false

    fun init(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        p.getStringSet("bypass_hosts", null)?.let { hosts.addAll(it) }
        // 지난 실행의 DoH 결과: 만료 상태로 넣어 즉시 연결에 쓰고, 갱신은 뒤에서
        runCatching {
            val o = JSONObject(p.getString("dns_cache", null) ?: return@runCatching)
            o.keys().forEach { h ->
                val a = o.getJSONArray(h)
                dnsCache[h] = (0 until a.length()).map { InetAddress.getByName(a.getString(it)) } to 0L
            }
        }
    }

    @Synchronized private fun persist(h: String, ips: List<InetAddress>) {
        val p = prefs ?: return
        val saved = runCatching { JSONObject(p.getString("dns_cache", null) ?: "{}") }.getOrNull()
        val next = ips.mapNotNull { it.hostAddress }
        // 주소가 그대로면(순서만 다른 것 포함) 쓰지 않는다. 유효 시간은 저장하지 않으므로(불러올 때 늘 만료 상태) 영향 없음
        val old = saved?.optJSONArray(h)
        if (old != null && (0 until old.length()).map { old.optString(it) }.toSet() == next.toSet()) return
        val o = saved?.takeIf { it.length() < 300 } ?: JSONObject()
        o.put(h, JSONArray(next))
        p.edit().putString("dns_cache", o.toString()).apply()
    }

    fun apply(on: Boolean, done: () -> Unit = {}) {
        this.on = on
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
        val exec = Executor { it.run() }
        val pc = ProxyController.getInstance()
        if (on) {
            val port = start()
            reverse = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)
            val b = ProxyConfig.Builder().addProxyRule("127.0.0.1:$port")
            if (reverse) {
                hosts.forEach { b.addBypassRule(it); b.addBypassRule("*.$it") }
                b.setReverseBypassEnabled(true)
            }
            pc.setProxyOverride(b.build(), exec) { done() }
        } else pc.clearProxyOverride(exec) { done() }
    }

    /** 차단으로 보이는 호스트를 우회 목록에 추가. 새로 추가돼 다시 불러와야 하면 true(적용 후 [done] 호출). */
    fun learn(host: String?, done: () -> Unit): Boolean {
        val d = domainOf(host ?: return false) ?: return false
        if (!on || !reverse || !hosts.add(d)) return false
        prefs?.edit()?.putStringSet("bypass_hosts", HashSet(hosts))?.apply()
        apply(true, done)
        return true
    }

    /** 학습한 차단 도메인 목록 비우기(우회를 끌 때). 다시 켜면 차단될 때 새로 학습한다 */
    fun forget() {
        hosts.clear()
        prefs?.edit()?.remove("bypass_hosts")?.apply()
    }

    /** 이 호스트를 우회 프록시로 보낼지(WebView 규칙과 같은 기준) */
    private fun uses(host: String): Boolean {
        val d = domainOf(host) ?: return false
        return !reverse || d in hosts
    }

    /** 앱이 직접 여는 HTTP 연결(단색 띠 분석 이미지 등)도 WebView와 같은 기준으로 우회 프록시를 거치게 한다. */
    private fun installSelector(port: Int) {
        val def = ProxySelector.getDefault()
        val local = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                val h = uri.host
                return if (on && h != null && uses(h)) local else def?.select(uri) ?: listOf(Proxy.NO_PROXY)
            }
            override fun connectFailed(uri: URI?, sa: SocketAddress?, e: java.io.IOException?) {
                if (def != null && uri != null && sa != null && e != null) def.connectFailed(uri, sa, e)
            }
        })
    }

    /** a.b.example.com → example.com, x.comic.co.kr → comic.co.kr */
    fun domainOf(host: String): String? {
        val h = host.lowercase().trim('.')
        if (h.isEmpty() || h.all { it.isDigit() || it == '.' } || h.contains(':')) return null
        val p = h.split('.')
        if (p.size <= 2) return h
        val sld = setOf("co", "or", "ne", "go", "ac", "re", "pe", "com", "net", "org", "edu", "gov")
        val n = if (p.last().length == 2 && p[p.size - 2] in sld) 3 else 2
        return p.takeLast(n).joinToString(".")
    }

    @Synchronized private fun start(): Int {
        server?.let { return it.localPort }
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        server = ss
        installSelector(ss.localPort)
        thread(isDaemon = true, name = "bypass-accept") {
            while (true) {
                val c = try { ss.accept() } catch (_: Exception) { break }
                pool.execute { handle(c) }
            }
        }
        return ss.localPort
    }

    private fun handle(c: Socket) {
        var remote: Socket? = null
        try {
            c.soTimeout = 30000
            val inp = BufferedInputStream(c.getInputStream())
            val head = readHead(inp) ?: return c.close()
            val lines = head.split("\r\n")
            val (method, target, ver) = lines[0].split(" ").let { if (it.size < 3) return c.close() else Triple(it[0], it[1], it[2]) }
            if (method == "CONNECT") {
                val host = target.substringBeforeLast(':')
                val port = target.substringAfterLast(':').toIntOrNull() ?: 443
                remote = connect(host, port)
                c.getOutputStream().apply { write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray()); flush() }
                val buf = ByteArray(17408)
                var n = inp.read(buf)
                if (n <= 0) { c.close(); remote.close(); return }
                val recLen = if (n >= 5 && buf[0] == 0x16.toByte()) ((buf[3].toInt() and 0xff) shl 8) or (buf[4].toInt() and 0xff) else -1
                while (recLen > 0 && n < 5 + recLen && n < buf.size) { val k = inp.read(buf, n, minOf(5 + recLen, buf.size) - n); if (k < 0) break; n += k }
                if (recLen > 1 && n >= 5 + recLen) writeRecordSplit(remote.getOutputStream(), buf, n, recLen, host)
                else writeSplit(remote.getOutputStream(), buf, n, host)
            } else {
                val u = URL(target)
                val host = u.host
                remote = connect(host, if (u.port > 0) u.port else 80)
                val sb = StringBuilder("$method ${u.file.ifEmpty { "/" }} $ver\r\n")
                lines.drop(1).filter { it.isNotEmpty() && !it.startsWith("Proxy-Connection", true) && !it.startsWith("Connection:", true) }
                    .forEach { sb.append(it).append("\r\n") }
                sb.append("Connection: close\r\n\r\n")
                val bytes = sb.toString().toByteArray()
                writeSplit(remote.getOutputStream(), bytes, bytes.size, host)
            }
            c.soTimeout = 0
            val r = remote
            pool.execute { pipe(r.getInputStream(), c.getOutputStream(), c, r) }
            pipe(inp, r.getOutputStream(), c, r)
        } catch (_: Exception) {
            try { c.close() } catch (_: Exception) {}
            try { remote?.close() } catch (_: Exception) {}
        }
    }

    private fun readHead(inp: InputStream): String? {
        val out = ByteArrayOutputStream()
        var m = 0
        while (out.size() < 32768) {
            val b = inp.read()
            if (b < 0) return null
            out.write(b)
            m = when {
                b == '\r'.code && (m == 0 || m == 2) -> m + 1
                b == '\n'.code && (m == 1 || m == 3) -> m + 1
                else -> 0
            }
            if (m == 4) return out.toString("ISO-8859-1").trimEnd()
        }
        return null
    }

    /** 호스트 이름 중간에서 잘라 두 TCP 조각으로 전송(DPI가 SNI·Host를 한 번에 못 읽게). */
    /** TLS ClientHello를 SNI 중간에서 두 TLS 레코드로 나눠 보낸다(TCP 분할을 재조립하는 통신사 DPI 대응). */
    private fun writeRecordSplit(o: OutputStream, buf: ByteArray, n: Int, len: Int, host: String) {
        val hb = host.toByteArray()
        var idx = -1
        outer@ for (i in 5..5 + len - hb.size) {
            for (j in hb.indices) if (buf[i + j] != hb[j]) continue@outer
            idx = i; break
        }
        val cut = if (idx > 5) (idx - 5 + maxOf(1, hb.size / 2)).coerceIn(1, len - 1) else 1
        fun rec(off: Int, l: Int) = byteArrayOf(buf[0], buf[1], buf[2], (l shr 8).toByte(), l.toByte()) + buf.copyOfRange(5 + off, 5 + off + l)
        o.write(rec(0, cut)); o.flush()
        Thread.sleep(5)
        o.write(rec(cut, len - cut))
        if (n > 5 + len) o.write(buf, 5 + len, n - 5 - len)
        o.flush()
    }

    private fun writeSplit(o: OutputStream, buf: ByteArray, n: Int, host: String) {
        val hb = host.toByteArray()
        var idx = -1
        outer@ for (i in 0..n - hb.size) {
            for (j in hb.indices) if (buf[i + j] != hb[j]) continue@outer
            idx = i; break
        }
        val cut = if (idx >= 0) idx + maxOf(1, hb.size / 2) else minOf(1, n)
        o.write(buf, 0, cut); o.flush()
        Thread.sleep(5)
        if (n > cut) { o.write(buf, cut, n - cut); o.flush() }
    }

    private fun pipe(i: InputStream, o: OutputStream, a: Socket, b: Socket) {
        val buf = ByteArray(16384)
        try {
            while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); o.flush() }
        } catch (_: Exception) {
        } finally {
            try { a.close() } catch (_: Exception) {}
            try { b.close() } catch (_: Exception) {}
        }
    }

    /** 여러 IP를 250ms 간격으로 동시에 시도해 먼저 붙는 쪽을 쓴다(Happy Eyeballs). */
    private fun connect(host: String, port: Int): Socket {
        val h = host.trim('[', ']')
        val old = dnsCache[h]
        val stale = old != null && old.second < now
        return try {
            connectTo(resolve(host), port, if (stale) 2500 else 8000) // 만료된(저장된) IP는 짧게만 기다림
        } catch (e: Exception) {
            if (old == null) throw e
            dnsCache.remove(h, old) // 그 사이 새로 조회된 값이 있으면 그대로 쓴다
            connectTo(resolve(host), port, 8000) // 저장된 IP가 바뀐 경우 새로 조회해 한 번 더
        }
    }

    private fun connectTo(ips: List<InetAddress>, port: Int, timeout: Int): Socket {
        if (ips.size == 1) return Socket().apply { tcpNoDelay = true; connect(InetSocketAddress(ips[0], port), timeout) }
        val won = java.util.concurrent.atomic.AtomicBoolean(false)
        val cs = ExecutorCompletionService<Socket>(pool)
        val list = ips.take(3)
        list.forEachIndexed { i, ip ->
            cs.submit(Callable {
                if (i > 0) Thread.sleep(250L * i)
                if (won.get()) throw java.io.IOException("skip")
                val s = Socket().apply { tcpNoDelay = true; connect(InetSocketAddress(ip, port), timeout) }
                if (!won.compareAndSet(false, true)) { s.close(); throw java.io.IOException("late") }
                s
            })
        }
        var last: Exception? = null
        repeat(list.size) {
            try { return cs.take().get() } catch (e: Exception) { last = e }
        }
        throw last ?: java.io.IOException("connect failed")
    }

    private fun resolve(host: String): List<InetAddress> {
        val h = host.trim('[', ']')
        if (h.all { it.isDigit() || it == '.' } || h.contains(':')) return listOf(InetAddress.getByName(h))
        dnsCache[h]?.let { (ips, exp) ->
            if (exp < now) lookup(h)          // 만료돼도 기존 값으로 즉시 연결, 갱신은 뒤에서
            return ips
        }
        return try { lookup(h).get(3, TimeUnit.SECONDS) } catch (_: Exception) { InetAddress.getAllByName(h).toList() }
    }

    /** 같은 호스트 동시 조회는 한 번만(in-flight 공유). */
    private fun lookup(h: String): Future<List<InetAddress>> = inflight.computeIfAbsent(h) {
        pool.submit(Callable {
            try {
                val ips = try { doh(h).also { persist(h, it) } } catch (_: Exception) { InetAddress.getAllByName(h).toList() }
                ips.also { dnsCache[h] = it to now + 600_000 }
            } finally { inflight.remove(h) }
        })
    }

    /** Cloudflare·Google DoH를 동시에 물어 먼저 온 답을 쓴다. 둘 다 실패하면 예외(호출 쪽에서 시스템 DNS, 저장 안 함). */
    private fun doh(h: String): List<InetAddress> {
        val cs = ExecutorCompletionService<List<InetAddress>>(pool)
        listOf("https://1.1.1.1/dns-query?name=$h&type=A", "https://8.8.8.8/resolve?name=$h&type=A").forEach { ep ->
            cs.submit(Callable {
                val conn = URL(ep).openConnection() as HttpsURLConnection
                conn.connectTimeout = 2000; conn.readTimeout = 2000
                conn.setRequestProperty("Accept", "application/dns-json")
                val ans = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("Answer")
                    ?: throw java.io.IOException("no answer")
                (0 until ans.length()).map { ans.getJSONObject(it) }.filter { it.optInt("type") == 1 }
                    .map { InetAddress.getByName(it.getString("data")) }.ifEmpty { throw java.io.IOException("no A") }
            })
        }
        repeat(2) { runCatching { cs.poll(2500, TimeUnit.MILLISECONDS)?.get() }.getOrNull()?.let { return it } }
        throw java.io.IOException("doh failed")
    }
}
