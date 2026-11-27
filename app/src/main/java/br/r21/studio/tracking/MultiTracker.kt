package br.r21.studio.tracking

import kotlin.math.max
import kotlin.math.min

/** Trilha de um jogador (caixa em px do quadro de análise), com velocidade própria (px/quadro analisado). */
class MTrack(val id: Int, var cx: Float, var cy: Float, var w: Float, var h: Float) {
    var vx = 0f; var vy = 0f
    var hits = 1; var miss = 0; var score = 0f
    var lastDet: Detection? = null
    val confirmed get() = hits >= 2
    fun box(gx: Float = 0f, gy: Float = 0f) = floatArrayOf(cx + gx + vx - w / 2, cy + gy + vy - h / 2, cx + gx + vx + w / 2, cy + gy + vy + h / 2)
}

/**
 * Rastreio de todos os jogadores no estilo ByteTrack (MIT; reimplementado em Kotlin): predição com velocidade e compensação do movimento da
 * câmera; associação em duas etapas por IoU (detecções de alta confiança, depois as de baixa com as trilhas restantes); trilhas novas só são
 * "confirmadas" após 2 acertos; trilhas somem após `maxMiss` quadros sem detecção. Cada jogador mantém o mesmo id ao longo do corte.
 */
class MultiTracker(private val highThr: Float = 0.45f, private val lowThr: Float = 0.2f, private val maxMiss: Int = 25, private val maxTracks: Int = 40) {
    private var nextId = 1
    val tracks = ArrayList<MTrack>()

    class Match(val track: MTrack, val det: Detection, val isNew: Boolean)

    fun reset() { tracks.clear() }

    private fun iou(a: FloatArray, b: FloatArray): Float {
        val iw = max(0f, min(a[2], b[2]) - max(a[0], b[0])); val ih = max(0f, min(a[3], b[3]) - max(a[1], b[1]))
        val i = iw * ih; val u = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i
        return if (u <= 0f) 0f else i / u
    }

    /** Sem detecções neste quadro: só avança as trilhas (câmera + velocidade). */
    fun predictOnly(gx: Float, gy: Float) {
        for (t in tracks) { t.cx += gx + t.vx; t.cy += gy + t.vy; t.miss++ }
        tracks.removeAll { it.miss > maxMiss }
    }

    /** dets em coordenadas normalizadas; fw/fh = tamanho do quadro. Retorna as detecções associadas a trilhas (existentes ou novas). */
    fun update(dets: List<Detection>, fw: Int, fh: Int, gx: Float, gy: Float): List<Match> {
        val px = dets.map { floatArrayOf(it.box.l * fw, it.box.t * fh, it.box.r * fw, it.box.b * fh) }
        val high = dets.indices.filter { dets[it].score >= highThr }
        val low = dets.indices.filter { dets[it].score in lowThr..highThr }
        val out = ArrayList<Match>()
        val usedDet = HashSet<Int>(); val matchedTracks = HashSet<MTrack>()
        val preds = tracks.associateWith { it.box(gx, gy) }

        fun greedy(trackList: List<MTrack>, detIdx: List<Int>, minIou: Float) {
            val pairs = ArrayList<Triple<Float, MTrack, Int>>()
            for (t in trackList) for (d in detIdx) { val v = iou(preds[t]!!, px[d]); if (v >= minIou) pairs.add(Triple(v, t, d)) }
            pairs.sortByDescending { it.first }
            for ((_, t, d) in pairs) {
                if (t in matchedTracks || d in usedDet) continue
                matchedTracks.add(t); usedDet.add(d)
                val p = px[d]; val ncx = (p[0] + p[2]) / 2; val ncy = (p[1] + p[3]) / 2
                t.vx = 0.6f * t.vx + 0.4f * (ncx - t.cx - gx); t.vy = 0.6f * t.vy + 0.4f * (ncy - t.cy - gy)
                t.cx = ncx; t.cy = ncy; t.w = p[2] - p[0]; t.h = p[3] - p[1]; t.hits++; t.miss = 0; t.score = dets[d].score; t.lastDet = dets[d]
                out.add(Match(t, dets[d], false))
            }
        }
        greedy(tracks.toList(), high, 0.25f)
        greedy(tracks.filter { it !in matchedTracks }, low, 0.5f)           // 2ª etapa do ByteTrack
        // trilhas sem detecção: seguem a previsão
        for (t in tracks) if (t !in matchedTracks) { t.cx += gx + t.vx; t.cy += gy + t.vy; t.miss++ }
        // detecções fortes não associadas viram novas trilhas
        for (d in high) if (d !in usedDet && tracks.size < maxTracks) {
            val p = px[d]
            val nt = MTrack(nextId++, (p[0] + p[2]) / 2, (p[1] + p[3]) / 2, p[2] - p[0], p[3] - p[1]); nt.score = dets[d].score; nt.lastDet = dets[d]
            tracks.add(nt); out.add(Match(nt, dets[d], true))
        }
        tracks.removeAll { it.miss > maxMiss }
        return out
    }
}
