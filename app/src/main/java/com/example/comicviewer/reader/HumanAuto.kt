package com.example.comicviewer.reader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.animation.DecelerateInterpolator
import com.example.comicviewer.MainActivity
import com.example.comicviewer.domain.SnapEngine
import com.example.comicviewer.domain.WebScripts
import kotlin.math.abs
import kotlin.random.Random

/**
 * [테스트] 사람처럼 자동넘김 (설정 > 테스트). 안 쓰면 이 파일과 "[테스트 자동넘김]" 표시 줄만 지우면 됨.
 * A 내용 맞춤 흐름: 멈추지 않고, 글·그림 많은 곳은 느리게, 여백은 빠르게.
 * B 읽고 튕기기: 화면 내용 양만큼 머문 뒤 컷 경계까지 손 플링처럼 넘김. [edge]면 잘린 컷의 첫머리에 맞춰 멈추고,
 *   앞 화면에서 이미 본 부분은 짧게 머문다.
 * C 섞기: 여백은 빨리 통과, 화면보다 긴 그림은 A처럼 흐름, 나머지는 B.
 * 공통: 다음 그림 로딩 대기, 손 대면 잠깐 멈춤(떼고 1초 뒤 이어서), 직접 넘긴 간격으로 읽는 시간 보정.
 * 내용 양 = 이미지 행 묶음별 복잡도(흑백 대비가 큰 글자·선 + 윤곽 정도) 추정. 글자 인식은 아님.
 */
class HumanAuto(private val a: MainActivity) {
    private val raw get() = a.prefs.raw

    /** 0 끔, 1 A, 2 B, 3 C */
    var mode: Int
        get() = raw.getInt("humanMode", 0)
        set(v) = raw.edit().putInt("humanMode", v).apply()
    var waitLoad: Boolean
        get() = raw.getBoolean("humanLoad", true)
        set(v) = raw.edit().putBoolean("humanLoad", v).apply()
    var touchPause: Boolean
        get() = raw.getBoolean("humanTouch", true)
        set(v) = raw.edit().putBoolean("humanTouch", v).apply()
    var learn: Boolean
        get() = raw.getBoolean("humanLearn", true)
        set(v) = raw.edit().putBoolean("humanLearn", v).apply()
    /** B: 컷 경계에서 멈추기([SnapEngine.nextCut]) */
    var edge: Boolean
        get() = raw.getBoolean("humanEdge", true)
        set(v) = raw.edit().putBoolean("humanEdge", v).apply()
    /** 보통 화면 한 장 머무는 시간(0.1초 단위). 빈 화면 0.4배, 꽉 찬 화면 2.1배. A·C 흐름 속도도 이 값 기준 */
    var readTenths: Int
        get() = raw.getInt("humanRead2", 10)
        set(v) = raw.edit().putInt("humanRead2", v).apply()
    /** 직접 넘긴 간격으로 보정한 보통 화면 시간(초), 0이면 아직 없음 */
    var learned: Float
        get() = raw.getFloat("humanLearned2", 0f)
        set(v) = raw.edit().putFloat("humanLearned2", v).apply()

    val on get() = mode != 0 && !a.prefs.two
    var running = false
        private set
    private var paused = false
    private var gen = 0
    private val h = Handler(Looper.getMainLooper())

    fun start() {
        running = true; paused = false; gen++; parsed = null; seenTo = -1f
        a.bars.showFull(true)
        go()
    }

    fun stop() {
        running = false; paused = false; gen++
        h.removeCallbacksAndMessages(null)
        stopFlow()
    }

    private fun go() = if (mode == 1) startFlow(-1) else step()

    // ---- 손 대면 잠깐 멈춤 ----
    /** 처리했으면 true(자동넘김 유지), 아니면 false(기존처럼 끔) */
    fun touchDown(): Boolean {
        if (!running || !touchPause) return false
        paused = true; gen++
        h.removeCallbacksAndMessages(null)
        stopFlow(); a.reader.pageAnim?.cancel()
        return true
    }

