package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import kotlin.math.abs
import kotlin.math.min

/**
 * Estimativa de movimento global da câmera (translação) entre dois quadros por correspondência de
 * blocos em pirâmide de 2 níveis e mediana robusta. Blocos sobre o alvo são excluídos.
 */
object GlobalMotion {
    class Small(val w: Int, val h: Int, val d: ByteArray)

    fun shrink(f: AFrame, targetW: Int = 96): Small {
        val k = (f.w / targetW).coerceAtLeast(1)
        val w = f.w / k; val h = f.h / k
        val d = ByteArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            var s = 0; var c = 0
            var yy = j * k
            while (yy < (j + 1) * k && yy < f.h) { var xx = i * k; while (xx < (i + 1) * k && xx < f.w) { s += f.y[yy * f.w + xx].toInt() and 0xFF; c++; xx++ }; yy++ }
            d[j * w + i] = (s / c.coerceAtLeast(1)).toByte()
        }
        return Small(w, h, d)
    }

    /** Retorna (dx, dy) em pixels de Small; positivo = conteúdo moveu para a direita/baixo de a->b. */
    fun estimate(a: Small, b: Small, exclude: NBox?, maxShift: Int = 12): Pair<Float, Float> {
        val bs = 12 // bloco 12x12
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        var by = maxShift
        while (by + bs + maxShift <= a.h) {
            var bx = maxShift
            while (bx + bs + maxShift <= a.w) {
                val skip = exclude != null && bx + bs > exclude.l * a.w - 2 && bx < exclude.r * a.w + 2 && by + bs > exclude.t * a.h - 2 && by < exclude.b * a.h + 2
                if (!skip) {
                    // textura mínima
                    var mn = 255; var mx = 0
                    for (j in 0 until bs step 2) for (i in 0 until bs step 2) { val v = a.d[(by + j) * a.w + bx + i].toInt() and 0xFF; if (v < mn) mn = v; if (v > mx) mx = v }
                    if (mx - mn > 12) {
                        var best = Int.MAX_VALUE; var bdx = 0; var bdy = 0
                        for (dy in -maxShift..maxShift) for (dx in -maxShift..maxShift) {
                            var sad = 0
                            for (j in 0 until bs step 2) for (i in 0 until bs step 2) {
                                sad += abs((a.d[(by + j) * a.w + bx + i].toInt() and 0xFF) - (b.d[(by + j + dy) * b.w + bx + i + dx].toInt() and 0xFF))
                            }
                            if (sad < best) { best = sad; bdx = dx; bdy = dy }
                        }
                        xs.add(bdx); ys.add(bdy)
                    }
                }
                bx += bs
            }
            by += bs
        }
        if (xs.size < 4) return Pair(0f, 0f)
        xs.sort(); ys.sort()
        return Pair(xs[xs.size / 2].toFloat(), ys[ys.size / 2].toFloat())
    }

    @Suppress("unused") private fun u() = min(1, 2)
}
