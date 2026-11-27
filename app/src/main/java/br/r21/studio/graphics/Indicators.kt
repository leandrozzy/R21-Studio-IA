package br.r21.studio.graphics

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import br.r21.studio.domain.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 12 indicadores de atleta e 8 marcadores de pés, desenhados por código (Canvas/Path). */
class Indicators {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val rect = RectF()

    private fun tri(x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x - s * 0.58f, y - s * 0.95f); path.lineTo(x + s * 0.58f, y - s * 0.95f); path.lineTo(x, y); path.close()
    }

    private fun drawTriangle(c: Canvas, x: Float, y: Float, s: Float, fillColor: Int?, strokeColor: Int?, strokeW: Float) {
        tri(x, y, s)
        if (fillColor != null) { fill.shader = null; fill.color = fillColor; c.drawPath(path, fill) }
        if (strokeColor != null) { stroke.color = strokeColor; stroke.strokeWidth = strokeW; c.drawPath(path, stroke) }
    }

    /** (x, tipY) é a ponta da seta apontando para a cabeça. s = tamanho. a = alfa 0..1. */
    fun arrow(c: Canvas, style: Int, x: Float, tipY: Float, s: Float, a: Float, tSec: Float, pal: Palette, label: String) {
        val bob = sin(tSec * 6f) * s * 0.07f
        val y = tipY + bob
        val white = argb(0xFFFFFFFF.toInt(), a)
        val black = argb(0xFF000000.toInt(), a * 0.85f)
        when (style) {
            0 -> { drawTriangle(c, x, y, s, argb(pal.primary, a), black, s * 0.16f); drawTriangle(c, x, y, s, argb(pal.primary, a), white, s * 0.07f) }
            1 -> { drawTriangle(c, x, y, s, null, black, s * 0.22f); drawTriangle(c, x, y, s, null, argb(pal.primary, a), s * 0.12f) }
            2 -> {
                path.reset()
                path.moveTo(x, y); path.lineTo(x + s * 0.6f, y - s * 0.7f); path.lineTo(x + s * 0.22f, y - s * 0.7f)
                path.lineTo(x + s * 0.22f, y - s * 1.55f); path.lineTo(x - s * 0.22f, y - s * 1.55f); path.lineTo(x - s * 0.22f, y - s * 0.7f)
                path.lineTo(x - s * 0.6f, y - s * 0.7f); path.close()
                fill.shader = null; fill.color = argb(pal.primary, a); c.drawPath(path, fill)
                stroke.color = white; stroke.strokeWidth = s * 0.07f; c.drawPath(path, stroke)
            }
            3 -> { // neon
                for (k in 4 downTo 1) drawTriangle(c, x, y, s, null, argb(pal.accent, a * 0.10f * (5 - k)), s * (0.07f + 0.07f * k))
                drawTriangle(c, x, y, s, argb(pal.secondary, a * 0.5f), argb(0xFFFFFFFF.toInt(), a), s * 0.07f)
            }
            4 -> { // dourada
                val gold = 0xFFFFC53D.toInt()
                drawTriangle(c, x, y, s, argb(gold, a), argb(0xFF7A5200.toInt(), a), s * 0.1f)
                drawTriangle(c, x, y - s * 0.18f, s * 0.55f, argb(0xFFFFE8A3.toInt(), a * 0.9f), null, 0f)
            }
            5 -> drawTriangle(c, x, y, s, argb(0xFFE10B1F.toInt(), a), black, s * 0.12f)
            6 -> drawTriangle(c, x, y, s, white, argb(pal.primary, a), s * 0.12f)
            7 -> { // pulsante
                val k = 1f + 0.14f * Ease.pulse(tSec, 2.2f)
                drawTriangle(c, x, y, s * k, argb(pal.primary, a), white, s * 0.07f)
                val ph = (tSec * 1.3f) % 1f
                stroke.color = argb(pal.primary, a * (1f - ph)); stroke.strokeWidth = s * 0.09f
                c.drawCircle(x, y, s * (0.25f + 1.0f * ph), stroke)
            }
            8 -> { // dupla
                drawTriangle(c, x, y, s * 0.8f, argb(pal.primary, a), white, s * 0.06f)
                drawTriangle(c, x, y - s * 0.85f, s * 0.8f, argb(pal.primary, a * 0.7f), white, s * 0.05f)
            }
            9 -> { // minimalista
                path.reset()
                path.moveTo(x - s * 0.5f, y - s * 0.55f); path.lineTo(x, y); path.lineTo(x + s * 0.5f, y - s * 0.55f)
                stroke.color = black; stroke.strokeWidth = s * 0.2f; c.drawPath(path, stroke)
                stroke.color = white; stroke.strokeWidth = s * 0.1f; c.drawPath(path, stroke)
            }
            10 -> { // holográfica
                val flick = 0.8f + 0.2f * sin(tSec * 31f)
                tri(x, y, s)
                fill.shader = null; fill.color = argb(0xFF4DE8FF.toInt(), a * 0.30f * flick); c.drawPath(path, fill)
                stroke.color = argb(0xFF9FF3FF.toInt(), a * flick); stroke.strokeWidth = s * 0.06f; c.drawPath(path, stroke)
                c.save(); c.clipPath(path)
                stroke.strokeWidth = s * 0.03f; stroke.color = argb(0xFFFFFFFF.toInt(), a * 0.5f)
                var yy = y - s * 0.95f + ((tSec * s * 0.8f) % (s * 0.14f))
                while (yy < y) { c.drawLine(x - s, yy, x + s, yy, stroke); yy += s * 0.14f }
                c.restore()
            }
            else -> { // marcador de transmissão: etiqueta + ponteiro
                val w = s * 1.9f; val h = s * 0.95f
                val top = y - s * 0.55f - h
                rect.set(x - w / 2, top, x + w / 2, top + h)
                fill.shader = null; fill.color = argb(pal.primary, a); c.drawRoundRect(rect, h * 0.22f, h * 0.22f, fill)
                stroke.color = white; stroke.strokeWidth = s * 0.06f; c.drawRoundRect(rect, h * 0.22f, h * 0.22f, stroke)
                path.reset(); path.moveTo(x - s * 0.28f, top + h - 1f); path.lineTo(x + s * 0.28f, top + h - 1f); path.lineTo(x, y); path.close()
                fill.color = argb(pal.primary, a); c.drawPath(path, fill)
                text.color = white; val lbl = fitText(text, label.ifEmpty { "21" }, w * 0.86f, h * 0.78f)
                c.drawText(lbl, x, top + h * 0.5f - (text.descent() + text.ascent()) / 2f, text)
            }
        }
    }

    /** Altura total ocupada pelo indicador acima da ponta (para limites de tela). */
    fun arrowHeight(style: Int, s: Float) = when (style) { 2 -> s * 1.6f; 8 -> s * 1.8f; 11 -> s * 1.6f; else -> s }

    /** Marcadores de pés. (x,y) = centro do ponto de contato; rx = semi-largura. */
    fun foot(c: Canvas, style: Int, x: Float, y: Float, rx: Float, a: Float, tSec: Float, pal: Palette) {
        val ry = rx * 0.30f
        val sw = (ry * 0.45f).coerceAtLeast(2f)
        rect.set(x - rx, y - ry, x + rx, y + ry)
        when (style) {
            0 -> ring(c, rect, argb(0xFFFFD24A.toInt(), a), sw, argb(0xFFFFD24A.toInt(), a * 0.16f))
            1 -> ring(c, rect, argb(pal.primary, a), sw, argb(pal.primary, a * 0.16f))
            2 -> ring(c, rect, argb(0xFFFFFFFF.toInt(), a), sw, argb(0xFFFFFFFF.toInt(), a * 0.14f))
            3 -> { ring(c, rect, argb(0xFFFFFFFF.toInt(), a), sw * 0.8f, 0); rect.inset(rx * 0.22f, ry * 0.22f); ring(c, rect, argb(pal.primary, a), sw * 0.8f, 0) }
            4 -> { for (k in 3 downTo 1) ring(c, rect, argb(pal.accent, a * 0.12f * (4 - k)), sw + k * sw * 0.7f, 0); ring(c, rect, argb(0xFFFFFFFF.toInt(), a), sw * 0.6f, 0) }
            5 -> { val k = 1f + 0.18f * Ease.pulse(tSec, 2f); rect.set(x - rx * k, y - ry * k, x + rx * k, y + ry * k); ring(c, rect, argb(pal.primary, a * (1.2f - 0.5f * Ease.pulse(tSec, 2f))), sw, argb(pal.primary, a * 0.12f)) }
            6 -> {
                ring(c, rect, argb(0xFFFFFFFF.toInt(), a), sw * 0.7f, 0)
                stroke.color = argb(pal.primary, a); stroke.strokeWidth = sw * 0.8f
                c.drawLine(x - rx * 1.25f, y, x - rx * 0.6f, y, stroke); c.drawLine(x + rx * 0.6f, y, x + rx * 1.25f, y, stroke)
                c.drawLine(x, y - ry * 1.9f, x, y - ry * 0.8f, stroke); c.drawLine(x, y + ry * 0.8f, x, y + ry * 1.9f, stroke)
                fill.shader = null; fill.color = argb(pal.primary, a); c.drawCircle(x, y, sw * 0.7f, fill)
            }
            else -> { // halo
                c.save(); c.translate(x, y); c.scale(1f, 0.30f)
                fill.shader = RadialGradient(0f, 0f, rx * 1.2f, intArrayOf(argb(0xFFFFFFFF.toInt(), a * 0.0f), argb(pal.primary, a * 0.55f), argb(pal.primary, 0f)), floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(0f, 0f, rx * 1.2f, fill); fill.shader = null; c.restore()
            }
        }
    }

    private fun ring(c: Canvas, r: RectF, color: Int, sw: Float, fillColor: Int) {
        if (fillColor != 0) { fill.shader = null; fill.color = fillColor; c.drawOval(r, fill) }
        stroke.color = color; stroke.strokeWidth = sw; c.drawOval(r, stroke)
    }

    @Suppress("unused") private fun unused() = PI * cos(0.0)
}
