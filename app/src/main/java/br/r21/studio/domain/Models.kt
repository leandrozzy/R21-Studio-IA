package br.r21.studio.domain

import kotlin.math.max
import kotlin.math.min

/** Caixa normalizada (0..1) no quadro "em pé" (já com rotação aplicada). */
data class NBox(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2f
    val cy get() = (t + b) / 2f
    fun clamp(): NBox = NBox(l.coerceIn(0f, 1f), t.coerceIn(0f, 1f), r.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    fun iou(o: NBox): Float {
        val iw = max(0f, min(r, o.r) - max(l, o.l))
        val ih = max(0f, min(b, o.b) - max(t, o.t))
        val inter = iw * ih
        val u = w * h + o.w * o.h - inter
        return if (u <= 0f) 0f else inter / u
    }
    companion object {
        fun fromCenter(cx: Float, cy: Float, w: Float, h: Float) =
            NBox(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        fun lerp(a: NBox, b: NBox, f: Float) = NBox(
            a.l + (b.l - a.l) * f, a.t + (b.t - a.t) * f, a.r + (b.r - a.r) * f, a.b + (b.b - a.b) * f
        )
    }
}

object Origin {
    const val USER: Byte = 0
    const val TRACKED: Byte = 1
    const val REACQUIRED: Byte = 2
}

/** Amostra de rastreamento em timestamp real (PTS) de mídia. */
data class TrackSample(
    val ptsUs: Long,
    val box: NBox,
    val visible: Boolean,
    val conf: Float,
    val origin: Byte,
    val alpha: Float = if (visible) 1f else 0f,
)

data class TrackState(val box: NBox, val conf: Float, val alpha: Float)

data class VideoInfo(
    val width: Int,          // largura exibida (após rotação)
    val height: Int,
    val rotation: Int,
    val durationUs: Long,
    val fps: Float,
    val hasAudio: Boolean,
    val mime: String,
    val sizeBytes: Long,
) {
    val aspect get() = width.toFloat() / height.toFloat()
    val frameUs get() = (1_000_000f / (if (fps > 1f) fps else 30f)).toLong()
}

/** Resultado do rastreamento: amostras ordenadas por PTS + cortes de cena. */
class Track(
    val samples: List<TrackSample>,
    val cutsUs: LongArray,
    val engineVersion: Int,
    val frameUs: Long,
) {
    private val pts = LongArray(samples.size) { samples[it].ptsUs }

    private fun cutBetween(a: Long, b: Long): Boolean = cutsUs.any { it in (a + 1)..b }

    /** Estado interpolado em t; só interpola entre amostras visíveis, próximas e sem corte. */
    fun stateAt(tUs: Long): TrackState? {
        if (samples.isEmpty()) return null
        var lo = 0
        var hi = pts.size - 1
        if (tUs < pts[0] - frameUs) return null
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (pts[mid] <= tUs) lo = mid else hi = mid - 1
        }
        val a = samples[lo]
        val b = samples.getOrNull(lo + 1)
        val maxGap = max(frameUs * 4, 150_000L)
        if (b != null && b.ptsUs > a.ptsUs) {
            if (a.visible && b.visible && (b.ptsUs - a.ptsUs) <= maxGap && !cutBetween(a.ptsUs, b.ptsUs)) {
                val f = ((tUs - a.ptsUs).toFloat() / (b.ptsUs - a.ptsUs)).coerceIn(0f, 1f)
                return TrackState(NBox.lerp(a.box, b.box, f), a.conf + (b.conf - a.conf) * f, a.alpha + (b.alpha - a.alpha) * f)
            }
        }
        if (!a.visible) return null
        if (tUs - a.ptsUs > frameUs * 2) return null
        return TrackState(a.box, a.conf, a.alpha)
    }

    val visibleFraction: Float
        get() = if (samples.isEmpty()) 0f else samples.count { it.visible }.toFloat() / samples.size

    /** Intervalos [início, fim] em µs em que o alvo está oculto/incerto. */
    fun uncertainIntervals(): List<LongArray> {
        val out = ArrayList<LongArray>()
        var start = -1L
        for (s in samples) {
            if (!s.visible) { if (start < 0) start = s.ptsUs } else if (start >= 0) { out.add(longArrayOf(start, s.ptsUs)); start = -1 }
        }
        if (start >= 0 && samples.isNotEmpty()) out.add(longArrayOf(start, samples.last().ptsUs))
        return out
    }
}
