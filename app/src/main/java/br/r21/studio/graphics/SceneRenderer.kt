package br.r21.studio.graphics

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import br.r21.studio.domain.FramingPlan
import br.r21.studio.domain.Framing
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.MarkerLogic
import br.r21.studio.domain.MarkerMode
import br.r21.studio.domain.Modality
import br.r21.studio.domain.Palette
import br.r21.studio.domain.PlateMode
import br.r21.studio.domain.Track
import br.r21.studio.domain.VideoInfo
import kotlin.math.max
import kotlin.math.min

/**
 * Cena única compartilhada por prévia e exportação. Todo quadro é função do timestamp de mídia
 * (tUs, em tempo de origem); nenhum relógio de UI é usado.
 */
class SceneRenderer(
    private val cfg: JobConfig,
    private val info: VideoInfo,
    private val track: Track?,
    private val plan: FramingPlan,
    private val clipStartUs: Long,
    private val clipEndUs: Long,
) {
    private val preset = cfg.preset(info)
    val palette: Palette = cfg.palette(info)
    private val arrowStyle = cfg.arrow ?: preset.arrow
    private val footStyle = cfg.foot ?: preset.foot
    private val plateStyle = cfg.plate ?: preset.plate
    private val introStyle = cfg.intro ?: preset.intro
    private val outroStyle = cfg.outro ?: preset.outro
    private val introSec = cfg.introSec ?: preset.introSec
    private val outroSec = cfg.outroSec ?: preset.outroSec
    private val marker = cfg.marker ?: preset.marker
    private val clipDur = (clipEndUs - clipStartUs) / 1e6f
    private val modality = if (cfg.modality == Modality.PERSONALIZADO) preset.modality else cfg.modality

    private val ind = Indicators()
    private val plates = Plates()
    private val cards = Cards()
    private val bg = Backgrounds()
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textAlign = Paint.Align.CENTER }
    private val ts = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val clipPath = Path()
    private val eventsRel = cfg.events.map { (it.tUs - clipStartUs) / 1e6f }

    private var drew = false
    val mono: String = monogram()
    private val plateContent: PlateContent? = buildPlate()

    private fun monogram(): String {
        val n = cfg.texts.name.trim()
        if (cfg.texts.number.isNotBlank()) return cfg.texts.number.trim()
        if (n.isNotEmpty()) { val w = n.split(" ").filter { it.isNotEmpty() }; return (w.first().take(1) + (if (w.size > 1) w.last().take(1) else "")).uppercase() }
        return "R"
    }

    private fun buildPlate(): PlateContent? {
        val f = cfg.plateFields; val t = cfg.texts
        val name = if ("name" in f) t.name.trim() else ""
        val det = ArrayList<String>()
        if ("number" in f && t.number.isNotBlank()) det.add("#" + t.number.trim().removePrefix("#"))
        if ("position" in f && t.position.isNotBlank()) det.add(t.position.trim())
        if ("foot" in f && t.foot.isNotBlank()) det.add(t.foot.trim())
        if ("club" in f && t.club.isNotBlank()) det.add(t.club.trim())
        if ("nationality" in f && t.nationality.isNotBlank()) det.add(t.nationality.trim())
        if ("subtitle" in f && t.subtitle.isNotBlank()) det.add(t.subtitle.trim())
        val social = if ("social" in f) t.social.trim() else ""
        val title = name.ifEmpty { if (det.isNotEmpty()) det.removeAt(0) else "" }
        if (title.isEmpty() && social.isEmpty()) return null
        return PlateContent(title, det.joinToString("  •  "), social, mono)
    }

    /** Desenha o quadro de saída W x H para o timestamp de origem tUs. */
    fun draw(c: Canvas, W: Int, H: Int, tUs: Long): Boolean {
        drew = false
        val w = W.toFloat(); val h = H.toFloat()
        val u = min(w, h * 0.5625f)
        val tSec = tUs / 1e6f
        val tRel = (tUs - clipStartUs) / 1e6f
        val region = plan.region(tUs)
        val portrait = w / h < 0.75f
        val safe = cfg.safeZones && portrait

        // 1) fundo gráfico nas faixas fora do vídeo
        if (plan.mode == Framing.FIT_GRAPHIC) {
            val vl = plan.toOutX(0f, region, w); val vr = plan.toOutX(1f, region, w)
            val vt = plan.toOutY(0f, region, h); val vb = plan.toOutY(1f, region, h)
            if (vl > 1f || vt > 1f || vr < w - 1f || vb < h - 1f) {
                c.save()
                clipPath.reset(); clipPath.addRect(max(0f, vl), max(0f, vt), min(w, vr), min(h, vb), Path.Direction.CW)
                c.clipOutPath(clipPath)
                bg.sportsFill(c, w, h, tSec, palette, modality); drew = true
                c.restore()
            }
        }

        val introOn = introStyle >= 0 && introSec > 0f
        val outroOn = outroStyle >= 0 && outroSec > 0f
        val textStart = (if (introOn) introSec else 0f) + 0.2f

        // 2) rastreamento: indicador e pés
        val st = if (tUs in clipStartUs..clipEndUs) track?.stateAt(tUs) else null
        if (st != null && marker != MarkerMode.OFF) {
            val lv = MarkerLogic.level(marker, tRel, eventsRel, st.conf)
            val a = st.alpha * lv.alpha
            val b = st.box
            val cx = plan.toOutX(b.cx, region, w)
            val topY = plan.toOutY(b.t, region, h)
            val botY = plan.toOutY(b.b, region, h)
            val bw = b.w / region.w * w
            if (a > 0.02f && cx > -bw && cx < w + bw && botY > 0f && topY < h) {
                val s = (bw * 0.78f).coerceIn(u * 0.05f, u * 0.15f) * lv.scale
                val minTop = if (safe) h * 0.07f else h * 0.02f
                val tip = max(topY - s * 0.2f, minTop + ind.arrowHeight(arrowStyle, s)).coerceAtMost(botY)
                drew = true
                if (arrowStyle >= 0) ind.arrow(c, arrowStyle, cx.coerceIn(s, w - s), tip, s, a, tSec, palette, mono)
                val feetVisible = b.b < 0.99f && botY < h * 0.995f
                if (footStyle >= 0 && feetVisible && st.conf >= 0.55f) {
                    val rx = (bw * 0.7f).coerceIn(u * 0.04f, u * 0.2f)
                    ind.foot(c, footStyle, cx, botY - rx * 0.05f, rx, a * 0.95f, tSec, palette)
                }
            }
        }

        // 3) tarja
        val pc = plateContent
        if (pc != null && cfg.plateMode != PlateMode.OFF) {
            val start = textStart + 0.15f
            val dur = cfg.plateSec
            val local = tRel - start
            if (local in 0f..dur) {
                val (pw0, ph) = plates.measure(u, pc)
                val enter = Ease.c(local / 0.5f); val exit = Ease.c((local - (dur - 0.4f)) / 0.4f)
                var pw = pw0
                var left = w * 0.05f
                var top = (if (safe) h * 0.79f else h * 0.92f) - ph
                if (cfg.plateMode == PlateMode.NEAR && st != null) {
                    pw = min(pw0, u * 0.66f)
                    val bx = plan.toOutX(st.box.cx, region, w); val bbw = st.box.w / region.w * w
                    left = if (bx < w / 2) bx + bbw * 0.7f else bx - bbw * 0.7f - pw
                    left = left.coerceIn(w * 0.02f, w - pw - w * 0.02f)
                    top = (plan.toOutY(st.box.t, region, h) + (plan.toOutY(st.box.b, region, h) - plan.toOutY(st.box.t, region, h)) * 0.25f).coerceIn(h * 0.1f, h * 0.85f - ph)
                } else if (st != null) {
                    // evita cobrir o atleta: sobe a tarja se houver sobreposição
                    val bl = plan.toOutX(st.box.l, region, w); val br = plan.toOutX(st.box.r, region, w)
                    val bt = plan.toOutY(st.box.t, region, h); val bb = plan.toOutY(st.box.b, region, h)
                    if (bl < left + pw && br > left && bt < top + ph && bb > top) top = max(h * 0.16f, min(top, bt - ph - u * 0.03f).let { if (it < h * 0.16f) h * 0.16f else it })
                }
                drew = true
                plates.draw(c, plateStyle, left, top, pw, ph, enter, exit, palette, pc)
            }
        }

        // 4) texto superior
        val top = cfg.texts.top.trim()
        if (top.isNotEmpty()) topText(c, w, h, u, top, tRel - textStart, 2.8f, if (safe) h * 0.15f else h * 0.09f)

        // 5) eventos confirmados
        for ((i, e) in cfg.events.withIndex()) {
            val local = eventsRel[i] + 0.2f
            val et = tRel - (eventsRel[i] - 0.2f)
            if (et in 0f..2.0f) {
                val txt = e.text.ifBlank { e.kind }.uppercase()
                topText(c, w, h, u * 0.9f, txt, et, 2.0f, h * 0.30f, accent = true)
            }
            @Suppress("UNUSED_VARIABLE") val unused = local
        }

        // 6) abertura / encerramento sobre o vídeo
        if (introOn && tRel in 0f..introSec) {
            drew = true
            cards.intro(c, introStyle, w, h, u, tRel / introSec, introSec, palette,
                CardContent(cfg.texts.name.ifBlank { "R21" }, cfg.texts.introLine, modality.label, mono, ""))
        }
        if (outroOn && tRel >= clipDur - outroSec && tRel <= clipDur + 0.05f) {
            drew = true
            cards.outro(c, outroStyle, w, h, u, ((tRel - (clipDur - outroSec)) / outroSec).coerceIn(0f, 1f), outroSec, palette,
                CardContent("", cfg.texts.social.ifBlank { cfg.texts.club }, "", mono, cfg.texts.outroLine.ifBlank { "ACOMPANHE A EVOLUÇÃO" }))
        }
        return drew
    }

    private fun topText(c: Canvas, w: Float, h: Float, u: Float, text: String, local: Float, dur: Float, y: Float, accent: Boolean = false) {
        if (local < 0f || local > dur) return
        val enter = Ease.c(local / 0.45f); val exit = Ease.c((local - (dur - 0.35f)) / 0.35f)
        val alpha = enter * (1f - exit)
        if (alpha <= 0.01f) return
        drew = true
        val variant = (preset.arrow + (if (accent) 1 else 0)) % 4
        val (lines, size) = wrapLines(tp, text.uppercase(), w * 0.88f, u * 0.15f, 2)
        tp.textSize = size; ts.textSize = size
        ts.strokeWidth = size * 0.14f
        val lh = size * 0.92f
        c.save()
        val cx = w / 2f
        when (variant) {
            0 -> { val sc = 1f + 0.7f * (1f - Ease.outBack(enter)); c.scale(sc, sc, cx, y) }
            1 -> { c.clipRect(cx - w * 0.5f * Ease.outCubic(enter), 0f, cx + w * 0.5f * Ease.outCubic(enter), h) }
            2 -> { c.translate(0f, (1f - Ease.outCubic(enter)) * size * 0.8f) }
            else -> { c.translate((1f - Ease.outCubic(enter)) * -w * 0.4f, 0f) }
        }
        for ((i, ln) in lines.withIndex()) {
            val by = y + size * 0.8f + i * lh
            ts.color = argb(0xFF000000.toInt(), alpha * 0.9f)
            c.drawText(ln, cx, by, ts)
            tp.setShadowLayer(size * 0.08f, 0f, size * 0.05f, argb(0xFF000000.toInt(), alpha * 0.6f))
            tp.color = argb(if (i == 0 && !accent) 0xFFFFFFFF.toInt() else palette.primary.let { if (accent) it else 0xFFFFFFFF.toInt() }, alpha)
            if (accent && palette.primary == 0xFFFFFFFF.toInt()) tp.color = argb(0xFFFFD24A.toInt(), alpha)
            c.drawText(ln, cx, by, tp)
            tp.clearShadowLayer()
        }
        // sublinhado de destaque
        val uw = lines.maxOf { tp.measureText(it) } * 0.5f * Ease.outCubic(enter)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(palette.primary, alpha) }
        c.drawRect(cx - uw, y + size * 0.8f + (lines.size - 1) * lh + size * 0.14f, cx + uw, y + size * 0.8f + (lines.size - 1) * lh + size * 0.14f + size * 0.07f, p)
        c.restore()
    }
}
