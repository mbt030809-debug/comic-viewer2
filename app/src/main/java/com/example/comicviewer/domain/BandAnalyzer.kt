package com.example.comicviewer.domain

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.webkit.CookieManager
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.abs

/**
 * 이미지를 미리 내려받아 '단색 띠'(색 차이가 허용치 이내인 연속 행, 검정/흰색/기타 단색) 위치를 이미지 높이 대비 비율(0~1)로 저장.
 * 내려받아 축소한 비트맵은 LRU로 보관해, 허용치/영역 설정을 바꿔도 다시 내려받지 않고 재분석.
 */
class BandAnalyzer {
    private fun newPool() = Executors.newFixedThreadPool(1) { r ->
        Thread(r).apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
    }

    @Volatile private var pool = newPool()
    private val cache = ConcurrentHashMap<String, List<FloatArray>>() // key -> [[startFrac, endFrac, chain], ...]
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val failures = ConcurrentHashMap<String, LongArray>() // key -> [실패 횟수, 마지막 실패 시각]
    private val bitmaps = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun key(url: String, tol: Int, left: Int, width: Int) = "$tol|$left|$width|$url"
    fun cached(url: String, tol: Int, left: Int, width: Int): List<FloatArray>? = cache[key(url, tol, left, width)]
    /** 내려받기·분석을 기다리는 중인지(실패했거나 맡긴 적이 없으면 false) */
    fun isPending(url: String, tol: Int, left: Int, width: Int) = pending.contains(key(url, tol, left, width))

    private val edges = ConcurrentHashMap<String, Array<FloatArray>>() // url -> [맨 윗줄, 맨 아랫줄] 밝기
    /** [upper] 바로 밑에 붙은 [lower]가 한 그림을 잘라 놓은 이어진 조각인지. 아직 모르면 false */
    fun continues(upper: String, lower: String): Boolean {
        val u = edges[upper] ?: return false; val l = edges[lower] ?: return false
        return sameRow(u[1], l[0])
    }
    fun shutdown() { pool.shutdownNow() }

    /** 대기 중인 분석을 모두 취소(페이지 이동 시). 진행 중이던 것은 결과를 버림 */
    fun cancelPending() {
        if (pending.isEmpty()) return
        val old = pool
        pool = newPool()
        old.shutdownNow()
        pending.clear()
    }

    /** left/width: 단색 판정에 쓸 가로 영역(이미지 너비 대비 %) */
    fun enqueue(url: String, referer: String, tol: Int, left: Int, width: Int) {
        val k = key(url, tol, left, width)
        if (cache.containsKey(k)) return
        failures[k]?.let { if (it[0] >= 3 || System.currentTimeMillis() - it[1] < 30_000) return }
        if (pool.isShutdown || !pending.add(k)) return
        try {
            pool.execute {
                try {
                    val bmp = bitmapFor(url, referer)
                    edges[url] = arrayOf(rowOf(bmp, 0), rowOf(bmp, bmp.height - 1))
                    cache[k] = bands(bmp, tol, left, width)
                    failures.remove(k)
                } catch (_: Throwable) {
                    val f = failures.getOrPut(k) { longArrayOf(0, 0) }
                    f[0]++
                    f[1] = System.currentTimeMillis()
                } finally {
                    pending.remove(k)
                }
            }
        } catch (_: RejectedExecutionException) {
            pending.remove(k)
        }
    }

    // [테스트 자동넘김] 이미지 행 묶음별 내용 양(reader/HumanAuto.profile)
    private val dens = ConcurrentHashMap<String, FloatArray>()
    fun density(url: String): FloatArray? = dens[url]
    fun enqueueDensity(url: String, referer: String) {
        val k = "dens|$url"
        if (dens.containsKey(url) || failures[k]?.let { it[0] >= 3 || System.currentTimeMillis() - it[1] < 30_000 } == true) return
        if (pool.isShutdown || !pending.add(k)) return
        try {
            pool.execute {
                try { dens[url] = com.example.comicviewer.reader.HumanAuto.profile(bitmapFor(url, referer)); failures.remove(k) }
                catch (_: Throwable) { val f = failures.getOrPut(k) { longArrayOf(0, 0) }; f[0]++; f[1] = System.currentTimeMillis() }
                finally { pending.remove(k) }
            }
        } catch (_: RejectedExecutionException) { pending.remove(k) }
    }

    /** 결과만 비움(내려받은 비트맵은 유지) */
    fun clear() { cache.clear(); failures.clear() }

