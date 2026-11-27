package br.r21.studio.tracking

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Aparência do UNIFORME (não biométrica; só existe durante o processamento): por região (tronco, pernas), histograma de MATIZ ponderado
 * por saturação (24 faixas, suavizado), distribuição de tons acromáticos (preto/cinza/branco) e fração cromática.
 * Validado em quadros reais: mesmo atleta entre quadros 0,54–0,76; atleta vs. outros ≤ 0,41 (o histograma YUV anterior dava 0,55–0,65 vs 0,54).
 */
class Appearance(val torso: FloatArray, val legs: FloatArray) {
    companion object {
        const val SIZE = 29 // 24 matizes + 4 acromáticos + 1 fração cromática

        private fun rgbAt(f: AFrame, px: Int, py: Int, out: FloatArray) {
            val y = f.y[py * f.w + px].toInt() and 0xFF
            val ci = (py / 2).coerceIn(0, f.ch - 1) * f.cw + (px / 2).coerceIn(0, f.cw - 1)
            val u = (f.u[ci].toInt() and 0xFF) - 128; val v = (f.v[ci].toInt() and 0xFF) - 128
            if (f.limited709) { val yp = (y - 16) * 1.164f; out[0] = yp + 1.793f * v; out[1] = yp - 0.213f * u - 0.533f * v; out[2] = yp + 2.112f * u }
            else { out[0] = y + 1.402f * v; out[1] = y - 0.344f * u - 0.714f * v; out[2] = y + 1.772f * u }
            for (i in 0..2) out[i] = (out[i] / 255f).coerceIn(0f, 1f)
        }

        private fun region(f: AFrame, l: Float, t: Float, w: Float, h: Float, x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
            val n = 14
            val hue = FloatArray(24); val ach = FloatArray(4)
            var cw = 0; var aw = 0
            val rgb = FloatArray(3)
            for (gy in 0 until n) for (gx in 0 until n) {
                val px = (l + w * (x0 + (gx + 0.5f) * (x1 - x0) / n)).toInt().coerceIn(0, f.w - 1)
                val py = (t + h * (y0 + (gy + 0.5f) * (y1 - y0) / n)).toInt().coerceIn(0, f.h - 1)
                rgbAt(f, px, py, rgb)
                val mx = max(rgb[0], max(rgb[1], rgb[2])); val mn = min(rgb[0], min(rgb[1], rgb[2]))
                val d = mx - mn; val s = if (mx <= 0f) 0f else d / mx
                if (s >= 0.30f && mx >= 0.25f) {
                    var hh = when (mx) { rgb[0] -> ((rgb[1] - rgb[2]) / d) % 6f; rgb[1] -> (rgb[2] - rgb[0]) / d + 2f; else -> (rgb[0] - rgb[1]) / d + 4f }
                    if (hh < 0) hh += 6f
                    hue[((hh / 6f) * 24f).toInt().coerceIn(0, 23)] += s; cw++
                } else { ach[min(3, (mx * 4f).toInt())] += 1f; aw++ }
            }
            val out = FloatArray(SIZE)
            val sm = FloatArray(24) { 0.25f * hue[(it + 23) % 24] + 0.5f * hue[it] + 0.25f * hue[(it + 1) % 24] }
            val hs = sm.sum()
            if (hs > 0f) for (i in 0 until 24) out[i] = sm[i] / hs
            if (aw > 0) for (i in 0 until 4) out[24 + i] = ach[i] / aw
            out[28] = cw.toFloat() / (cw + aw)
            return out
        }

        /** Caixa em px do quadro. */
        fun from(f: AFrame, l: Float, t: Float, r: Float, b: Float): Appearance {
            val w = r - l; val h = b - t
            return Appearance(region(f, l, t, w, h, 0.2f, 0.18f, 0.8f, 0.50f), region(f, l, t, w, h, 0.2f, 0.52f, 0.8f, 0.80f))
        }

        private fun part(p: FloatArray, q: FloatArray): Float {
            val cp = p[28]; val cq = q[28]
            var ch = 0f
            if (cp > 0.12f && cq > 0.12f) { for (i in 0 until 24) ch += min(p[i], q[i]) } else if (cp < 0.12f && cq < 0.12f) ch = 1f
            var ac = 1f
            if (cp < 0.88f && cq < 0.88f) { ac = 0f; for (i in 24 until 28) ac += min(p[i], q[i]) }
            val fr = 1f - abs(cp - cq)
            var v = 0.5f * ch + 0.2f * ac + 0.3f * fr
            if (cp > 0.5f && cq > 0.5f) v *= min(1f, 0.4f + 1.6f * ch)   // duas camisas saturadas de matizes diferentes: nunca parecidas
            return v
        }
    }

    fun torsoSim(o: Appearance): Float = part(torso, o.torso)
    fun similarity(o: Appearance): Float = 0.7f * part(torso, o.torso) + 0.3f * part(legs, o.legs)

    fun blend(o: Appearance, a: Float) {
        for (i in torso.indices) { torso[i] = (1 - a) * torso[i] + a * o.torso[i]; legs[i] = (1 - a) * legs[i] + a * o.legs[i] }
    }
}
