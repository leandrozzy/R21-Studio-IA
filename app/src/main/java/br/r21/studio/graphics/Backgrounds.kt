package br.r21.studio.graphics

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import br.r21.studio.domain.Modality
import br.r21.studio.domain.Palette

/** Fundos esportivos gerados por código: degradês, faixas diagonais, linhas de campo/quadra, partículas, vinheta. */
class Backgrounds {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    fun sportsFill(c: Canvas, W: Float, H: Float, tSec: Float, pal: Palette, modality: Modality) {
        fill.shader = LinearGradient(0f, 0f, W * 0.4f, H, intArrayOf(pal.secondary, pal.dark, pal.secondary), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W, H, fill); fill.shader = null
        // faixas diagonais animadas
        val sp = W * 0.28f
        var x = -H + ((tSec * W * 0.03f) % (sp * 2))
        fill.color = argb(pal.primary, 0.10f)
        while (x < W + H) {
            path.reset(); path.moveTo(x, H); path.lineTo(x + sp * 0.5f, H); path.lineTo(x + sp * 0.5f + H * 0.7f, 0f); path.lineTo(x + H * 0.7f, 0f); path.close()
            c.drawPath(path, fill); x += sp * 2f
        }
        // marcações
        line.color = argb(0xFFFFFFFF.toInt(), 0.10f); line.strokeWidth = W * 0.006f
        when (modality) {
            Modality.FUTSAL -> { c.drawRect(W * 0.06f, H * 0.06f, W * 0.94f, H * 0.94f, line); c.drawLine(W * 0.06f, H / 2, W * 0.94f, H / 2, line); c.drawCircle(W / 2, H / 2, W * 0.22f, line) }
            Modality.CAMPO -> { c.drawCircle(W / 2, H / 2, W * 0.26f, line); c.drawLine(0f, H / 2, W, H / 2, line); c.drawRect(W * 0.25f, 0f, W * 0.75f, H * 0.09f, line); c.drawRect(W * 0.25f, H * 0.91f, W * 0.75f, H, line) }
            else -> { var g = 0f; while (g < W) { c.drawLine(g, 0f, g, H, line); g += W / 8f }; g = 0f; while (g < H) { c.drawLine(0f, g, W, g, line); g += W / 8f } }
        }
        particles(c, W, H, tSec, pal, 18)
        vignette(c, W, H, 0.45f)
    }

    fun particles(c: Canvas, W: Float, H: Float, tSec: Float, pal: Palette, n: Int) {
        for (i in 0 until n) {
            val sp = 0.02f + Det.hash(i, 5) * 0.05f
            val y = H - (((Det.hash(i, 6) + tSec * sp) % 1f) * H)
            val x = Det.hash(i, 7) * W + kotlin.math.sin(tSec * 0.7f + i) * W * 0.02f
            val r = W * (0.003f + Det.hash(i, 8) * 0.007f)
            fill.color = argb(if (i % 4 == 0) pal.primary else 0xFFFFFFFF.toInt(), 0.18f + 0.25f * Det.hash(i, 9))
            c.drawCircle(x, y, r, fill)
        }
    }

    fun vignette(c: Canvas, W: Float, H: Float, strength: Float) {
        fill.shader = RadialGradient(W / 2, H / 2, H * 0.75f, intArrayOf(0x00000000, argb(0xFF000000.toInt(), strength)), floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W, H, fill); fill.shader = null
    }

    fun topScrim(c: Canvas, W: Float, H: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        fill.shader = LinearGradient(0f, 0f, 0f, H * 0.30f, argb(0xFF000000.toInt(), 0.6f * alpha), 0x00000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W, H * 0.30f, fill); fill.shader = null
    }

    fun bottomScrim(c: Canvas, W: Float, H: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        fill.shader = LinearGradient(0f, H * 0.62f, 0f, H, 0x00000000, argb(0xFF000000.toInt(), 0.55f * alpha), Shader.TileMode.CLAMP)
        c.drawRect(0f, H * 0.62f, W, H, fill); fill.shader = null
    }
}