    /** 1초 + [extraMs](버튼으로 넘기는 애니메이션 시간) 뒤 이어서. 그때 손이 닿아 있으면 손을 뗄 때 다시 불린다 */
    fun touchUp(extraMs: Int = 0) {
        if (!running || !paused) return
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ if (running && paused && !a.reader.touching) { paused = false; gen++; go() } }, 1000L + extraMs)
    }

    // ---- 화면 정보 ----
    private var parsed: SnapEngine.Parsed? = null
    private var parsedAt = 0L

    private fun cur() = a.web.scrollY / a.density
    private fun viewH() = a.bars.visibleH(true) / a.density

    /** 더 내려갈 곳이 없는지. 화면보다 짧은 페이지도 포함하며, 불러오는 중이면 아직 모르므로 아님 */
    private fun atEnd() = a.reader.atBottom() ||
        (a.web.progress >= 100 && a.web.contentHeight > 0 && cur() >= a.web.contentHeight - viewH() - 2f)

    private fun refresh(then: () -> Unit) {
        val g = gen
        if (parsed != null && System.currentTimeMillis() - parsedAt < 1500) { then(); return }
        a.web.evaluateJavascript(WebScripts.IMGS_QUERY) { r ->
            SnapEngine.parseImgs(r)?.let { p ->
                parsed = p; parsedAt = System.currentTimeMillis()
                val c = cur(); val vh = viewH(); val url = a.web.url ?: ""
                p.imgs.filter { it.t + it.h >= c - 0.5f * vh && it.t <= c + 3f * vh && it.src.startsWith("http") }
                    .sortedBy { abs(it.t - c) }
                    .forEach {
                        a.analyzer.enqueue(it.src, url, a.prefs.colorTol, a.prefs.blackL, a.prefs.blackW)
                        a.analyzer.enqueueDensity(it.src, url)
                    }
            }
            if (g == gen && running && !paused) then()
        }
    }

    /** css 구간의 내용 양(0~1). 분석 전 그림은 0.4, 그림 없는 곳은 여백 */
    private fun dens(lo: Float, hi: Float): Float {
        val p = parsed ?: return 0.4f
        if (hi <= lo) return 0f
        var sum = 0f; var covered = 0f
        for (im in p.imgs) {
            val o0 = maxOf(lo, im.t); val o1 = minOf(hi, im.t + im.h)
            if (o1 <= o0 || im.h <= 0f) continue
            covered += o1 - o0
            val prof = a.analyzer.density(im.src)
            if (prof == null || prof.isEmpty()) { sum += (o1 - o0) * 0.4f; continue }
            val n = prof.size; val bh = im.h / n
            var i = ((o0 - im.t) / bh).toInt().coerceIn(0, n - 1)
            while (i < n) {
                val b0 = im.t + i * bh; if (b0 >= o1) break
                sum += prof[i] * (minOf(o1, b0 + bh) - maxOf(o0, b0)); i++
            }
        }
        return ((sum + (hi - lo - covered).coerceAtLeast(0f) * 0.03f) / (hi - lo)).coerceIn(0f, 1f)
    }

    private fun bands() = parsed?.let { SnapEngine.bandsOf(it, a.analyzer, a.prefs) } ?: emptyList()

    private fun baseSec() = if (learn && learned > 0f) learned else readTenths / 10f

    /** 화면 내용 배율: 빈 0.4 · 보통(0.35) 1.0 · 꽉 참 2.1 */
    private fun load(d: Float) = 0.4f + d * 1.7f

    // B: 마지막으로 넘긴 자리와, 그 전 화면에서 본 끝(css). 손으로 옮겼으면 자리가 달라 쓰지 않는다
    private var movedTo = 0f
    private var seenTo = -1f

    /** 머무는 시간을 정할 내용 양. B의 경계 멈춤은 겹치는 부분이 많을 수 있어, 이미 본 부분은 1/3만 센다 */
    private fun amount(c: Float, vh: Float): Float {
        if (mode != 2 || !edge || seenTo <= c || abs(c - movedTo) > 20f) return dens(c, c + vh)
        val s = minOf(seenTo, c + vh)
        return (dens(c, s) * (s - c) / 3f + dens(s, c + vh) * (c + vh - s)) / vh
    }

    /** B의 경계 멈춤은 보정값이 작거나 이미 본 부분이 많아도, 정한 시간의 60%(최소 0.5초)는 쉰다. 안 그러면 경계를 그냥 지나는 것처럼 보임 */
    private fun readTime(c: Float, vh: Float): Float {
        val t = (baseSec() * load(amount(c, vh)) * (0.88f + Random.nextFloat() * 0.24f)).coerceAtMost(15f)
        return if (mode == 2 && edge) maxOf(t, 0.06f * readTenths, 0.5f) else t
    }

    /** 다음 멈출 곳을 정하는 데 쓰는 그림(지금 화면과 그 아래 한 화면)의 경계 분석이 아직 안 끝났는지 */
    private fun scanning(c: Float, vh: Float) = parsed?.imgs?.any {
        it.t <= c + 2f * vh && it.t + it.h >= c && a.analyzer.isPending(it.src, a.prefs.colorTol, a.prefs.blackL, a.prefs.blackW)
    } == true

    /** 흐름 속도(px/s): 보통 내용이면 화면 85%를 (기준시간 + 0.3초)에 지나감(B와 같은 빠르기). 여백 최대 4배, 꽉 참 약 0.4배 */
    private fun speedOf(d: Float) = 0.85f * a.bars.visibleH(true) / (baseSec() + 0.3f) * (0.45f / (0.1f + d)).coerceIn(0.35f, 4f)

    private fun loaded(lo: Float, hi: Float, cb: (Boolean) -> Unit) {
        if (!waitLoad) { cb(true); return }
        a.web.evaluateJavascript(
            "(function(a,b){var y=scrollY,bad=0;[].slice.call(document.images).forEach(function(i){var q=i.getBoundingClientRect();" +
                "if(q.width<80||q.height<40)return;var t=q.top+y;if(t<b&&t+q.height>a&&!(i.complete&&i.naturalWidth>20))bad=1});return bad})($lo,$hi)"
        ) { r -> cb(r != "1") }
    }

    private fun later(sec: Float, g: Int, f: () -> Unit) {
        h.postDelayed({ if (g == gen && running && !paused) f() }, (sec * 1000).toLong())
    }

    // ---- B·C: 한 걸음 ----
    private fun step() {
        if (!running || paused) return
        if (atEnd()) { finish(); return }
        val g = gen
        refresh {
            val c = cur(); val vh = viewH(); val bs = bands()
            if (mode == 3) {
                // 여백(단색 띠)이 화면 위에 걸쳐 있으면 빠르게 통과
                bs.firstOrNull { it[0] <= c + 4f && it[1] > c + 40f }?.let { b ->
                    moveTo(b[1] - 8f, g, fast = true); return@refresh
                }
                // 경계 없이 화면보다 긴 그림이면 천천히 흐름
                if (bs.none { it[0] > c + 0.15f * vh && it[0] < c + vh } && dens(c, c + vh) < 0.3f) {
                    val next = bs.firstOrNull { it[0] >= c + vh }?.get(0)
                    val end = minOf(next?.let { it - vh + 8f } ?: (c + 1.5f * vh), c + 1.5f * vh)
                    if (end > c + 0.2f * vh) { startFlow((end * a.density).toInt()); return@refresh }
                }
            }
            later(readTime(c, vh), g) { moveTo(null, g, fast = false) }
        }
    }

    /** 다음 화면 맨 위 위치(css): 여백 끝에 맞추기 → 여백 시작을 화면 아래에 → 85% */
    private fun boundary(c: Float, vh: Float): Float {
        if (mode == 2 && edge) return SnapEngine.nextCut(parsed?.let { SnapEngine.guttersOf(it, a.analyzer, a.prefs) } ?: emptyList(), c, vh)
        val bs = bands()
        bs.filter { it[1] - 8f > c + 0.35f * vh && it[1] - 8f <= c + 0.95f * vh }.maxByOrNull { it[1] }?.let { return it[1] - 8f }
        bs.firstOrNull { it[0] + 8f - vh > c + 0.35f * vh && it[0] + 8f - vh <= c + 0.95f * vh }?.let { return it[0] + 8f - vh }
        return c + 0.85f * vh
    }

    private fun moveTo(target: Float?, g: Int, fast: Boolean, waited: Int = 0, scan: Int = 0) {
        refresh {
            val c = cur(); val vh = viewH()
            // 경계를 모른 채 넘기면 컷 중간에 서므로, 분석을 2.5초까지 기다린다
            if (target == null && mode == 2 && edge && scan < 2500 && scanning(c, vh)) {
                later(0.2f, g) { moveTo(null, g, fast, waited, scan + 200) }; return@refresh
            }
            val maxTop = a.web.contentHeight - vh
            val t = (target ?: boundary(c, vh)).coerceAtMost(maxTop)
            if (t <= c + 2f) { finishOrWait(g); return@refresh }
            loaded(t, t + vh) { ok ->
                if (g != gen || !running || paused) return@loaded
                if (!ok && waited < 5000) { later(0.3f, g) { moveTo(target, g, fast, waited + 300, scan) }; return@loaded }
                val distCss = t - c
                seenTo = c + vh; movedTo = t
                val ms = if (fast) (150 + 0.15f * distCss).coerceIn(180f, 400f) else (180 + 0.3f * distCss).coerceIn(220f, 550f)
                fling(((t - c) * a.density).toInt(), ms.toLong(), g)
            }
        }
    }

    /** 움직일 거리가 없을 때: 끝이면 끄고, 페이지를 불러오는 중이면 잠시 뒤 다시(바로 부르면 끝없이 되풀이됨) */
    private fun finishOrWait(g: Int) = if (atEnd()) finish() else later(0.5f, g) { step() }

    private fun fling(distPx: Int, ms: Long, g: Int) {
        val r = a.reader
        r.pageAnim?.cancel()
        r.animTargetY = a.web.scrollY + distPx
        var moved = 0
        r.pageAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms; interpolator = DecelerateInterpolator(1.6f) // 빠르게 출발, 길게 감속
            addUpdateListener { val v = ((it.animatedValue as Float) * distPx).toInt(); a.web.scrollBy(0, v - moved); moved = v }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(an: Animator) { if (g == gen && running && !paused) h.post { if (g == gen) step() } }
            })
            start()
        }
    }

    private fun finish() {
        a.reader.applyAuto(false)
    }

    // ---- A·C: 흐름 (endPx < 0 이면 끝없이) ----
    private var flowing = false
    private var flowEnd = -1
    private var target = 0f
    private var waitFrom = 0L // 다음 그림을 기다리기 시작한 시각(0 = 기다리지 않음)

    private val frame = object : Choreographer.FrameCallback {
        var last = 0L; var acc = 0f; var v = 0f
        override fun doFrame(t: Long) {
            if (!flowing) return
            if (last != 0L) {
                val dt = (t - last) / 1e9f
                v += (target - v) * minOf(1f, dt / 0.4f)
                acc += v * dt
                val d = acc.toInt()
                if (d != 0) { a.web.scrollBy(0, d); acc -= d }
                if (atEnd()) { stopFlow(); val g = gen; h.post { if (g == gen && running && !paused) finish() }; return }
                if (flowEnd in 0..a.web.scrollY) {
                    stopFlow(); val g = gen; h.post { if (g == gen && running && !paused) step() }; return
                }
            }
            last = t
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val tune = object : Runnable {
        override fun run() {
            if (!flowing) return
            val g = gen
            refresh {
                val c = cur(); val vh = viewH()
                val want = speedOf(dens(c + 0.2f * vh, c + 0.9f * vh))
                loaded(c + vh, c + 1.5f * vh) { ok ->
                    if (g != gen) return@loaded
                    // 깨진 그림 앞에서 계속 서 있지 않게 5초까지만 기다린다(B의 넘김과 같은 기준)
                    val now = android.os.SystemClock.uptimeMillis()
                    if (ok) waitFrom = 0L else if (waitFrom == 0L) waitFrom = now
                    target = if (ok || now - waitFrom >= 5000) want else 0f
                }
            }
            h.postDelayed(this, 400)
        }
    }

    private fun startFlow(endPx: Int) {
        stopFlow()
        flowing = true; flowEnd = endPx; target = speedOf(0.35f); waitFrom = 0L
        frame.last = 0L; frame.acc = 0f; frame.v = 0f
        Choreographer.getInstance().postFrameCallback(frame)
        h.post(tune)
    }

    private fun stopFlow() {
        flowing = false
        Choreographer.getInstance().removeFrameCallback(frame)
        h.removeCallbacks(tune)
    }

    // ---- 직접 넘긴 간격으로 읽는 시간 보정 ----
    private var lastManualAt = 0L

    fun onManualPage() {
        if (!on || !learn) return
        val now = System.currentTimeMillis()
        val el = (now - lastManualAt) / 1000f
        lastManualAt = now
        if (el < 0.8f || el > 30f) return
        val c = cur(); val vh = viewH()
        val g = gen
        val use = {
            val u = dens(c, c + vh)
            if (u >= 0.15f) {
                val s = ((el - 0.3f) / load(u)).coerceIn(0.2f, 10f)
                learned = if (learned <= 0f) s else learned * 0.8f + s * 0.2f
            }
        }
        if (parsed != null && now - parsedAt < 10_000) use()
        else a.web.evaluateJavascript(WebScripts.IMGS_QUERY) { r ->
            SnapEngine.parseImgs(r)?.let { parsed = it; parsedAt = System.currentTimeMillis() }
            if (g == gen) use()
        }
    }

    companion object {
        /** 행 묶음(너비의 1/12 높이)별 복잡도 0~1: 흑백 대비 큰 쌍(글자·선) + 윤곽 */
        fun profile(bmp: Bitmap): FloatArray {
            val w = bmp.width; val ht = bmp.height
            val step = maxOf(4, w / 12)
            val n = (ht + step - 1) / step
            val out = FloatArray(n)
            val row = IntArray(w)
            fun lum(p: Int) = (((p shr 16) and 255) * 3 + ((p shr 8) and 255) * 6 + (p and 255)) / 10
            for (b in 0 until n) {
                var text = 0; var edge = 0; var cnt = 0
                var y = b * step; val ye = minOf(ht, y + step)
                while (y < ye) {
                    bmp.getPixels(row, 0, w, 0, y, w, 1)
                    var x = 0
                    while (x + 2 < w) {
                        val l1 = lum(row[x]); val l2 = lum(row[x + 2])
                        if (abs(l1 - l2) > 40) edge++
                        if (maxOf(l1, l2) > 215 && minOf(l1, l2) < 70) text++
                        cnt++; x += 2
                    }
                    y += 2
                }
                out[b] = if (cnt == 0) 0f else minOf(1f, (text * 15f + edge * 1.2f) / cnt)
            }
            return out
        }
    }
}
