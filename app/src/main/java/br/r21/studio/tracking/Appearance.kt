package br.r21.studio.tracking

import kotlin.math.min

/** Aparência do uniforme (não biométrica; só existe durante o processamento do clipe): histogramas de tronco e pernas. */
class Appearance(val torso: FloatArray, val legs: FloatArray) {
    companion object {
        private fun hist(f: AFrame, x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
            val out = FloatArray(72)
            val n = 10; var cnt = 0
            for (gy in 0 until n) for (gx in 0 until n) {
                val px = (x0 + (gx + 0.5f) * (x1 - x0) / n).toInt().coerceIn(0, f.w - 1)
                val py = (y0 + (gy + 0.5f) * (y1 - y0) / n).toInt().coerceIn(0, f.h - 1)
                var yv = f.y[py * f.w + px].toInt() and 0xFF
                val ci = (py / 2).coerceIn(0, f.ch - 1) * f.cw + (px / 2).coerceIn(0, f.cw - 1)
                var uv = f.u[ci].toInt() and 0xFF; var vv = f.v[ci].toInt() and 0xFF
                if (f.limited709) { // decodificador: YUV 709 faixa limitada -> cor real -> YUV canônico (601 faixa cheia), igual aos quadros de bitmap
                    val yp = (yv - 16) * 1.164f; val r = (yp + 1.793f * (vv - 128)).coerceIn(0f, 255f); val g = (yp - 0.213f * (uv - 128) - 0.533f * (vv - 128)).coerceIn(0f, 255f); val b = (yp + 2.112f * (uv - 128)).coerceIn(0f, 255f)
                    yv = (0.299f * r + 0.587f * g + 0.114f * b).toInt().coerceIn(0, 255); uv = (128f - 0.169f * r - 0.331f * g + 0.5f * b).toInt().coerceIn(0, 255); vv = (128f + 0.5f * r - 0.419f * g - 0.081f * b).toInt().coerceIn(0, 255)
                }
                out[(uv shr 5) * 8 + (vv shr 5)] += 1f
                out[64 + (yv shr 5)] += 1f
                cnt++
            }
            if (cnt > 0) for (i in out.indices) out[i] /= cnt
            return out
        }

        /** Caixa em px do quadro. */
        fun from(f: AFrame, l: Float, t: Float, r: Float, b: Float): Appearance {
            val w = r - l; val h = b - t
            return Appearance(
                hist(f, l + w * 0.22f, t + h * 0.18f, r - w * 0.22f, t + h * 0.50f),
                hist(f, l + w * 0.22f, t + h * 0.52f, r - w * 0.22f, t + h * 0.80f),
            )
        }

        private fun sim(a: FloatArray, b: FloatArray): Float {
            var c = 0f; var y = 0f
            for (i in 0 until 64) c += min(a[i], b[i])
            for (i in 64 until 72) y += min(a[i], b[i])
            return 0.75f * c + 0.25f * y
        }
    }

    fun torsoSim(o: Appearance): Float = sim(torso, o.torso)
    fun similarity(o: Appearance): Float = 0.7f * sim(torso, o.torso) + 0.3f * sim(legs, o.legs)

    fun blend(o: Appearance, a: Float) {
        for (i in torso.indices) { torso[i] = (1 - a) * torso[i] + a * o.torso[i]; legs[i] = (1 - a) * legs[i] + a * o.legs[i] }
    }
}
