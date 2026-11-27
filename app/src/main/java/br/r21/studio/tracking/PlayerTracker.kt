package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Origin
import br.r21.studio.domain.TrackSample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

const val TRACKER_ENGINE_VERSION = 2

data class TrackerConfig(
    val showThreshold: Float = 0.52f,
    val lostThreshold: Float = 0.45f,
    val reacquireThreshold: Float = 0.64f,
    val lostAfterMisses: Int = 3,
    val reacquireEvery: Int = 2,
    val cutLumaDiff: Float = 30f,
    val scales: FloatArray = floatArrayOf(0.93f, 1f, 1.07f),
)

/**
 * Rastreador de objeto único inicializado pelo usuário (sem identificação facial).
 * Combina correspondência NCC de luminância (modelo âncora + adaptativo), histograma de
 * aparência (uniforme, só dentro do clipe), predição alfa-beta, janela de busca adaptativa,
 * detecção de cortes de cena, avaliação de ambiguidade e reaquisição estrita.
 */
class PlayerTracker(private val cfg: TrackerConfig = TrackerConfig()) : FrameTracker {
    private var gw = 12
    private var gh = 28
    private lateinit var anchor: FloatArray
    private lateinit var adaptive: FloatArray
    private lateinit var anchorHist: FloatArray
    private lateinit var scratch: FloatArray
    private var cx = 0f; private var cy = 0f
    private var bw = 0f; private var bh = 0f
    private var baseW = 0f; private var baseH = 0f
    private var vx = 0f; private var vy = 0f
    private var lost = false
    private var misses = 0
    private var lostFrames = 0
    private var prevSig: FloatArray? = null
    private var frameW = 0; private var frameH = 0
    override val cutsUs = ArrayList<Long>()
    val isLost get() = lost
    fun shift(dx: Float, dy: Float) { cx += dx; cy += dy }
    val centerX get() = cx
    val centerY get() = cy

    override fun init(f: AFrame, box: NBox): TrackSample {
        frameW = f.w; frameH = f.h
        cx = box.cx * f.w; cy = box.cy * f.h
        bw = max(8f, box.w * f.w); bh = max(12f, box.h * f.h)
        baseW = bw; baseH = bh
        gh = 28
        gw = (gh * bw / bh).toInt().coerceIn(8, 28)
        scratch = FloatArray(gw * gh)
        anchor = FloatArray(gw * gh)
        if (!sampleNorm(f, cx, cy, bw, bh, anchor)) java.util.Arrays.fill(anchor, 0f)
        adaptive = anchor.copyOf()
        anchorHist = hist(f, cx, cy, bw, bh)
        prevSig = signature(f)
        vx = 0f; vy = 0f; lost = false; misses = 0; lostFrames = 0
        return sample(f.ptsUs, true, 1f, Origin.USER)
    }

