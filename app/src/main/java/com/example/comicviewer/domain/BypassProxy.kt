package com.example.comicviewer.domain

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/**
 * 통신사 차단(DNS·SNI) 우회용 로컬 프록시.
 * WebView 요청을 127.0.0.1 프록시로 돌려 DoH로 주소를 풀고, TLS ClientHello(SNI)·HTTP Host를 TCP 조각으로 나눠 보낸다.
 */
object BypassProxy {
    private var server: ServerSocket? = null
    private val dnsCache = ConcurrentHashMap<String, Pair<List<InetAddress>, Long>>()
    private val now get() = System.currentTimeMillis()

    fun apply(on: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
        val exec = Executor { it.run() }
        val pc = ProxyController.getInstance()
        if (on) {
            val port = start()
            pc.setProxyOverride(ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").build(), exec) {}
        } else pc.clearProxyOverride(exec) {}
    }

    @Synchronized private fun start(): Int {
        server?.let { return it.localPort }
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        server = ss
        thread(isDaemon = true, name = "bypass-accept") {
            while (true) {
                val c = try { ss.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { handle(c) }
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
                val buf = ByteArray(16384)
                val n = inp.read(buf)
                if (n <= 0) { c.close(); remote.close(); return }
                writeSplit(remote.getOutputStream(), buf, n, host)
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
            thread(isDaemon = true) { pipe(r.getInputStream(), c.getOutputStream(), c, r) }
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

    private fun connect(host: String, port: Int): Socket {
        var last: Exception? = null
        for (ip in resolve(host)) {
            try {
                return Socket().apply { tcpNoDelay = true; connect(InetSocketAddress(ip, port), 10000) }
            } catch (e: Exception) { last = e }
        }
        throw last ?: java.io.IOException("resolve failed: $host")
    }

    private fun resolve(host: String): List<InetAddress> {
        val h = host.trim('[', ']')
        if (h.all { it.isDigit() || it == '.' } || h.contains(':')) return listOf(InetAddress.getByName(h))
        dnsCache[h]?.let { if (it.second > now) return it.first }
        for (ep in listOf("https://1.1.1.1/dns-query?name=$h&type=A", "https://8.8.8.8/resolve?name=$h&type=A")) {
            try {
                val conn = URL(ep).openConnection() as HttpsURLConnection
                conn.connectTimeout = 4000; conn.readTimeout = 4000
                conn.setRequestProperty("Accept", "application/dns-json")
                val ans = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("Answer") ?: continue
                val ips = (0 until ans.length()).map { ans.getJSONObject(it) }.filter { it.optInt("type") == 1 }
                    .map { InetAddress.getByName(it.getString("data")) }
                if (ips.isNotEmpty()) { dnsCache[h] = ips to now + 300_000; return ips }
            } catch (_: Exception) {}
        }
        return InetAddress.getAllByName(h).toList()
    }
}
