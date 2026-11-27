package br.r21.studio.graphics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Fontes esportivas incorporadas (Barlow Condensed, SIL OFL 1.1) com fallback para fontes do sistema. */
object Fonts {
    @Volatile var semi: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    @Volatile var bold: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    @Volatile var extra: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private var done = false
    fun init(ctx: Context) {
        if (done) return
        try {
            semi = Typeface.createFromAsset(ctx.assets, "fonts/BarlowCondensed-SemiBold.ttf")
            bold = Typeface.createFromAsset(ctx.assets, "fonts/BarlowCondensed-Bold.ttf")
            extra = Typeface.createFromAsset(ctx.assets, "fonts/BarlowCondensed-ExtraBold.ttf")
        } catch (_: Exception) { /* fallback de sistema */ }
        done = true
    }
}

object Ease {
    fun c(t: Float) = t.coerceIn(0f, 1f)
    fun outCubic(t: Float) = 1f - (1f - c(t)).pow(3)
    fun inCubic(t: Float) = c(t).pow(3)
    fun inOut(t: Float): Float { val x = c(t); return if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2 }
    fun outBack(t: Float): Float { val x = c(t); val c1 = 1.70158f; val c3 = c1 + 1; return 1 + c3 * (x - 1).pow(3) + c1 * (x - 1).pow(2) }
    fun pulse(tSec: Float, hz: Float) = 0.5f + 0.5f * sin(2f * PI.toFloat() * hz * tSec)
    /** Rampa: sobe em [0,inT], mantém, desce nos últimos outT de dur. */
    fun envelope(t: Float, dur: Float, inT: Float, outT: Float): Float {
        if (t < 0f || t > dur) return 0f
        return minOf(c(t / inT.coerceAtLeast(1e-3f)), c((dur - t) / outT.coerceAtLeast(1e-3f)))
    }
}

/** Ruído/hash determinístico para partículas e variações. */
object Det {
    fun hash(i: Int, seed: Int): Float {
        var n = i * 374761393 + seed * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return (n and 0xFFFF) / 65535f
    }
}

fun argb(color: Int, alpha: Float): Int {
    val a = ((color ushr 24) and 0xFF) * alpha.coerceIn(0f, 1f)
    return (color and 0x00FFFFFF) or (a.toInt() shl 24)
}

/** Ajusta o tamanho do texto para caber em maxW; retorna o texto (truncado com … se ainda não couber). */
fun fitText(p: Paint, text: String, maxW: Float, baseSize: Float, minFactor: Float = 0.5f): String {
    p.textSize = baseSize
    if (p.measureText(text) <= maxW) return text
    var size = baseSize
    while (size > baseSize * minFactor) { size *= 0.94f; p.textSize = size; if (p.measureText(text) <= maxW) return text }
    var t = text
    while (t.length > 1 && p.measureText("$t…") > maxW) t = t.dropLast(1)
    return "$t…"
}

fun Canvas.textCentered(p: Paint, text: String, cx: Float, baseline: Float) {
    val old = p.textAlign
    p.textAlign = Paint.Align.CENTER
    drawText(text, cx, baseline, p)
    p.textAlign = old
}

/** Quebra em até maxLines linhas respeitando a largura; reduz fonte se necessário. */
fun wrapLines(p: Paint, text: String, maxW: Float, baseSize: Float, maxLines: Int): Pair<List<String>, Float> {
    var size = baseSize
    while (true) {
        p.textSize = size
        val words = text.split(" ").filter { it.isNotEmpty() }
        val lines = ArrayList<String>()
        var cur = ""
        for (w in words) {
            val t = if (cur.isEmpty()) w else "$cur $w"
            if (p.measureText(t) <= maxW) cur = t else { if (cur.isNotEmpty()) lines.add(cur); cur = w }
        }
        if (cur.isNotEmpty()) lines.add(cur)
        val fits = lines.size <= maxLines && lines.all { p.measureText(it) <= maxW }
        if (fits || size < baseSize * 0.4f) {
            if (lines.size > maxLines) return Pair(lines.take(maxLines), size)
            return Pair(lines, size)
        }
        size *= 0.93f
    }
}
