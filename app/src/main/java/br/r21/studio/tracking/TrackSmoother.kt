package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Track
import br.r21.studio.domain.TrackSample
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Suavização não causal (zero atraso, pois é offline) dentro de cada trecho visível contínuo,
 * sem atravessar cortes de cena ou trechos ocultos, mais rampas de aparecimento/desaparecimento.
 */
object TrackSmoother {
    fun smooth(raw: List<TrackSample>, cuts: LongArray, frameUs: Long, sigma: Float = 1.6f, rampUs: Long = 180_000L): Track {
        val s = raw.sortedBy { it.ptsUs }
        val out = ArrayList<TrackSample>(s.size)
        var i = 0
        val radius = (sigma * 2.5f).toInt().coerceAtLeast(1)
        while (i < s.size) {
            if (!s[i].visible) { out.add(s[i]); i++; continue }
            var j = i
            while (j + 1 < s.size && s[j + 1].visible && !cuts.any { it in (s[j].ptsUs + 1)..s[j + 1].ptsUs } &&
                s[j + 1].ptsUs - s[j].ptsUs <= max(frameUs * 4, 150_000L)) j++
            // run [i..j]
            for (k in i..j) {
                var wsum = 0f; var cx = 0f; var cy = 0f; var w = 0f; var h = 0f
                for (m in max(i, k - radius)..min(j, k + radius)) {
                    val d = (m - k).toFloat()
                    val g = exp(-(d * d) / (2f * sigma * sigma)) * (0.3f + 0.7f * s[m].conf)
                    wsum += g; cx += g * s[m].box.cx; cy += g * s[m].box.cy; w += g * s[m].box.w; h += g * s[m].box.h
                }
                val smoothBox = if (s[k].origin == br.r21.studio.domain.Origin.USER) s[k].box
                else NBox.fromCenter(cx / wsum, cy / wsum, w / wsum, h / wsum)
                val t = s[k].ptsUs
                val fadeIn = ((t - s[i].ptsUs).toFloat() / rampUs).coerceIn(0f, 1f)
                val fadeOut = ((s[j].ptsUs - t).toFloat() / rampUs).coerceIn(0f, 1f)
                // sem rampa no instante inicial escolhido pelo usuário
                val a = if (s[k].origin == br.r21.studio.domain.Origin.USER) 1f else min(fadeIn, fadeOut).let { if (i == k && j == k) 1f else it }
                out.add(s[k].copy(box = smoothBox, alpha = max(a, 0f)))
            }
            i = j + 1
        }
        return Track(out, cuts, TRACKER_ENGINE_VERSION, frameUs)
    }
}
