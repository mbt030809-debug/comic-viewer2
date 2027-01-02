package com.example.comicviewer.domain

import com.example.comicviewer.data.AppPrefs
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.abs

/** 단색 띠 경계 멈춤·건너뜀 목표 위치 계산 엔진 */
object SnapEngine {
    class Img(val src: String, val t: Float, val h: Float)
    class Parsed(val imgs: List<Img>, val blk: List<FloatArray>)

    fun parseImgs(raw: String?): Parsed? = try {
        val o = JSONObject(JSONTokener(raw ?: "").nextValue() as String)
        val a = o.getJSONArray("imgs")
        val bk = o.optJSONArray("blk")
        Parsed(
            List(a.length()) { a.getJSONObject(it).let { j -> Img(j.getString("s"), j.getDouble("t").toFloat(), j.getDouble("h").toFloat()) } },
            if (bk == null) emptyList() else List(bk.length()) { bk.getJSONObject(it).let { j -> floatArrayOf(j.getDouble("t").toFloat(), j.getDouble("h").toFloat()) } }
        )
    } catch (_: Exception) {
        null
    }

    /** css px 단위의 단색 띠 목록 [top, bottom, 최소높이, chain] */
    fun bandsOf(p: Parsed, analyzer: BandAnalyzer, prefs: AppPrefs): List<FloatArray> {
        val raw = ArrayList<FloatArray>()
        var maxBottom = Float.NEGATIVE_INFINITY
        val blackH = prefs.blackH
        val gapCap = maxOf(blackH * 6f, 400f)
        p.imgs.forEachIndexed { i, im ->
            analyzer.cached(im.src, prefs.colorTol, prefs.blackL, prefs.blackW)?.forEach {
                val edge = it[0] * im.h <= 4f || (1f - it[1]) * im.h <= 4f
                val req = if (edge) blackH.toFloat() else maxOf(2f * blackH, 0.15f * im.h)
                raw.add(floatArrayOf(im.t + it[0] * im.h, im.t + it[1] * im.h, req, it[2]))
            }
            if (i > 0) {
                val gap = im.t - maxBottom
                if (gap > 0f && gap <= gapCap && p.blk.none { it[0] < im.t && it[0] + it[1] > maxBottom }) {
                    raw.add(floatArrayOf(maxBottom, im.t, blackH.toFloat(), 0f))
                }
            }
            maxBottom = maxOf(maxBottom, im.t + im.h)
        }
        raw.sortBy { it[0] }
        val merged = ArrayList<FloatArray>()
        for (b in raw) {
            val last = merged.lastOrNull()
            if (last != null && b[0] - last[1] <= 8f && b[3] == 0f) {
                last[1] = maxOf(last[1], b[1])
                last[2] = minOf(last[2], b[2])
            } else {
                merged.add(floatArrayOf(b[0], b[1], b[2], b[3]))
            }
        }
        return merged.filter { it[1] - it[0] >= it[2] }
    }

    /**
     * 컷 사이 여백 목록 [top, bottom](css, 위에서부터). [bandsOf]와 달리 '경계 멈춤' 설정의 최소 높이로 거르지 않아
     * 긴 그림 안의 좁은 여백도 들어간다. 그림이 시작하는 자리도 높이 0인 경계([2] = [JOIN])로 넣는다.
     * 단, 한 그림을 잘라 놓은 이어진 조각이면 컷 중간이므로 넣지 않는다
     */
    fun guttersOf(p: Parsed, analyzer: BandAnalyzer, prefs: AppPrefs): List<FloatArray> {
        val raw = ArrayList<FloatArray>()
        val joins = ArrayList<Float>()
        var maxBottom = Float.NEGATIVE_INFINITY
        var above: Img? = null // 바로 위 그림(가장 아래까지 내려온 것)
        for (im in p.imgs) {
            analyzer.cached(im.src, prefs.colorTol, prefs.blackL, prefs.blackW)
                ?.forEach { raw.add(floatArrayOf(im.t + it[0] * im.h, im.t + it[1] * im.h, it[2])) }
            val gap = im.t - maxBottom
            if (gap > 0f && gap <= 400f && p.blk.none { it[0] < im.t && it[0] + it[1] > maxBottom }) raw.add(floatArrayOf(maxBottom, im.t, 0f))
            // 옆으로 나란하거나 겹친 그림(gap < -2)은 새 경계가 아님
            if (gap > 2f || (gap >= -2f && above?.let { analyzer.continues(it.src, im.src) } != true)) joins.add(im.t)
            if (im.t + im.h > maxBottom) { maxBottom = im.t + im.h; above = im }
        }
        return addJoins(mergeGutters(raw), joins)
    }

    /** 그림 시작 자리를 경계로 더한다. 여백에 닿아 있으면 따로 넣지 않고 그 여백을 확실한 경계로 올린다 */
    fun addJoins(gutters: List<FloatArray>, joins: List<Float>): List<FloatArray> {
        val out = ArrayList(gutters)
        for (y in joins) {
            val g = gutters.firstOrNull { y >= it[0] - 2f && y <= it[1] + THIN }
            if (g != null) g[2] = JOIN else out.add(floatArrayOf(y, y, JOIN))
        }
        out.sortBy { it[0] }
        return out
    }

