package br.r21.studio.auto

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class MusicEntry(val id: Long, val title: String, val analysis: MusicAnalysis)

data class DirectorSettings(
    val style: EditStyle = EditStyle.AUTOMATICO,
    val outputs: Set<OutKind> = setOf(OutKind.SHORT),
    val targetMinSec: Float = 0f, val targetMaxSec: Float = 59f,
    val musicEnabled: Boolean = true, val slowmoReplay: Boolean = true,
    val intro: String = "generated", val outro: String = "generated",
    val minScore: Float = 0.25f, val minAthleteConf: Float = 0.5f,
)

/**
 * Diretor de edição: escolhe gancho, sequência, variedade e clímax; evita cortes no meio da ação e repetições;
 * ajusta cortes às batidas da música quando o contexto permite; só inclui câmera lenta quando o FPS sustenta.
 * Nunca preenche duração com conteúdo inventado: se o material for insuficiente, o vídeo fica mais curto (ou não é criado).
 */
object Director {
    fun plan(moments: List<Moment>, videos: Map<Long, VideoMeta>, s: DirectorSettings, music: List<MusicEntry>, projectTitle: String): List<EditPlan> {
        val good = moments.filter { it.score >= s.minScore && it.athleteConf >= s.minAthleteConf }
        val out = ArrayList<EditPlan>()
        for (kind in s.outputs) {
            val pool: List<Moment>; var aspect = "9:16"; var maxSec = s.targetMaxSec; var title = projectTitle
            when (kind) {
                OutKind.SHORT -> {
                    // o tamanho depende da quantidade de lances: todos os bons momentos entram, em quantos Shorts (≤ 59 s) forem necessários
                    val chunks = chunk(good, s, min(s.targetMaxSec, 59f)).take(6)
                    chunks.forEachIndexed { i, c -> buildOne(kind, c, videos, s, music, if (chunks.size > 1) "$projectTitle · parte ${i + 1}" else projectTitle, "9:16", 59f)?.let { out.add(it) } }
                    continue
                }
                OutKind.INDIVIDUAL -> {
                    if (videos.size < 2) continue
                    for ((vid, _) in videos) { val p = good.filter { it.videoId == vid }; if (p.size >= 2) buildOne(OutKind.INDIVIDUAL, p, videos, s, music, "$projectTitle · vídeo $vid", "9:16", min(s.targetMaxSec, 45f))?.let { out.add(it) } }
                    continue
                }
                OutKind.HABILIDADE -> {
                    for (t in good.groupBy { it.type }.filter { it.value.size >= 3 && it.key != MomentType.NAO_CLASSIFICADA }) buildOne(kind, t.value, videos, s, music, "$projectTitle · ${t.key.label}", "9:16", 59f)?.let { out.add(it) }
                    continue
                }
                OutKind.MELHORES -> { pool = good; aspect = "16:9"; maxSec = max(s.targetMaxSec, 90f); title = "$projectTitle · melhores momentos" }
                OutKind.COMPLETO -> { pool = good.sortedWith(compareBy({ it.videoId }, { it.startUs })); aspect = "16:9"; maxSec = 600f; title = "$projectTitle · completo" }
            }
            buildOne(kind, pool, videos, s, music, title, aspect, maxSec)?.let { out.add(it) }
        }
        return out
    }

