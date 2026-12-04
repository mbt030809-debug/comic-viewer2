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