    /** 맞닿은 띠를 합친다. 색이 바뀐 띠([2] = 1)는 합치지 않는다: 그라데이션이나 컷의 단색 배경이 여백에 딸려 들어가지 않게([bandsOf]와 같은 기준) */
    fun mergeGutters(raw: MutableList<FloatArray>): List<FloatArray> {
        raw.sortBy { it[0] }
        val out = ArrayList<FloatArray>()
        for (b in raw) {
            val last = out.lastOrNull()
            if (last != null && b[0] - last[1] <= 2f && b[2] == 0f) last[1] = maxOf(last[1], b[1]) else out.add(b)
        }
        return out.filter { it[1] - it[0] >= THIN }
    }

    private const val THIN = 12f  // 이보다 좁으면 글줄 사이 틈일 수 있어 경계로 보지 않음
    private const val CLEAR = 24f // 이만큼 넓으면 확실한 컷 경계
    private const val JOIN = 2f   // 경계의 [2]: 그림이 시작하는 자리(높이와 상관없이 확실한 경계)

    /**
     * 컷 경계에 맞춘 다음 화면 맨 위(css). 지금 화면([c]~[c]+[vh])에서 아직 안 보인 내용은 건너뛰지 않는다.
     * 1. 화면 아래에서 잘린 컷(또는 여백 다음 컷)의 첫머리를 맨 위로. 넓은 여백을 먼저 믿고, 여백은 길어도 한 번에 지나간다
     * 2. 컷이 화면보다 길면 컷 끝을 화면 맨 아래에. 한 번에 못 가면 비슷한 거리로 둘로 나누고, 끝이 멀면 85%
     */
    fun nextCut(gutters: List<FloatArray>, c: Float, vh: Float): Float {
        val bottom = c + vh + 2f // 스크롤은 px 로 버려져 화면 아래에 맞춘 경계가 살짝 밑에 남을 수 있음
        fun pad(g: FloatArray) = minOf(12f, (g[1] - g[0]) / 2f)
        fun head(g: FloatArray) = g[1] - pad(g)
        fun last(minH: Float) = gutters.lastOrNull { (it[2] == JOIN || it[1] - it[0] >= minH) && it[0] <= bottom && head(it) >= c + 0.12f * vh }
        /** 그 여백 다음 컷이 지금은 아래가 잘렸지만 첫머리를 맨 위로 올리면 다 보이는지(이미 다 보이는 컷은 아님) */
        fun fits(g: FloatArray) = gutters.firstOrNull { it[0] > g[1] }?.let { it[0] > bottom && it[0] <= head(g) + vh } == true
        val clear = last(CLEAR); val thin = last(THIN)
        if (clear != null && (head(clear) >= c + 0.5f * vh || fits(clear))) return head(clear)
        if (thin != null && (head(thin) >= c + 0.25f * vh || fits(thin))) return head(thin)
        val end = gutters.firstOrNull { it[0] > bottom } ?: return c + 0.85f * vh
        val d = end[0] + pad(end) - vh - c
        return c + when {
            d < 0.2f * vh -> 0.5f * vh
            d <= 0.85f * vh -> d
            d <= 1.7f * vh -> d / 2f
            else -> 0.85f * vh
        }
    }

    /** 이동 목표를 단색 띠 앞/뒤로 조정. 해당 없으면 null(일반 이동) */
    fun computeSnap(
        parsed: Parsed,
        analyzer: BandAnalyzer,
        prefs: AppPrefs,
        curPx: Int,
        dist: Int,
        viewH: Int,
        viewTop: Int,
        density: Float
    ): Int? {
        val bands = bandsOf(parsed, analyzer, prefs)
        val cur = (curPx + viewTop) / density
        val hCss = viewH / density
        val visH = if (prefs.two) 2 * hCss else hCss
        val d = abs(dist) / density
        val tol = 12f
        val m = prefs.skipTopPct / 100f * hCss
        val mb = prefs.stopBottomPct / 100f * hCss
        if (prefs.skipBand) {
            if (dist > 0) {
                val minMove = (prefs.ignorePct / 100f) * d
                val b = bands.firstOrNull { abs(it[0] + mb - (cur + visH)) <= tol }
                    ?: bands.firstOrNull { it[0] > cur && it[0] < cur + visH - tol && (it[1] - m - cur) >= minMove }
                if (b != null) {
                    val t = ((b[1] - m - cur) * density).toInt()
                    if (t > 4) return t
                }
            } else {
                bands.lastOrNull { abs(it[1] - cur) <= tol || abs(it[1] - m - cur) <= tol }?.let { b ->
                    val t = ((b[0] + m - visH - cur) * density).toInt()
                    if (t < -4) return t
                }
            }
        }
        val landed = prefs.skipBand && bands.any { abs(it[1] - m - cur) <= tol }
        val ig = if (landed) 0f else (prefs.ignorePct / 100f) * d
        val res = if (dist > 0) {
            val b = bands.filter { it[0] + mb >= cur + visH + maxOf(ig, tol + 1f) && it[0] + mb <= cur + visH + d }.minByOrNull { it[0] } ?: return null
            ((b[0] + mb - visH - cur) * density).toInt()
        } else {
            val b = bands.filter { it[1] <= cur - maxOf(ig, tol + 1f) && it[1] >= cur - d }.maxByOrNull { it[1] } ?: return null
            -((cur - b[1]) * density).toInt()
        }
        return if (abs(res) < 4) null else res
    }
}
