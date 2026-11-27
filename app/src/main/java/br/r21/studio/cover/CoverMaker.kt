package br.r21.studio.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.Palette
import br.r21.studio.domain.Track
import br.r21.studio.domain.VideoInfo
import br.r21.studio.graphics.Fonts
import br.r21.studio.graphics.argb
import br.r21.studio.graphics.fitText
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Capas a partir de quadros reais do vídeo (sem substituir o atleta); fundo/textos/selo gerados por código. */
object CoverMaker {
    data class Candidate(val tUs: Long, val score: Float)

    /** Escolhe quadros por nitidez, visibilidade do alvo e composição. */
    fun rank(ctx: Context, uri: Uri, info: VideoInfo, track: Track?, count: Int = 14): List<Candidate> {
        val mmr = MediaMetadataRetriever()
        val out = ArrayList<Candidate>()
        try {
            mmr.setDataSource(ctx, uri)
            for (i in 1..count) {
                val t = info.durationUs * i / (count + 1)
                val bmp = mmr.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                val small = Bitmap.createScaledBitmap(bmp, 160, (160f * bmp.height / bmp.width).toInt().coerceAtLeast(8), true)
                val sharp = sharpness(small)
                val st = track?.stateAt(t)
                val vis = if (st != null) 1f else 0f
                var comp = 0f
                if (st != null) {
                    val thirds = minOf(abs(st.box.cx - 1f / 3f), abs(st.box.cx - 2f / 3f), abs(st.box.cx - 0.5f))
                    val size = st.box.h.coerceIn(0f, 0.6f) / 0.6f
                    comp = (1f - thirds * 2f).coerceIn(0f, 1f) * 0.5f + size * 0.5f
                }
                out.add(Candidate(t, sharp * 0.4f + vis * 0.4f + comp * 0.2f))
                if (small !== bmp) small.recycle(); bmp.recycle()
            }
        } catch (_: Exception) {} finally { try { mmr.release() } catch (_: Exception) {} }
        return out.sortedByDescending { it.score }
    }

    private fun sharpness(b: Bitmap): Float {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        fun g(i: Int) = (Color.red(px[i]) * 0.3f + Color.green(px[i]) * 0.59f + Color.blue(px[i]) * 0.11f)
        var s = 0.0; var s2 = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val l = 4 * g(i) - g(i - 1) - g(i + 1) - g(i - w) - g(i + w)
            s += l; s2 += l * l; n++
        }
        val v = (s2 / n - (s / n) * (s / n)).toFloat()
        return (v / 900f).coerceIn(0f, 1f)
    }

    fun frameAt(ctx: Context, uri: Uri, tUs: Long): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try { mmr.setDataSource(ctx, uri); mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST) } catch (_: Exception) { null } finally { try { mmr.release() } catch (_: Exception) {} }
    }

    /** Compõe a capa W x H com o quadro inteiro preservado (sem recorte do atleta). */
    fun compose(frame: Bitmap, w: Int, h: Int, title: String, subtitle: String, mono: String, pal: Palette): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // fundo: o próprio quadro ampliado e desfocado (redução/ampliação) + escurecimento
        val tiny = Bitmap.createScaledBitmap(frame, max(8, frame.width / 24), max(8, frame.height / 24), true)
        val srcAspect = frame.width.toFloat() / frame.height; val dstAspect = w.toFloat() / h
        val bgSrc = if (srcAspect > dstAspect) { val cw = (tiny.height * dstAspect).toInt(); android.graphics.Rect((tiny.width - cw) / 2, 0, (tiny.width + cw) / 2, tiny.height) }
        else { val ch = (tiny.width / dstAspect).toInt(); android.graphics.Rect(0, (tiny.height - ch) / 2, tiny.width, (tiny.height + ch) / 2) }
        c.drawBitmap(tiny, bgSrc, RectF(0f, 0f, w.toFloat(), h.toFloat()), p)
        p.color = argb(0xFF000000.toInt(), 0.45f); c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        // quadro real preservado
        val scale = min(w.toFloat() / frame.width, h.toFloat() / frame.height)
        val fw = frame.width * scale; val fh = frame.height * scale
        val dst = RectF((w - fw) / 2, (h - fh) / 2, (w + fw) / 2, (h + fh) / 2)
        c.drawBitmap(frame, null, dst, p)
        // faixa diagonal e degradês
        val u = min(w.toFloat(), h * 0.5625f)
        val path = Path(); path.moveTo(0f, h * 0.70f); path.lineTo(w.toFloat(), h * 0.62f); path.lineTo(w.toFloat(), h.toFloat()); path.lineTo(0f, h.toFloat()); path.close()
        p.shader = LinearGradient(0f, h * 0.6f, 0f, h.toFloat(), argb(pal.secondary, 0.0f), argb(pal.secondary, 0.92f), Shader.TileMode.CLAMP); c.drawPath(path, p); p.shader = null
        p.color = pal.primary; c.drawRect(0f, h * 0.70f - 6f, w * 0.55f, h * 0.70f + 6f, p)
        // textos
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; color = Color.WHITE; setShadowLayer(u * 0.01f, 0f, u * 0.006f, 0xAA000000.toInt()) }
        val t = fitText(tp, title.uppercase(), w * 0.88f, u * 0.17f)
        c.drawText(t, w * 0.06f, h * 0.84f, tp)
        if (subtitle.isNotBlank()) { tp.color = pal.primary.let { if (it == Color.WHITE) 0xFFFFD24A.toInt() else it }; val st = fitText(tp, subtitle.uppercase(), w * 0.88f, u * 0.085f); c.drawText(st, w * 0.06f, h * 0.84f + u * 0.11f, tp) }
        // selo com monograma
        p.color = pal.primary; c.drawCircle(w * 0.88f, h * 0.10f, u * 0.095f, p)
        val mp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; color = Color.WHITE; textAlign = Paint.Align.CENTER }
        val m = fitText(mp, mono, u * 0.14f, u * 0.1f); c.drawText(m, w * 0.88f, h * 0.10f - (mp.descent() + mp.ascent()) / 2, mp)
        return out
    }

    @Suppress("unused") private fun unused(cfg: JobConfig) = cfg
}
