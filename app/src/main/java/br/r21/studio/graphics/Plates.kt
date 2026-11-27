package br.r21.studio.graphics

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import br.r21.studio.domain.Palette
import kotlin.math.max
import kotlin.math.min

data class PlateContent(val name: String, val details: String, val social: String, val mono: String)

/** 10 tarjas animadas (entrada por deslize/máscara/expansão, permanência e saída). */
class Plates {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER }
    private val tName = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra }
    private val tSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.semi }
    private val path = Path()
    private val r = RectF()

    private fun wrapFixed(p: Paint, text: String, maxW: Float, size: Float, maxLines: Int): List<String> {
        if (text.isBlank()) return emptyList()
        p.textSize = size
        val words = text.split(" ", "  ").filter { it.isNotEmpty() }
        val lines = ArrayList<String>(); var cur = ""
        for (w in words) {
            val t = if (cur.isEmpty()) w else "$cur $w"
            if (p.measureText(t) <= maxW) cur = t else { if (cur.isNotEmpty()) lines.add(cur); cur = w }
        }
        if (cur.isNotEmpty()) lines.add(cur)
        if (lines.size > maxLines) { val keep = lines.take(maxLines).toMutableList(); var last = keep.last(); while (last.length > 1 && p.measureText("$last…") > maxW) last = last.dropLast(1); keep[maxLines - 1] = "$last…"; return keep }
        return lines
    }

    private fun textWidth(u: Float, pw: Float) = max(u * 0.2f, pw - u * 0.25f - u * 0.04f)
    private fun detailLines(u: Float, pw: Float, c: PlateContent) = wrapFixed(tSmall, c.details.uppercase(), textWidth(u, pw), u * 0.034f, 2)
    private fun socialLines(u: Float, pw: Float, c: PlateContent) = wrapFixed(tSmall, c.social.replace("|", " • "), textWidth(u, pw), u * 0.031f, 2)

    /** Largura e altura da tarja: o texto QUEBRA em linhas (nada é espremido nem cortado) e a altura cresce com as linhas. */
    fun measure(u: Float, content: PlateContent, pw: Float = u * 0.90f): Pair<Float, Float> {
        val nLines = detailLines(u, pw, content).size + socialLines(u, pw, content).size
        val ph = u * 0.028f + u * 0.078f + nLines * u * 0.041f + u * 0.02f
        return Pair(pw, max(ph, u * 0.13f))
    }

    /**
     * Desenha a tarja no retângulo (left, top, w, h). p = progresso de animação 0..1 (entrada) e q = saída 0..1.
     */
    fun draw(c: Canvas, style: Int, left: Float, top: Float, w: Float, h: Float, enter: Float, exit: Float, pal: Palette, content: PlateContent) {
        val vis = enter * (1f - exit)
        if (vis <= 0.001f) return
        val e = Ease.outCubic(enter); val x = Ease.inCubic(exit)
        c.save()
        var dx = 0f
        when (style % 3) {
            0 -> dx = -(1f - e) * (w + left) - x * (w + left)
            1 -> { val reveal = e * (1f - x); c.clipRect(left, top - 4f, left + w * reveal + 2f, top + h + 4f) }
            else -> { val k = e * (1f - x); c.translate(0f, (top + h / 2f) * 0f); c.scale(1f, k, left, top + h / 2f) }
        }
        c.translate(dx, 0f)
        val white = 0xFFFFFFFF.toInt(); val black = 0xFF000000.toInt()
        val pad = h * 0.14f
        val monoR = h * 0.36f
        var tx = left + pad * 1.4f
        var textR = left + w - pad
        val wantMono = style in listOf(0, 6, 7, 9)
        when (style) {
            0 -> { // transmissão: paralelogramo escuro + bloco do monograma
                val sk = h * 0.28f
                path.reset(); path.moveTo(left + sk, top); path.lineTo(left + w, top); path.lineTo(left + w - sk, top + h); path.lineTo(left, top + h); path.close()
                fill.color = argb(pal.secondary, 0.92f); c.drawPath(path, fill)
                path.reset(); path.moveTo(left + sk, top); path.lineTo(left + sk + h * 1.05f, top); path.lineTo(left + h * 1.05f, top + h); path.lineTo(left, top + h); path.close()
                fill.color = pal.primary; c.drawPath(path, fill)
                fill.color = argb(white, 0.9f); c.drawRect(left + sk, top, left + w, top + h * 0.045f, fill)
                tx = left + h * 1.25f
            }
            1 -> { // vermelho/preto
                fill.color = argb(black, 0.88f); c.drawRect(left, top, left + w, top + h, fill)
                fill.color = pal.primary; c.drawRect(left, top, left + w, top + h * 0.5f, fill)
            }
            2 -> { // dourada
                r.set(left, top, left + w, top + h)
                fill.color = argb(0xFF0B0B0D.toInt(), 0.9f); c.drawRoundRect(r, h * 0.2f, h * 0.2f, fill)
                stroke.color = pal.primary; stroke.strokeWidth = h * 0.045f; c.drawRoundRect(r, h * 0.2f, h * 0.2f, stroke)
            }
            3 -> { // minimalista
                fill.color = pal.primary; c.drawRect(left, top + h * 0.06f, left + h * 0.06f, top + h * 0.94f, fill)
                tx = left + h * 0.22f
            }
            4 -> { // neon
                r.set(left, top, left + w, top + h)
                fill.color = argb(pal.secondary, 0.7f); c.drawRoundRect(r, h * 0.12f, h * 0.12f, fill)
                for (k in 3 downTo 1) { stroke.color = argb(pal.primary, 0.12f * (4 - k)); stroke.strokeWidth = h * (0.03f + 0.03f * k); c.drawRoundRect(r, h * 0.12f, h * 0.12f, stroke) }
                stroke.color = pal.primary; stroke.strokeWidth = h * 0.03f; c.drawRoundRect(r, h * 0.12f, h * 0.12f, stroke)
            }
            5 -> { // editorial
                fill.color = argb(0xFFF6F6F6.toInt(), 0.95f); c.drawRect(left, top, left + w, top + h, fill)
                fill.color = pal.accent; c.drawRect(left, top + h * 0.92f, left + w, top + h, fill)
            }
            6 -> { // campeonato: pílula com selo numérico
                r.set(left, top, left + w, top + h)
                fill.color = argb(pal.dark, 0.93f); c.drawRoundRect(r, h / 2, h / 2, fill)
                tx = left + h * 1.2f; textR = left + w - h * 0.5f
            }
            7 -> { // base
                val sk = h * 0.22f
                path.reset(); path.moveTo(left + sk, top); path.lineTo(left + w, top); path.lineTo(left + w - sk, top + h); path.lineTo(left, top + h); path.close()
                fill.color = argb(pal.primary, 0.95f); c.drawPath(path, fill)
                fill.color = argb(white, 0.9f)
                c.drawRect(left + w * 0.62f, top, left + w * 0.64f, top + h, fill)
                tx = left + h * 1.15f
            }
            8 -> { // futsal: linhas de quadra sutis
                fill.color = argb(pal.secondary, 0.9f); c.drawRect(left, top, left + w, top + h, fill)
                stroke.color = argb(white, 0.16f); stroke.strokeWidth = h * 0.02f
                c.drawCircle(left + w * 0.9f, top + h / 2, h * 0.38f, stroke); c.drawLine(left + w * 0.9f, top, left + w * 0.9f, top + h, stroke)
                fill.color = pal.primary; c.drawRect(left, top, left + h * 0.08f, top + h, fill)
                tx = left + h * 0.3f
            }
            else -> { // treino profissional
                fill.color = argb(pal.dark, 0.93f); c.drawRect(left, top, left + w, top + h, fill)
                fill.color = pal.primary; c.drawRect(left, top, left + w, top + h * 0.07f, fill)
                tx = left + h * 1.2f
            }
        }
        if (wantMono) {
            val mx = if (style == 0) left + h * 0.5f else left + pad + monoR
            val my = top + h / 2f
            when (style) {
                6 -> { fill.color = pal.primary; c.drawCircle(left + h / 2, my, h * 0.4f, fill) }
                9 -> { fill.color = argb(white, 0.1f); c.drawCircle(mx, my, monoR, fill); stroke.color = pal.primary; stroke.strokeWidth = h * 0.04f; c.drawCircle(mx, my, monoR, stroke) }
                7 -> { fill.color = argb(black, 0.35f); c.drawCircle(mx, my, monoR, fill) }
                else -> {}
            }
            tName.color = if (style == 0 || style == 7 || style == 6 || style == 9) white else pal.primary
            val mt = content.mono
            tName.textAlign = Paint.Align.CENTER
            val cx = if (style == 6) left + h / 2 else mx
            val fitted = fitText(tName, mt, monoR * 1.7f, h * 0.5f)
            c.drawText(fitted, cx, my - (tName.descent() + tName.ascent()) / 2f, tName)
            tName.textAlign = Paint.Align.LEFT
        }
        // textos (com quebra de linha): nome grande + detalhes + redes, em tamanhos fixos relativos ao app
        val u = w / 0.9f
        val darkText = style == 5
        val nameColor = when (style) { 5 -> 0xFF111114.toInt(); 3 -> white; 2 -> pal.primary; else -> white }
        val tw = min(max(10f, textR - tx), textWidth(u, w))
        val nameSize = u * 0.072f
        tName.color = nameColor; tName.textAlign = Paint.Align.LEFT
        if (style == 3) tName.setShadowLayer(h * 0.05f, 0f, h * 0.025f, argb(black, 0.7f)) else tName.clearShadowLayer()
        val nm = fitText(tName, content.name.uppercase(), tw, nameSize)
        var by = top + u * 0.028f + tName.textSize * 0.85f
        c.drawText(nm, tx, by, tName)
        tName.clearShadowLayer()
        tSmall.textAlign = Paint.Align.LEFT
        tSmall.color = if (darkText) 0xFF333338.toInt() else argb(white, 0.94f)
        for (ln in detailLines(u, w, content)) { tSmall.textSize = u * 0.034f; by += u * 0.041f; c.drawText(ln, tx, by, tSmall) }
        tSmall.color = if (darkText) pal.accent else if (style == 2) argb(pal.primary, 0.95f) else argb(if (style == 0 || style == 1 || style == 7) white else pal.primary, 0.9f)
        for (ln in socialLines(u, w, content)) { tSmall.textSize = u * 0.031f; by += u * 0.041f; c.drawText(ln, tx, by, tSmall) }
        c.restore()
    }
}