    private fun bitmapFor(url: String, referer: String): Bitmap {
        bitmaps.get(url)?.let { return it }
        val bytes = download(url, referer)
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
        val w = opt.outWidth; val h = opt.outHeight
        if (w <= 0 || h <= 0) throw IllegalStateException("decode")
        var sample = 1
        while (w / sample > 400 || h / sample > 12000) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565
        }) ?: throw IllegalStateException("decode")
        bitmaps.put(url, bmp)
        return bmp
    }

    /** http→https 등 리다이렉트를 직접 따라가고, 응답 코드/크기(25MB)를 읽는 도중에 검사 */
    private fun download(url0: String, referer: String): ByteArray {
        var url = url0
        var hops = 0
        while (hops++ <= 5) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10000; conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", userAgent)
                conn.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                if (referer.isNotEmpty()) conn.setRequestProperty("Referer", referer)
                CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
                val code = conn.responseCode
                conn.headerFields?.get("Set-Cookie")?.forEach { CookieManager.getInstance().setCookie(url, it) }
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("redirect")
                    url = URL(URL(url), loc).toString()
                    continue
                }
                if (code != 200) throw IllegalStateException("http $code")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                conn.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 25_000_000) throw IllegalStateException("too big")
                    }
                }
                return out.toByteArray()
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("too many redirects")
    }

    private fun bands(bmp: Bitmap, tolPct: Int, left: Int, width: Int): List<FloatArray> {
        val bw = bmp.width; val bh = bmp.height
        val row = IntArray(bw)
        val x0 = (bw * left / 100f).toInt().coerceIn(0, bw - 1)
        val x1 = (x0 + (bw * width / 100f).toInt()).coerceIn(x0 + 1, bw)
        val n = x1 - x0
        val tol = tolPct * 255 / 100f
        val out = ArrayList<FloatArray>()
        var start = -1
        var rr = 0f; var rg = 0f; var rb = 0f
        var chain = 0f
        for (y in 0..bh) {
            var blank = false; var mr = 0f; var mg = 0f; var mb = 0f
            if (y < bh) {
                bmp.getPixels(row, 0, bw, 0, y, bw, 1)
                var sr = 0L; var sg = 0L; var sb = 0L
                for (x in x0 until x1) { val p = row[x]; sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255 }
                mr = sr.toFloat() / n; mg = sg.toFloat() / n; mb = sb.toFloat() / n
                var near = 0
                for (x in x0 until x1) {
                    val p = row[x]
                    if (abs(((p shr 16) and 255) - mr) <= tol && abs(((p shr 8) and 255) - mg) <= tol && abs((p and 255) - mb) <= tol) near++
                }
                blank = near >= n * 0.97f
                if (blank && start >= 0 && (abs(mr - rr) > tol || abs(mg - rg) > tol || abs(mb - rb) > tol)) {
                    if (y - start >= 2) out.add(floatArrayOf(start.toFloat() / bh, y.toFloat() / bh, chain))
                    start = y; rr = mr; rg = mg; rb = mb; chain = 1f
                    continue
                }
            }
            if (blank && start < 0) { start = y; rr = mr; rg = mg; rb = mb; chain = 0f }
            else if (!blank && start >= 0) {
                if (y - start >= 2) out.add(floatArrayOf(start.toFloat() / bh, y.toFloat() / bh, chain))
                start = -1
            }
        }
        return out
    }

    companion object {
        @Volatile var userAgent = ""

        private const val CELLS = 48

        /** 한 줄을 [CELLS]칸 평균 밝기(0~255)로 */
        private fun rowOf(bmp: Bitmap, y: Int): FloatArray {
            val w = bmp.width
            val row = IntArray(w)
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            return FloatArray(CELLS) { i ->
                val x0 = i * w / CELLS; val x1 = maxOf(x0 + 1, (i + 1) * w / CELLS)
                var s = 0f
                for (x in x0 until x1) { val p = row[x]; s += (((p shr 16) and 255) * 3 + ((p shr 8) and 255) * 6 + (p and 255)) / 10f }
                s / (x1 - x0)
            }
        }

        /** 맞닿은 두 줄이 이어진 그림인지: 줄 안의 밝기 변화에 비해 두 줄 차이가 작을 때. 단색 줄끼리는 이어졌다고 보지 않는다 */
        fun sameRow(a: FloatArray, b: FloatArray): Boolean {
            fun spread(r: FloatArray): Float { val m = r.average().toFloat(); return r.map { abs(it - m) }.average().toFloat() }
            val sp = maxOf(spread(a), spread(b))
            if (sp < 3f) return false
            val diff = a.indices.map { abs(a[it] - b[it]) }.average().toFloat()
            return diff <= 14f && diff <= 0.5f * sp
        }
    }
}
