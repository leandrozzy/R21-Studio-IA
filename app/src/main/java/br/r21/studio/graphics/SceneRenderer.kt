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
import kotlin.math.abs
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
    private val pieces: List<br.r21.studio.domain.Piece> = listOf(br.r21.studio.domain.Piece(clipStartUs, clipEndUs, 1f, 0, clipEndUs - clipStartUs)),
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
    private val clipDur = br.r21.studio.domain.Timeline.outDuration(pieces) / 1e6f
    private val modality = if (cfg.modality == Modality.PERSONALIZADO) preset.modality else cfg.modality

    private val ind = Indicators()
    private val plates = Plates()
    private val cards = Cards()
    private val bg = Backgrounds()
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textAlign = Paint.Align.CENTER }
    private val ts = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val clipPath = Path()
    private val eventsRel = cfg.events.map { br.r21.studio.domain.Timeline.outTimeOf(pieces, it.tUs) / 1e6f }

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

    /** Janela de exibição dos textos: entram em textStartSec e começam a sair textExitBeforeEndSec antes do fim. */
    private fun textWindow(): Pair<Float, Float> {
        val short = clipDur < cfg.textStartSec + cfg.textExitBeforeEndSec + 2f
        val start = if (short) clipDur * 0.25f else cfg.textStartSec
        val exit = if (short) clipDur - clipDur * 0.2f else clipDur - cfg.textExitBeforeEndSec
        return Pair(start, max(start + 1f, exit))
    }

    /** Compatível com a prévia (sem replay): saída = origem - início do corte. */
    fun draw(c: Canvas, W: Int, H: Int, tUs: Long): Boolean = draw(c, W, H, tUs, tUs - clipStartUs, 0)

    /**
     * Desenha o quadro de saída W x H. srcUs = tempo na origem (rastreamento/eventos); outUs = tempo no vídeo
     * exportado (textos/entradas/saídas); kind = tipo do trecho (normal/lenta/replay/congelado).
     */
    fun draw(c: Canvas, W: Int, H: Int, srcUs: Long, outUs: Long, kind: Int, doClip: Boolean = true, doGlobal: Boolean = true, markerRelUs: Long = outUs): Boolean {
        drew = false
        val tUs = srcUs
        val w = W.toFloat(); val h = H.toFloat()
        val u = min(w, h * 0.5625f)
        val tSec = outUs / 1e6f
        val tRel = outUs / 1e6f
        val markerRel = markerRelUs / 1e6f
        val region = plan.region(tUs)
        val portrait = w / h < 0.75f
        val safe = cfg.safeZones && portrait

        // 1) fundo gráfico nas faixas fora do vídeo
        if (doClip && plan.mode == Framing.FIT_GRAPHIC) {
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
        val (textStart, textExit) = textWindow()

        // 2) rastreamento: indicador (some quando o atleta sai do quadro) e pés (só em lances marcados)
        val st = if (tUs in clipStartUs..clipEndUs) track?.stateAt(tUs) else null
        if (doClip && st != null && marker != MarkerMode.OFF) {
            val lv = MarkerLogic.level(marker, markerRel, eventsRel, st.conf)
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
                // marcador de pés: apenas perto de um lance confirmado (ex.: chute), nunca o tempo todo
                val near = cfg.events.any { abs((it.tUs - srcUs) / 1e6f) <= 1.2f }
                val feetVisible = b.b < 0.99f && botY < h * 0.995f
                if (footStyle >= 0 && near && feetVisible && st.conf >= 0.55f) {
                    val rx = (bw * 0.7f).coerceIn(u * 0.04f, u * 0.2f)
                    ind.foot(c, footStyle, cx, botY - rx * 0.05f, rx, a * 0.95f, tSec, palette)
                }
            }
        }

        // 3) tarja do nome no rodapé: permanece do textStart até começar a sair (textExit)
        val pc = plateContent
        if (doGlobal && pc != null && cfg.plateMode != PlateMode.OFF && tRel >= textStart && tRel <= textExit + 0.6f) {
            val (pw0, ph) = plates.measure(u, pc, if (w / h < 0.75f) w * 0.90f else u * 0.90f)
            val enter = Ease.c((tRel - textStart) / 0.5f); val exit = Ease.c((tRel - textExit) / 0.5f)
            var pw = pw0
            var left = (w - pw) / 2f
            var top = h * 0.925f - ph   // rodapé de verdade (o usuário quer o nome embaixo)
            if (cfg.plateMode == PlateMode.NEAR && st != null) {
                pw = min(pw0, u * 0.66f)
                val bx = plan.toOutX(st.box.cx, region, w); val bbw = st.box.w / region.w * w
                left = if (bx < w / 2) bx + bbw * 0.7f else bx - bbw * 0.7f - pw
                left = left.coerceIn(w * 0.02f, w - pw - w * 0.02f)
                top = (plan.toOutY(st.box.t, region, h) + (plan.toOutY(st.box.b, region, h) - plan.toOutY(st.box.t, region, h)) * 0.25f).coerceIn(h * 0.1f, h * 0.85f - ph)
            }
            drew = true
            plates.draw(c, plateStyle, left, top, pw, ph, enter, exit, palette, pc)
        }

        // 4) texto superior: mesma janela da tarja, na parte de cima
        val top = cfg.texts.top.trim()
        if (doGlobal && top.isNotEmpty() && tRel >= textStart && tRel <= textExit + 0.6f) {
            topText(c, w, h, u, top, Ease.c((tRel - textStart) / 0.5f), Ease.c((tRel - textExit) / 0.5f), if (safe) h * 0.055f else h * 0.04f, false)
        }

        // 5) eventos confirmados (aparecem no instante do lance)
        if (doClip) for (e in cfg.events) {
            if (e.kind == "Personalizado" && e.text.isBlank()) continue
            val et = (srcUs - e.tUs + 200_000L) / 1e6f
            if (et in 0f..2.0f && kind != br.r21.studio.domain.PieceKind.REPLAY) {
                val txt = e.text.ifBlank { e.kind }.uppercase()
                topText(c, w, h, u * 0.9f, txt, Ease.c(et / 0.35f), Ease.c((et - 1.6f) / 0.4f), h * 0.28f, true)
            }
        }

        // 6) rótulo de replay / câmera lenta
        if (doClip && (kind == br.r21.studio.domain.PieceKind.REPLAY || kind == br.r21.studio.domain.PieceKind.SLOW)) {
            drew = true
            val lbl = if (kind == br.r21.studio.domain.PieceKind.REPLAY) "REPLAY" else "CÂMERA LENTA"
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.extra; textSize = u * 0.07f }
            val tw = p.measureText(lbl) + u * 0.06f
            val bgp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(palette.primary, 0.92f) }
            val x = w * 0.05f; val y = if (safe) h * 0.07f else h * 0.04f
            c.drawRoundRect(x, y, x + tw, y + u * 0.1f, u * 0.012f, u * 0.012f, bgp)
            p.color = android.graphics.Color.WHITE; c.drawText(lbl, x + u * 0.03f, y + u * 0.075f, p)
        }

        // 7) abertura / encerramento sobre o vídeo
        if (doGlobal && introOn && tRel in 0f..introSec) {
            drew = true
            cards.intro(c, introStyle, w, h, u, tRel / introSec, introSec, palette,
                CardContent(cfg.texts.name.ifBlank { "R21" }, cfg.texts.introLine, modality.label, mono, ""))
        }
        if (doGlobal && outroOn && tRel >= clipDur - outroSec && tRel <= clipDur + 0.05f) {
            drew = true
            cards.outro(c, outroStyle, w, h, u, ((tRel - (clipDur - outroSec)) / outroSec).coerceIn(0f, 1f), outroSec, palette,
                CardContent("", cfg.texts.social.ifBlank { cfg.texts.club }, "", mono, cfg.texts.outroLine.ifBlank { "ACOMPANHE A EVOLUÇÃO" }))
        }
        return drew
    }

    /** enter/exit: progresso 0..1 de entrada e saída (a saída é animada e remove o texto). */
    private fun topText(c: Canvas, w: Float, h: Float, u: Float, text: String, enter: Float, exit: Float, y: Float, accent: Boolean) {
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
        val e = Ease.outCubic(enter); val x = Ease.inCubic(exit)
        when (variant) {
            0 -> { val sc = 1f + 0.7f * (1f - Ease.outBack(enter)) + 0.3f * x; c.scale(sc, sc, cx, y) }
            1 -> { c.clipRect(cx - w * 0.5f * e * (1f - x), 0f, cx + w * 0.5f * e * (1f - x), h) }
            2 -> { c.translate(0f, (1f - e) * size * 0.8f - x * size * 0.8f) }
            else -> { c.translate((1f - e) * -w * 0.4f + x * w * 0.4f, 0f) }
        }
        for ((i, ln) in lines.withIndex()) {
            val by = y + size * 0.8f + i * lh
            ts.color = argb(0xFF000000.toInt(), alpha * 0.9f)
            c.drawText(ln, cx, by, ts)
            tp.setShadowLayer(size * 0.08f, 0f, size * 0.05f, argb(0xFF000000.toInt(), alpha * 0.6f))
            tp.color = argb(if (accent) (if (palette.primary == 0xFFFFFFFF.toInt()) 0xFFFFD24A.toInt() else palette.primary) else 0xFFFFFFFF.toInt(), alpha)
            c.drawText(ln, cx, by, tp)
            tp.clearShadowLayer()
        }
        val uw = lines.maxOf { tp.measureText(it) } * 0.5f * e * (1f - x)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(palette.primary, alpha) }
        val ly = y + size * 0.8f + (lines.size - 1) * lh + size * 0.14f
        c.drawRect(cx - uw, ly, cx + uw, ly + size * 0.07f, p)
        c.restore()
    }

    /** Rótulo de lance (apenas com confiança alta; nunca "gol"): entra rápido e sai, na parte superior. */
    fun drawLabel(c: Canvas, W: Int, H: Int, text: String, localSec: Float): Boolean {
        if (text.isBlank() || localSec !in 0f..2.2f) return false
        val w = W.toFloat(); val h = H.toFloat(); val u = min(w, h * 0.5625f)
        topText(c, w, h, u * 0.9f, text, Ease.c(localSec / 0.3f), Ease.c((localSec - 1.7f) / 0.4f), if (cfg.safeZones && w / h < 0.75f) h * 0.15f else h * 0.12f, true)
        return true
    }

    /** Transição esportiva entre cortes: faixa diagonal que varre a tela; o corte ocorre quando ela cobre o quadro (p = 0,5). */
    fun drawTransition(c: Canvas, W: Int, H: Int, p: Float): Boolean {
        if (p <= 0f || p >= 1f) return false
        val w = W.toFloat(); val h = H.toFloat()
        val bandW = w * 1.6f
        val x = -bandW + (w + bandW * 2f) * Ease.inOut(p) - bandW * 0.15f
        val pt = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        path.moveTo(x, h); path.lineTo(x + bandW, h); path.lineTo(x + bandW + h * 0.35f, 0f); path.lineTo(x + h * 0.35f, 0f); path.close()
        pt.color = argb(palette.secondary, 0.96f); c.drawPath(path, pt)
        val path2 = Path(); val sw = w * 0.07f
        path2.moveTo(x + bandW, h); path2.lineTo(x + bandW + sw, h); path2.lineTo(x + bandW + sw + h * 0.35f, 0f); path2.lineTo(x + bandW + h * 0.35f, 0f); path2.close()
        pt.color = palette.primary; c.drawPath(path2, pt)
        drew = true
        return true
    }
}
