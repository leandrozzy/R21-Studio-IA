package br.r21.studio.domain

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Região da fonte visível no quadro de saída (unidades normalizadas da fonte). */
data class Region(val cx: Float, val cy: Float, val w: Float, val h: Float) {
    val left get() = cx - w / 2
    val top get() = cy - h / 2
}

/**
 * Plano de enquadramento: único para prévia e exportação. Mapeia coordenadas da fonte (0..1)
 * para coordenadas do quadro de saída em função do timestamp de mídia.
 */
class FramingPlan(
    val info: VideoInfo,
    val mode: Framing,
    val outAspect: Float,
    track: Track?,
    val followZoom: Float = 1.25f,
) {
    private val srcAspect = info.aspect
    private val follow: FloatArray? = if (mode == Framing.FOLLOW && track != null) buildFollowPath(track) else null
    private val pathStepUs = 100_000L

    private fun fitOrCropSize(crop: Boolean, zoom: Float): Pair<Float, Float> {
        // largura/altura da região em pixels de fonte, com razão = outAspect
        val srcW = info.width.toFloat(); val srcH = info.height.toFloat()
        var rw: Float
        if (crop) rw = min(srcW, srcH * outAspect) else rw = max(srcW, srcH * outAspect)
        rw /= zoom
        val rh = rw / outAspect
        return Pair(rw / srcW, rh / srcH)
    }

    fun region(tUs: Long): Region = when (mode) {
        Framing.ORIGINAL -> Region(0.5f, 0.5f, 1f, 1f)
        Framing.FIT_BARS, Framing.FIT_GRAPHIC, Framing.FIT_BLUR -> fitOrCropSize(false, 1f).let { Region(0.5f, 0.5f, it.first, it.second) }
        Framing.CROP_CENTER -> fitOrCropSize(true, 1f).let { Region(0.5f, 0.5f, it.first, it.second) }
        Framing.FOLLOW -> {
            val (w, h) = fitOrCropSize(true, followZoom)
            val p = follow
            var cx = 0.5f; var cy = 0.5f
            if (p != null && p.size >= 4) {
                val idx = (tUs.toFloat() / pathStepUs).coerceIn(0f, (p.size / 2 - 1).toFloat())
                val i0 = idx.toInt(); val i1 = min(i0 + 1, p.size / 2 - 1); val f = idx - i0
                cx = p[i0 * 2] + (p[i1 * 2] - p[i0 * 2]) * f
                cy = p[i0 * 2 + 1] + (p[i1 * 2 + 1] - p[i0 * 2 + 1]) * f
            }
            Region(cx.coerceIn(w / 2, 1f - w / 2), cy.coerceIn(h / 2, 1f - h / 2), w, h)
        }
    }

    /** Caminho suavizado do centro de corte (amostrado a cada 100 ms), com retenção em trechos ocultos. */
    private fun buildFollowPath(track: Track): FloatArray {
        val n = (info.durationUs / pathStepUs).toInt() + 2
        val raw = FloatArray(n * 2) { Float.NaN }
        for (i in 0 until n) {
            val s = track.stateAt(i * pathStepUs)
            if (s != null && s.alpha > 0.5f) { raw[i * 2] = s.box.cx; raw[i * 2 + 1] = s.box.cy }
        }
        // preenche lacunas: mantém último valor conhecido (ou o próximo, no início)
        var lastX = Float.NaN; var lastY = Float.NaN
        for (i in 0 until n) { if (!raw[i * 2].isNaN()) { lastX = raw[i * 2]; lastY = raw[i * 2 + 1] } else { raw[i * 2] = lastX; raw[i * 2 + 1] = lastY } }
        var nextX = Float.NaN; var nextY = Float.NaN
        for (i in n - 1 downTo 0) { if (!raw[i * 2].isNaN()) { nextX = raw[i * 2]; nextY = raw[i * 2 + 1] } else { raw[i * 2] = nextX; raw[i * 2 + 1] = nextY } }
        for (i in 0 until n * 2) if (raw[i].isNaN()) raw[i] = 0.5f
        // suavização bidirecional (zero fase), constante de tempo ~0.7 s
        val a = 1f - exp(-0.1f / 0.7f)
        val out = raw.copyOf()
        for (c in 0..1) {
            for (i in 1 until n) out[i * 2 + c] = out[(i - 1) * 2 + c] + a * (out[i * 2 + c] - out[(i - 1) * 2 + c])
            for (i in n - 2 downTo 0) out[i * 2 + c] = out[(i + 1) * 2 + c] + a * (out[i * 2 + c] - out[(i + 1) * 2 + c])
        }
        return out
    }

    /** Fonte (0..1) -> saída em pixels. */
    fun toOutX(nx: Float, r: Region, outW: Float) = (nx - r.left) / r.w * outW
    fun toOutY(ny: Float, r: Region, outH: Float) = (ny - r.top) / r.h * outH

    @Suppress("unused") private fun unused(a: Float) = abs(a)
}

object OutputSize {
    /** Lado menor = heightFor916 * 9/16 (1080 para 1920). 9:16 -> 1080x1920; 16:9 -> 1920x1080; 1:1 -> 1080x1080. */
    fun compute(info: VideoInfo, aspect: AspectOpt, heightFor916: Int): Pair<Int, Int> {
        val ratio = if (aspect == AspectOpt.ORIGINAL) info.aspect else aspect.ratio
        val short = heightFor916 * 9 / 16
        val w: Int; val h: Int
        if (ratio <= 1f) { w = short; h = (short / ratio).toInt() } else { h = short; w = (short * ratio).toInt() }
        return Pair(w / 2 * 2, h / 2 * 2)
    }
}