    private fun buildOne(kind: OutKind, pool: List<Moment>, videos: Map<Long, VideoMeta>, s: DirectorSettings, music: List<MusicEntry>, title: String, aspect: String, maxSec: Float): EditPlan? {
        if (pool.isEmpty()) return null
        val warnings = ArrayList<String>()
        val style = if (s.style == EditStyle.AUTOMATICO) autoStyle(pool) else s.style
        // 1) seleção com variedade e sem sobreposição
        val chosen = ArrayList<Moment>(); var total = 0f
        val sorted = if (kind == OutKind.COMPLETO) pool else pool.sortedByDescending { it.score }
        val needSelect = sorted.sumOf { segLen(it, style).toDouble() } > maxSec   // só filtra por variedade quando há excesso de material
        for (m in sorted) {
            val len = segLen(m, style)
            if (kind != OutKind.COMPLETO && total + len > maxSec) continue
            if (chosen.any { it.videoId == m.videoId && min(it.endUs, m.endUs) - max(it.startUs, m.startUs) > 0 }) continue
            if (needSelect && kind != OutKind.COMPLETO && chosen.count { it.type == m.type } >= max(2, chosen.size / 2 + 1) && m.type != MomentType.NAO_CLASSIFICADA && sorted.size > chosen.size + 2) continue
            chosen.add(m); total += len
        }
        if (chosen.isEmpty() || total < 2.5f) return null
        if (total < s.targetMinSec) warnings.add("O vídeo tem ${total.toInt()} s porque é o que há de lances do atleta; nada foi inventado para preencher.")
        // 2) ordem narrativa: gancho (melhor), progressão, clímax (~70%), encerramento
        val ordered: List<Moment> = if (kind == OutKind.COMPLETO) chosen else narrative(chosen)
        // 3) segmentos
        val segs = ArrayList<PlanSegment>()
        for (m in ordered) {
            val v = videos[m.videoId] ?: continue
            val (a, b) = bounds(m, v, style)
            val lbl = onScreenLabel(m)
            segs.add(PlanSegment(m.videoId, a, b, m.peakUs, 1f, m.type.name, m.typeConf, m.athleteConf, m.reason, lbl))
            val slowOk = s.slowmoReplay && style.slowmo && v.fps >= 50f && (m.type == MomentType.FINALIZACAO || m.type == MomentType.DRIBLE) && m.typeConf >= 0.55f && m.hasBall
            if (slowOk) {
                val pa = max(a, m.peakUs - 1_000_000); val pb = min(b, m.peakUs + 1_200_000)
                if (pb - pa > 1_000_000) segs.add(PlanSegment(m.videoId, pa, pb, m.peakUs, 0.5f, m.type.name, m.typeConf, m.athleteConf, "Replay em câmera lenta do pico (fonte ${v.fps.toInt()} fps).", "", true))
            }
        }
        // 4) música: escolha por energia e alinhamento do clímax
        var plan = EditPlan(1, kind, title, aspect, style.label, segs, null, s.intro, s.outro, warnings, "")
        var musicPlan: PlanMusic? = null
        if (s.musicEnabled && music.isNotEmpty()) {
            val dur = plan.durationUs / 1e6f
            val intensity = ordered.map { it.score }.average().toFloat()
            var bestScore = -1f; var bestEntry: MusicEntry? = null; var bestStart = 0f
            for (m in music) {
                val a = m.analysis
                if (a.durationSec < min(dur, 8f)) continue
                val climaxOut = climaxTime(segs, ordered.size)
                var st = (a.climaxSec - climaxOut).coerceIn(0f, max(0f, a.durationSec - dur))
                // início em uma batida
                st = a.nearestBeat(st).coerceIn(0f, max(0f, a.durationSec - dur))
                val e = a.meanEnergy(st, min(a.durationSec, st + dur))
                val fit = 1f - abs(e - (0.35f + 0.6f * intensity))
                val tempo = if (a.bpm in 90f..150f) 0.1f else 0f
                val sc = fit + tempo + 0.1f * a.bpmConfidence
                if (sc > bestScore) { bestScore = sc; bestEntry = m; bestStart = st }
            }
            bestEntry?.let { me ->
                musicPlan = PlanMusic(me.id, me.title, bestStart, me.analysis.bpm, "Energia média compatível com os lances (${"%.2f".format(me.analysis.meanEnergy(bestStart, bestStart + dur))}) e clímax alinhado ao ponto alto (BPM ${"%.0f".format(me.analysis.bpm)}, confiança ${"%.2f".format(me.analysis.bpmConfidence)}).")
                plan = plan.copy(music = musicPlan, segments = snapToBeats(plan.segments, videos, me.analysis, bestStart))
            }
        }
        val summary = "${plan.segments.count { !it.replayOfPeak }} cortes, ${(plan.durationUs / 1e6f).toInt()} s, estilo ${style.label}" + (musicPlan?.let { ", música '${it.title}'" } ?: ", sem música")
        return plan.copy(summary = summary)
    }