    override fun step(f: AFrame): TrackSample {
        // 1) corte de cena
        val sig = signature(f)
        val cut = prevSig?.let { isCut(it, sig) } ?: false
        prevSig = sig
        if (cut) {
            cutsUs.add(f.ptsUs)
            lost = true; lostFrames = 0; misses = cfg.lostAfterMisses; vx = 0f; vy = 0f
        }

        if (lost) {
            lostFrames++
            if (cut || lostFrames % cfg.reacquireEvery == 0) {
                val r = reacquire(f, cut)
                if (r != null) return r
            }
            return sample(f.ptsUs, false, 0f, Origin.TRACKED)
        }

        // 2) predição + busca local
        val px = cx + vx
        val py = cy + vy
        val rx = bw * 0.9f + 2.5f * abs(vx) + 6f
        val ry = bh * 0.6f + 2.5f * abs(vy) + 6f
        val step = max(2f, bw / 6f)
        val cands = searchCandidates(f, px, py, rx, ry, step, 4)
        var best: Cand? = null
        var second: Cand? = null
        for (c in cands) {
            refine(f, c)
            scoreCand(f, c, px, py)
        }
        cands.sortByDescending { it.score }
        if (cands.isNotEmpty()) best = cands[0]
        for (c in cands.drop(1)) {
            if (distance(c, best!!) > bh * 0.45f) { second = c; break }
        }
        if (best == null) return missed(f)
        var conf = best.score
        if (second != null && second.score > best.score - 0.04f && second.score > cfg.showThreshold) conf *= 0.85f // ambíguo

        if (conf < cfg.lostThreshold) return missed(f)
        misses = 0
        // atualização alfa-beta
        val rxm = best.x - px
        val rym = best.y - py
        cx = px + 0.75f * rxm
        cy = py + 0.75f * rym
        vx = (vx + 0.35f * rxm).coerceIn(-bw * 1.2f, bw * 1.2f)
        vy = (vy + 0.35f * rym).coerceIn(-bh * 0.6f, bh * 0.6f)
        bw = (bw + 0.3f * (best.w - bw)).coerceIn(baseW * 0.4f, baseW * 3f)
        bh = (bh + 0.3f * (best.h - bh)).coerceIn(baseH * 0.4f, baseH * 3f)
        if (conf >= 0.72f && second == null) updateTemplate(f)
        return sample(f.ptsUs, conf >= cfg.showThreshold, conf, Origin.TRACKED)
    }

    private fun missed(f: AFrame): TrackSample {
        misses++
        vx *= 0.6f; vy *= 0.6f
        if (misses >= cfg.lostAfterMisses) { lost = true; lostFrames = 0 }
        return sample(f.ptsUs, false, 0f, Origin.TRACKED)
    }

    private fun reacquire(f: AFrame, cut: Boolean): TrackSample? {
        // janela cresce com o tempo perdido (limite físico de deslocamento); corte = quadro inteiro
        val grow = if (cut) 10f else (1.5f + lostFrames * 0.12f)
        val rx = min(f.w.toFloat(), bw * grow + 10f)
        val ry = min(f.h.toFloat(), bh * grow + 10f)
        val step = max(3f, bw / 4f)
        val cands = searchCandidates(f, cx, cy, rx, ry, step, 5)
        var best: Cand? = null
        for (c in cands) {
            refine(f, c)
            scoreCand(f, c, cx, cy, usePrior = false)
            if (best == null || c.score > best.score) best = c
        }
        val b = best ?: return null
        val strict = if (cut) cfg.reacquireThreshold + 0.04f else cfg.reacquireThreshold
        // ambiguidade: dois candidatos distantes e equivalentes -> não aceita
        for (c in cands) {
            if (c !== b && c.score > b.score - 0.03f && distance(c, b) > bh * 0.6f) return null
        }
        if (b.score < strict) return null
        cx = b.x; cy = b.y
        bw = (b.w).coerceIn(baseW * 0.4f, baseW * 3f); bh = (b.h).coerceIn(baseH * 0.4f, baseH * 3f)
        vx = 0f; vy = 0f
        lost = false; misses = 0; lostFrames = 0
        return sample(f.ptsUs, true, b.score, Origin.REACQUIRED)
    }

    // ---------- candidatos ----------
    private class Cand(var x: Float, var y: Float, var w: Float, var h: Float, var ncc: Float) {
        var score = 0f
    }

