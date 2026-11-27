package br.r21.studio.graphics

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import br.r21.studio.domain.Palette
import kotlin.math.cos
import kotlin.math.sin

data class CardContent(val title: String, val subtitle: String, val tag: String, val mono: String, val cta: String)

/** 8 aberturas e 6 encerramentos originais, sobre o próprio vídeo (sem arquivos externos). */
class Cards {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textAlign = Paint.Align.CENTER }
    private val mid = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bold; textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val rect = RectF()

    /** p = progresso 0..1 do cartão; dur em segundos. */
    fun intro(c: Canvas, style: Int, W: Float, H: Float, u: Float, p: Float, dur: Float, pal: Palette, k: CardContent) {
        val t = p * dur
        val fade = Ease.envelope(p, 1f, 0.01f, 0.22f)      // sai suavemente no fim
        val scrim = 0.62f * fade
        fill.color = argb(0xFF000000.toInt(), scrim); c.drawRect(0f, 0f, W, H, fill)
        val cx = W / 2f; val cy = H * 0.42f
        when (style) {
            0 -> { // varredura de linhas
                for (i in 0 until 3) {
                    val q = Ease.outCubic((p * 2.2f - i * 0.12f))
                    fill.color = argb(if (i == 1) pal.primary else 0xFFFFFFFF.toInt(), fade)
                    val y = cy + (i - 1) * u * 0.23f
                    c.drawRect(0f, y - u * 0.006f, W * q, y + u * 0.006f, fill)
                }
                titleBlock(c, cx, cy, u, Ease.outCubic(p * 3f), fade, pal, k, true)
            }
            1 -> { // impacto
                val q = Ease.outBack((p * 4f).coerceIn(0f, 1f))
                val sc = 2.4f - 1.4f * q
                val shake = if (p < 0.25f) sin(t * 80f) * u * 0.008f * (1f - p * 4f) else 0f
                c.save(); c.translate(shake, 0f); c.scale(sc, sc, cx, cy)
                titleBlock(c, cx, cy, u, 1f, fade * Ease.c(p * 8f), pal, k, true)
                c.restore()
                if (p < 0.08f) { fill.color = argb(0xFFFFFFFF.toInt(), (1f - p / 0.08f) * 0.55f); c.drawRect(0f, 0f, W, H, fill) }
            }
            2 -> { // faixas diagonais
                val colors = intArrayOf(pal.primary, 0xFFFFFFFF.toInt(), pal.dark)
                for (i in 0 until 3) {
                    val q = Ease.inOut((p * 2f - i * 0.1f).coerceIn(0f, 1f))
                    val out = Ease.inOut(((p - 0.55f) * 2.2f - i * 0.08f).coerceIn(0f, 1f))
                    val x0 = -W + (W * 1.6f) * q + W * 1.6f * out
                    path.reset(); val bh = u * 0.18f; val y0 = cy - u * 0.28f + i * bh * 1.05f
                    path.moveTo(x0, y0 + bh); path.lineTo(x0 + W * 0.9f, y0 + bh); path.lineTo(x0 + W * 0.9f + bh * 0.6f, y0); path.lineTo(x0 + bh * 0.6f, y0); path.close()
                    fill.color = argb(colors[i], fade * 0.95f); c.drawPath(path, fill)
                }
                titleBlock(c, cx, cy, u, Ease.c((p - 0.25f) * 3f), fade, pal, k, true)
            }
            3 -> { // partículas
                for (i in 0 until 46) {
                    val a = Det.hash(i, 1) * 6.2831f; val sp = 0.25f + Det.hash(i, 2) * 0.75f
                    val d = Ease.outCubic(p * 1.6f) * u * 0.9f * sp
                    val sz = u * (0.006f + Det.hash(i, 3) * 0.014f)
                    fill.color = argb(if (i % 3 == 0) pal.primary else 0xFFFFFFFF.toInt(), fade * (1f - p) * 0.9f + 0.1f * fade)
                    c.drawCircle(cx + cos(a) * d, cy + sin(a) * d, sz, fill)
                }
                titleBlock(c, cx, cy, u, Ease.outCubic(p * 2.5f), fade, pal, k, true)
            }
            4 -> { // máscara de texto
                val q = Ease.outCubic(p * 2.5f)
                c.save(); c.clipRect(0f, cy - u * 0.3f * q, W, cy + u * 0.3f * q + u * 0.25f * q)
                titleBlock(c, cx, cy, u, 1f, fade, pal, k, true)
                c.restore()
                fill.color = argb(pal.primary, fade); c.drawRect(cx - u * 0.4f * q, cy + u * 0.33f, cx + u * 0.4f * q, cy + u * 0.34f + u * 0.008f, fill)
            }
            5 -> { // cortinas
                titleBlock(c, cx, cy, u, 1f, fade * Ease.c((p - 0.15f) * 4f), pal, k, true)
                val q = Ease.inOut(((p - 0.1f) * 2.2f).coerceIn(0f, 1f))
                fill.color = argb(pal.secondary, fade); c.drawRect(0f, 0f, W / 2f * (1f - q), H, fill); c.drawRect(W - W / 2f * (1f - q), 0f, W, H, fill)
                fill.color = argb(pal.primary, fade); c.drawRect(W / 2f * (1f - q) - u * 0.01f, 0f, W / 2f * (1f - q), H, fill); c.drawRect(W - W / 2f * (1f - q), 0f, W - W / 2f * (1f - q) + u * 0.01f, H, fill)
            }
            6 -> { // pulso neon
                val ph = (t * 1.6f) % 1f
                for (kx in 0..1) { stroke.color = argb(pal.primary, fade * (1f - ph) * (1f - kx * 0.4f)); stroke.strokeWidth = u * 0.012f; c.drawCircle(cx, cy, u * (0.15f + 0.5f * ((ph + kx * 0.4f) % 1f)), stroke) }
                titleBlock(c, cx, cy, u, Ease.outCubic(p * 3f), fade * (0.85f + 0.15f * Ease.pulse(t, 3f)), pal, k, true)
            }
            else -> { // minimalista
                titleBlock(c, cx, cy, u, 1f, fade * Ease.c(p * 3f), pal, k, false)
                fill.color = argb(pal.primary, fade); val q = Ease.outCubic(p * 2f)
                c.drawRect(cx - u * 0.18f * q, cy + u * 0.3f, cx + u * 0.18f * q, cy + u * 0.3f + u * 0.006f, fill)
            }
        }
    }

    fun outro(c: Canvas, style: Int, W: Float, H: Float, u: Float, p: Float, dur: Float, pal: Palette, k: CardContent) {
        val t = p * dur
        val fadeIn = Ease.c(p * 6f)
        val bg = 0.66f * fadeIn
        fill.color = argb(0xFF000000.toInt(), bg); c.drawRect(0f, 0f, W, H, fill)
        val cx = W / 2f; val cy = H * 0.45f
        when (style) {
            0 -> { // chamada para inscrição: painel sobe
                val q = Ease.outCubic(p * 3f)
                val ph = u * 0.5f
                val top = H - (ph + u * 0.18f) * q
                fill.color = pal.primary; rect.set(u * 0.06f, top, W - u * 0.06f, top + ph); c.drawRoundRect(rect, u * 0.03f, u * 0.03f, fill)
                big.color = 0xFFFFFFFF.toInt(); val ttl = fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.14f)
                c.drawText(ttl, cx, top + ph * 0.42f, big)
                mid.color = argb(0xFFFFFFFF.toInt(), 0.92f); val sb = fitText(mid, k.subtitle, W - u * 0.3f, u * 0.075f)
                c.drawText(sb, cx, top + ph * 0.72f, mid)
                monoBadge(c, cx, cy - u * 0.15f, u * 0.28f, pal, k.mono, q)
            }
            1 -> { // faixas
                for (i in 0 until 2) {
                    val q = Ease.outCubic(p * 3f - i * 0.2f)
                    path.reset(); val y = cy - u * 0.2f + i * u * 0.2f; val x = -W * (1f - q)
                    path.moveTo(x, y + u * 0.17f); path.lineTo(x + W, y + u * 0.17f); path.lineTo(x + W + u * 0.1f, y); path.lineTo(x + u * 0.1f, y); path.close()
                    fill.color = if (i == 0) pal.primary else argb(0xFFFFFFFF.toInt(), 0.95f); c.drawPath(path, fill)
                }
                big.color = 0xFF111114.toInt(); val a = Ease.c(p * 4f)
                val l1 = fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.12f); big.color = argb(0xFFFFFFFF.toInt(), a); c.drawText(l1, cx, cy - u * 0.2f + u * 0.125f, big)
                big.color = argb(0xFF111114.toInt(), a); val l2 = fitText(big, k.subtitle.uppercase(), W - u * 0.3f, u * 0.1f); c.drawText(l2, cx, cy + u * 0.02f + u * 0.12f, big)
            }
            2 -> { // impacto final
                val q = Ease.outBack((p * 3.5f).coerceIn(0f, 1f)); val sc = 1.8f - 0.8f * q
                c.save(); c.scale(sc, sc, cx, cy)
                big.color = argb(0xFFFFFFFF.toInt(), Ease.c(p * 6f)); c.drawText(fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.17f), cx, cy, big)
                big.color = argb(pal.primary, Ease.c(p * 6f)); c.drawText(fitText(big, k.subtitle.uppercase(), W - u * 0.3f, u * 0.11f), cx, cy + u * 0.16f, big)
                c.restore()
            }
            3 -> { // neon
                val a = Ease.c(p * 4f) * (0.88f + 0.12f * Ease.pulse(t, 3f))
                for (kk in 3 downTo 1) { big.style = Paint.Style.STROKE; big.strokeWidth = u * 0.012f * kk; big.color = argb(pal.primary, a * 0.14f); c.drawText(fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.13f), cx, cy, big) }
                big.style = Paint.Style.FILL; big.color = argb(0xFFFFFFFF.toInt(), a); c.drawText(fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.13f), cx, cy, big)
                mid.color = argb(pal.primary, a); c.drawText(fitText(mid, k.subtitle, W - u * 0.3f, u * 0.07f), cx, cy + u * 0.12f, mid)
            }
            4 -> { // minimalista
                val a = Ease.c(p * 3f)
                big.color = argb(0xFFFFFFFF.toInt(), a); c.drawText(fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.11f), cx, cy, big)
                fill.color = argb(pal.primary, a); c.drawRect(cx - u * 0.15f, cy + u * 0.04f, cx + u * 0.15f, cy + u * 0.046f, fill)
                mid.color = argb(0xFFFFFFFF.toInt(), a * 0.85f); c.drawText(fitText(mid, k.subtitle, W - u * 0.3f, u * 0.06f), cx, cy + u * 0.13f, mid)
            }
            else -> { // cortina fechando
                val q = Ease.inOut(p * 2.2f)
                fill.color = argb(pal.secondary, 1f); c.drawRect(0f, 0f, W / 2f * q, H, fill); c.drawRect(W - W / 2f * q, 0f, W, H, fill)
                fill.color = pal.primary; c.drawRect(W / 2f * q - u * 0.01f, 0f, W / 2f * q, H, fill); c.drawRect(W - W / 2f * q, 0f, W - W / 2f * q + u * 0.01f, H, fill)
                val a = Ease.c((p - 0.4f) * 3f)
                big.color = argb(0xFFFFFFFF.toInt(), a); c.drawText(fitText(big, k.cta.uppercase(), W - u * 0.3f, u * 0.12f), cx, cy, big)
                mid.color = argb(pal.primary, a); c.drawText(fitText(mid, k.subtitle, W - u * 0.3f, u * 0.07f), cx, cy + u * 0.11f, mid)
            }
        }
    }

    private fun monoBadge(c: Canvas, cx: Float, cy: Float, r: Float, pal: Palette, mono: String, q: Float) {
        fill.color = argb(pal.dark, q); c.drawCircle(cx, cy, r, fill)
        stroke.color = argb(pal.primary, q); stroke.strokeWidth = r * 0.1f; c.drawCircle(cx, cy, r, stroke)
        big.color = argb(0xFFFFFFFF.toInt(), q); val m = fitText(big, mono, r * 1.5f, r * 1.1f)
        c.drawText(m, cx, cy - (big.descent() + big.ascent()) / 2f, big)
    }

    private fun titleBlock(c: Canvas, cx: Float, cy: Float, u: Float, appear: Float, alpha: Float, pal: Palette, k: CardContent, badge: Boolean) {
        val a = alpha * Ease.c(appear)
        if (a <= 0.01f) return
        if (badge) monoBadge(c, cx, cy - u * 0.2f, u * 0.17f, pal, k.mono, a)
        big.color = argb(0xFFFFFFFF.toInt(), a)
        val ty = cy + u * 0.07f + (1f - Ease.c(appear)) * u * 0.05f
        c.drawText(fitText(big, k.title.uppercase(), u * 0.92f, u * 0.17f), cx, ty, big)
        if (k.subtitle.isNotEmpty()) { mid.color = argb(pal.primary, a); c.drawText(fitText(mid, k.subtitle.uppercase(), u * 0.92f, u * 0.085f), cx, ty + u * 0.11f, mid) }
        if (k.tag.isNotEmpty()) {
            mid.color = argb(0xFFFFFFFF.toInt(), a * 0.9f); val tg = fitText(mid, k.tag.uppercase(), u * 0.8f, u * 0.06f)
            val w = mid.measureText(tg) + u * 0.08f
            fill.color = argb(pal.primary, a); rect.set(cx - w / 2, ty + u * 0.17f, cx + w / 2, ty + u * 0.17f + u * 0.085f); c.drawRoundRect(rect, u * 0.012f, u * 0.012f, fill)
            mid.color = argb(0xFFFFFFFF.toInt(), a); c.drawText(tg, cx, ty + u * 0.17f + u * 0.062f, mid)
        }
    }
}