    /** Divide os momentos (do melhor para o pior) em grupos que cabem em maxSec. */
    private fun chunk(pool: List<Moment>, s: DirectorSettings, maxSec: Float): List<List<Moment>> {
        val style = if (s.style == EditStyle.AUTOMATICO) autoStyle(pool.ifEmpty { return emptyList() }) else s.style
        val out = ArrayList<MutableList<Moment>>(); var cur = ArrayList<Moment>(); var t = 0f
        for (m in pool.sortedByDescending { it.score }) {
            val len = segLen(m, style)
            if (t + len > maxSec && cur.isNotEmpty()) { out.add(cur); cur = ArrayList(); t = 0f }
            cur.add(m); t += len
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    private fun autoStyle(p: List<Moment>): EditStyle {
        val v = p.count { it.type == MomentType.VELOCIDADE || it.type == MomentType.DRIBLE }.toFloat() / p.size
        return if (v > 0.5f) EditStyle.DINAMICO else EditStyle.PROFISSIONAL
    }

    private fun segLen(m: Moment, style: EditStyle): Float = ((m.durUs / 1e6f)).coerceIn(style.minSeg, style.maxSeg)

    private fun narrative(c: List<Moment>): List<Moment> {
        if (c.size <= 2) return c.sortedByDescending { it.score }
        val byScore = c.sortedByDescending { it.score }
        val hook = byScore[0]; val climax = byScore[1]
        val rest = byScore.drop(2).sortedWith(compareBy({ it.videoId }, { it.startUs }))
        val k = ((rest.size) * 0.55f).toInt().coerceIn(0, rest.size)
        return listOf(hook) + rest.take(k) + listOf(climax) + rest.drop(k)
    }

    private fun climaxTime(segs: List<PlanSegment>, n: Int): Float {
        if (segs.size < 3) return segs.sumOf { it.outDurUs } / 1e6f * 0.6f
        var t = 0L; val idx = segs.indexOfFirst { !it.replayOfPeak }.let { 0 }
        val want = max(1, ((segs.count { !it.replayOfPeak }) * 0.6f).toInt())
        var seen = 0
        for (s in segs) { if (!s.replayOfPeak) { seen++; if (seen > want) break }; t += s.outDurUs }
        return t / 1e6f + idx
    }

    /** Limites do corte: contexto antes/depois, sem passar dos limites do vídeo, tamanho conforme o estilo. */
    private fun bounds(m: Moment, v: VideoMeta, style: EditStyle): Pair<Long, Long> {
        val len = (segLen(m, style) * 1e6f).toLong()
        var a = m.startUs; var b = m.endUs
        if (b - a > len) { // centra no pico mantendo mais contexto antes (preparação) que depois
            a = (m.peakUs - (len * 0.58f).toLong()).coerceAtLeast(m.startUs); b = (a + len).coerceAtMost(m.endUs); a = (b - len).coerceAtLeast(m.startUs)
        }
        return Pair(a.coerceAtLeast(0), b.coerceAtMost(v.durationUs))
    }

    /** Rótulo na tela só com confiança alta; nunca "gol"; sem rótulo é o padrão (neutro). */
    fun onScreenLabel(m: Moment): String = if (m.type.autoSuggest && m.type != MomentType.NAO_CLASSIFICADA && m.typeConf >= 0.7f) m.type.label.uppercase() else ""

    /** Move cada emenda para a batida mais próxima (±0,4 s) quando o contexto do corte permite. */
    fun snapToBeats(segs: List<PlanSegment>, videos: Map<Long, VideoMeta>, a: MusicAnalysis, musicStart: Float): List<PlanSegment> {
        val out = segs.toMutableList()
        var t = 0L
        for (i in 0 until out.size - 1) {
            val s = out[i]
            val endOut = (t + s.outDurUs) / 1e6f
            val beat = a.nearestBeat(endOut + musicStart) - musicStart
            val delta = (beat - endOut)
            if (abs(delta) in 0.02f..0.4f && !s.replayOfPeak) {
                val v = videos[s.videoId]
                val newEnd = s.endUs + (delta * 1e6f * s.speed).toLong()
                val ok = v != null && newEnd <= v.durationUs && newEnd >= s.peakUs + 600_000 && newEnd - s.startUs >= 1_500_000
                if (ok) out[i] = s.copy(endUs = newEnd)
            }
            t += out[i].outDurUs
        }
        return out
    }
}