    private fun distance(a: Cand, b: Cand) = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))

    private fun searchCandidates(f: AFrame, px: Float, py: Float, rx: Float, ry: Float, step: Float, topK: Int): ArrayList<Cand> {
        val top = ArrayList<Cand>()
        val x0 = max(0f, px - rx); val x1 = min(f.w - 1f, px + rx)
        val y0 = max(0f, py - ry); val y1 = min(f.h - 1f, py + ry)
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                for (s in cfg.scales) {
                    val w = bw * s; val h = bh * s
                    if (!sampleNorm(f, x, y, w, h, scratch)) continue
                    val n = dot(adaptive, scratch)
                    insertTop(top, topK, x, y, w, h, n, step * 3f)
                }
                x += step
            }
            y += step
        }
        return top
    }

    private fun insertTop(top: ArrayList<Cand>, k: Int, x: Float, y: Float, w: Float, h: Float, n: Float, nms: Float) {
        // supressão local: candidatos muito próximos competem entre si
        for (i in top.indices) {
            val c = top[i]
            if (abs(c.x - x) < nms && abs(c.y - y) < nms) {
                if (n > c.ncc) { c.x = x; c.y = y; c.w = w; c.h = h; c.ncc = n }
                return
            }
        }
        if (top.size < k) { top.add(Cand(x, y, w, h, n)); return }
        var worst = 0
        for (i in 1 until top.size) if (top[i].ncc < top[worst].ncc) worst = i
        if (n > top[worst].ncc) top[worst] = Cand(x, y, w, h, n)
    }

    private fun refine(f: AFrame, c: Cand) {
        var bx = c.x; var by = c.y; var bwv = c.w; var bhv = c.h; var bn = c.ncc
        for (iter in 0 until 2) {
            val st = if (iter == 0) 2f else 1f
            for (dy in -1..1) for (dx in -1..1) for (s in floatArrayOf(0.97f, 1f, 1.03f)) {
                val x = bx + dx * st; val y = by + dy * st; val w = bwv * s; val h = bhv * s
                if (!sampleNorm(f, x, y, w, h, scratch)) continue
                val n = dot(adaptive, scratch)
                if (n > bn) { bn = n; c.x = x; c.y = y; c.w = w; c.h = h }
            }
            bx = c.x; by = c.y; bwv = c.w; bhv = c.h
        }
        c.ncc = bn
    }

    private fun scoreCand(f: AFrame, c: Cand, px: Float, py: Float, usePrior: Boolean = true) {
        var luma = max(0f, c.ncc)
        if (sampleNorm(f, c.x, c.y, c.w, c.h, scratch)) luma = max(luma, 0.92f * dot(anchor, scratch))
        luma = luma.coerceIn(0f, 1f)
        val hs = histSim(hist(f, c.x, c.y, c.w, c.h), anchorHist)
        var s = 0.6f * luma + 0.4f * hs
        if (usePrior) {
            val d = sqrt((c.x - px) * (c.x - px) + (c.y - py) * (c.y - py))
            s -= 0.08f * min(1f, d / (2f * bh))
        }
        c.score = s
    }

    private fun updateTemplate(f: AFrame) {
        if (!sampleNorm(f, cx, cy, bw, bh, scratch)) return
        for (i in adaptive.indices) adaptive[i] = 0.88f * adaptive[i] + 0.12f * scratch[i]
        renorm(adaptive)
    }

    // ---------- amostragem ----------
    /** Amostra a luminância na grade do modelo, normaliza (média 0, norma 1). false se fora do quadro/plano. */
    private fun sampleNorm(f: AFrame, ccx: Float, ccy: Float, w: Float, h: Float, out: FloatArray): Boolean {
        val l = ccx - w / 2f; val t = ccy - h / 2f
        // exige pelo menos 55% do centro dentro do quadro
        if (ccx < 0f || ccy < 0f || ccx >= f.w || ccy >= f.h) return false
        val inW = min(f.w.toFloat(), ccx + w / 2f) - max(0f, l)
        val inH = min(f.h.toFloat(), ccy + h / 2f) - max(0f, t)
        if (inW * inH < 0.55f * w * h) return false
        var sum = 0f
        var i = 0
        val maxX = f.w - 1; val maxY = f.h - 1
        for (gy in 0 until gh) {
            val py = (t + (gy + 0.5f) * h / gh).toInt().coerceIn(0, maxY)
            val row = py * f.w
            for (gx in 0 until gw) {
                val px = (l + (gx + 0.5f) * w / gw).toInt().coerceIn(0, maxX)
                val v = (f.y[row + px].toInt() and 0xFF).toFloat()
                out[i++] = v; sum += v
            }
        }
        val mean = sum / out.size
        var sq = 0f
        for (j in out.indices) { out[j] -= mean; sq += out[j] * out[j] }
        if (sq < 1e-3f * out.size) { java.util.Arrays.fill(out, 0f); return true }
        val inv = 1f / sqrt(sq)
        for (j in out.indices) out[j] *= inv
        return true
    }

    private fun renorm(a: FloatArray) {
        var s = 0f; for (v in a) s += v
        val m = s / a.size
        var sq = 0f
        for (i in a.indices) { a[i] -= m; sq += a[i] * a[i] }
        if (sq > 1e-9f) { val inv = 1f / sqrt(sq); for (i in a.indices) a[i] *= inv }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }

    /** Histograma de aparência (croma 8x8 + luma 8), região central do corpo. */
    private fun hist(f: AFrame, ccx: Float, ccy: Float, w: Float, h: Float): FloatArray {
        val out = FloatArray(72)
        val l = ccx - w * 0.3f; val t = ccy - h * 0.4f
        val ww = w * 0.6f; val hh = h * 0.8f
        val n = 14
        var cnt = 0
        for (gy in 0 until n) for (gx in 0 until n) {
            val px = (l + (gx + 0.5f) * ww / n).toInt().coerceIn(0, f.w - 1)
            val py = (t + (gy + 0.5f) * hh / n).toInt().coerceIn(0, f.h - 1)
            val yv = f.y[py * f.w + px].toInt() and 0xFF
            val ci = (py / 2).coerceIn(0, f.ch - 1) * f.cw + (px / 2).coerceIn(0, f.cw - 1)
            val uv = f.u[ci].toInt() and 0xFF
            val vv = f.v[ci].toInt() and 0xFF
            out[(uv shr 5) * 8 + (vv shr 5)] += 1f
            out[64 + (yv shr 5)] += 1f
            cnt++
        }
        if (cnt > 0) for (i in 0 until 64) out[i] /= cnt
        if (cnt > 0) for (i in 64 until 72) out[i] /= cnt
        return out
    }

    private fun histSim(a: FloatArray, b: FloatArray): Float {
        var c = 0f; var y = 0f
        for (i in 0 until 64) c += min(a[i], b[i])
        for (i in 64 until 72) y += min(a[i], b[i])
        return 0.7f * c + 0.3f * y
    }

    private fun signature(f: AFrame): FloatArray {
        val sw = 32; val sh = 18
        val out = FloatArray(sw * sh)
        for (j in 0 until sh) for (i in 0 until sw) {
            val x0 = i * f.w / sw; val x1 = max(x0 + 1, (i + 1) * f.w / sw)
            val y0 = j * f.h / sh; val y1 = max(y0 + 1, (j + 1) * f.h / sh)
            var s = 0; var c = 0
            var yy = y0
            while (yy < y1) { var xx = x0; while (xx < x1) { s += f.y[yy * f.w + xx].toInt() and 0xFF; c++; xx += 2 }; yy += 2 }
            out[j * sw + i] = if (c > 0) s.toFloat() / c else 0f
        }
        return out
    }

    private fun isCut(a: FloatArray, b: FloatArray): Boolean {
        val mad = meanAbsDiff(a, b)
        if (mad > cfg.cutLumaDiff) return true
        if (mad < 10f) return false
        var ma = 0f; var mb = 0f
        for (i in a.indices) { ma += a[i]; mb += b[i] }
        ma /= a.size; mb /= a.size
        var sab = 0f; var saa = 0f; var sbb = 0f
        for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; sab += x * y; saa += x * x; sbb += y * y }
        val corr = if (saa < 1e-3f || sbb < 1e-3f) 1f else sab / sqrt(saa * sbb)
        return corr < 0.35f
    }

    private fun meanAbsDiff(a: FloatArray, b: FloatArray): Float {
        var s = 0f; for (i in a.indices) s += abs(a[i] - b[i]); return s / a.size
    }

    private fun sample(pts: Long, visible: Boolean, conf: Float, origin: Byte): TrackSample {
        val box = NBox.fromCenter(cx / frameW, cy / frameH, bw / frameW, bh / frameH)
        return TrackSample(pts, box, visible, conf.coerceIn(0f, 1f), origin)
    }
}
