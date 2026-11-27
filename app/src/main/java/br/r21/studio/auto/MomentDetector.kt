package br.r21.studio.auto

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Track
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class CamSample(val ptsUs: Long, val dx: Float, val dy: Float)          // deslocamento global do conteúdo entre amostras (normalizado pela largura/altura)
data class BallSample(val ptsUs: Long, val box: NBox, val conf: Float)
data class QSample(val ptsUs: Long, val sharp: Float, val bright: Float)      // 0..1

/** Sinais extraídos de um vídeo pelo analisador (ou sintéticos nos testes). */
class VideoSignals(
    val videoId: Long, val durationUs: Long, val aspect: Float, val track: Track,
    val camera: List<CamSample> = emptyList(), val ball: List<BallSample> = emptyList(), val quality: List<QSample> = emptyList(),
)

data class DetectorConfig(val windowSec: Float = 0.25f, val preSec: Float = 2.0f, val postSec: Float = 2.5f, val minSepSec: Float = 3.0f, val minScore: Float = 0.12f, val minAthleteConf: Float = 0.5f)

/**
 * Detecta e ranqueia momentos do atleta a partir do tracking + movimento global + bola (quando detectada) + qualidade.
 * Classificação deliberadamente conservadora: só Velocidade/Condução/Drible/Finalização "prováveis" ou ação não classificada.
 */
object MomentDetector {
    private class W(val t: Long, var vis: Float = 0f, var conf: Float = 0f, var speed: Float = 0f, var heading: Float = Float.NaN, var ballNear: Float = 0f, var ballKick: Float = 0f, var ballAway: Float = 0f, var cx: Float = 0f, var cy: Float = 0f, var h: Float = 0.1f)

    fun detect(sig: VideoSignals, cfg: DetectorConfig = DetectorConfig()): List<Moment> {
        val step = (cfg.windowSec * 1e6f).toLong()
        val n = (sig.durationUs / step).toInt() + 1
        // posição de mundo = posição na tela - deslocamento acumulado da câmera
        val cum = cumulativeShift(sig, step, n)
        val ws = ArrayList<W>(n)
        for (i in 0 until n) {
            val t = i * step
            val st = sig.track.stateAt(t)
            val w = W(t)
            if (st != null && st.alpha > 0.5f && st.conf >= cfg.minAthleteConf) {
                w.vis = 1f; w.conf = st.conf; w.h = st.box.h.coerceAtLeast(0.03f)
                w.cx = st.box.cx - cum[i].first; w.cy = st.box.cy - cum[i].second
            }
            ws.add(w)
        }
        // velocidade (alturas corporais por segundo) suavizada em 0,75 s
        for (i in 1 until n - 1) {
            val a = ws[i - 1]; val b = ws[i + 1]
            if (a.vis > 0 && b.vis > 0 && ws[i].vis > 0) {
                val dx = (b.cx - a.cx) * sig.aspect; val dy = (b.cy - a.cy)
                val dt = (b.t - a.t) / 1e6f
                ws[i].speed = hypot(dx, dy) / dt / ws[i].h
                if (ws[i].speed > 0.15f) ws[i].heading = atan2(dy, dx)
            }
        }
        // bola: proximidade ao atleta e aceleração
        val ballByW = HashMap<Int, BallSample>()
        for (b in sig.ball) if (b.conf >= 0.3f) ballByW[(b.ptsUs / step).toInt()] = b
        var prevBall: Pair<Float, Float>? = null; var prevBallT = 0L; var prevNear = false
        for (i in 0 until n) {
            val b = ballByW[i] ?: continue
            val w = ws[i]
            if (w.vis == 0f) continue
            val d = hypot((b.box.cx - sig.track.stateAt(w.t)!!.box.cx) * sig.aspect, b.box.cy - sig.track.stateAt(w.t)!!.box.cy) / w.h
            if (d < 1.3f) w.ballNear = 1f
            val pb = prevBall
            if (pb != null && (w.t - prevBallT) in 1..(2 * step)) {
                val bs = hypot((b.box.cx - pb.first) * sig.aspect, b.box.cy - pb.second) / ((w.t - prevBallT) / 1e6f) / w.h
                if (bs > 5f && (w.ballNear > 0f || prevNear)) w.ballKick = 1f
                if (bs > 5f && d > 2.5f) w.ballAway = 1f
            }
            prevNear = w.ballNear > 0f
            prevBall = Pair(b.box.cx, b.box.cy); prevBallT = w.t
        }
        // série de atividade
        val act = FloatArray(n)
        for (i in 0 until n) {
            val w = ws[i]; if (w.vis == 0f) continue
            val sp = (w.speed / 2.5f).coerceIn(0f, 1f)
            val dirChg = directionChange(ws, i)
            act[i] = 0.45f * sp + 0.2f * w.ballNear + 0.1f * dirChg + 0.35f * max(w.ballKick, w.ballAway)
        }
        // lances = trechos contínuos de presença (lacunas ≤ 1,5 s), aparados do que é parado no começo/fim e com margem de contexto
        val gapMax = (1.5f / (step / 1e6f)).toInt()
        val cuts = sig.track.cutsUs
        val moments = ArrayList<Moment>()
        var i = 0
        while (i < n) {
            if (ws[i].vis == 0f) { i++; continue }
            var j = i; var gap = 0
            while (j + 1 < n && (ws[j + 1].vis > 0f || gap < gapMax)) { if (ws[j + 1].vis > 0f) gap = 0 else gap++; j++ }
            while (j > i && ws[j].vis == 0f) j--
            val runS = ws[i].t; val runE = ws[j].t
            if (runE - runS >= 2_500_000L) {
                var peakIdx = i; for (k in i..j) if (act[k] > act[peakIdx]) peakIdx = k
                val peakAct = act[peakIdx]
                if (peakAct >= 0.08f) {
                    val thr = max(0.08f, 0.22f * peakAct)
                    var first = i; while (first < j && act[first] < thr) first++
                    var last = j; while (last > first && act[last] < thr) last--
                    var s0 = max(runS, ws[first].t - (cfg.preSec * 1e6f).toLong()); var e0 = min(runE, ws[last].t + (cfg.postSec * 1e6f).toLong())
                    cuts.filter { it in s0..ws[peakIdx].t }.maxOrNull()?.let { s0 = it }
                    cuts.filter { it in ws[peakIdx].t..e0 }.minOrNull()?.let { e0 = it }
                    // lances muito longos são divididos no vale de atividade mais próximo do meio
                    val parts = splitLong(ws, act, step, s0, e0, 40_000_000L)
                    for ((ps, pe) in parts) buildMoment(sig, ws, act, step, ps, pe)?.let { moments.add(it) }
                }
            }
            i = j + 1
        }
        if (moments.isEmpty()) moments.addAll(presenceMoments(sig, ws, act, step))
        return moments.sortedByDescending { it.score }
    }

    private fun splitLong(ws: List<W>, act: FloatArray, step: Long, s: Long, e: Long, maxLen: Long): List<Pair<Long, Long>> {
        if (e - s <= maxLen) return listOf(Pair(s, e))
        val mid = (s + e) / 2
        var best = (mid / step).toInt(); var bv = Float.MAX_VALUE
        for (k in ((mid - maxLen / 4) / step).toInt()..((mid + maxLen / 4) / step).toInt()) if (k in act.indices && act[k] < bv) { bv = act[k]; best = k }
        val cut = best * step
        return splitLong(ws, act, step, s, cut, maxLen) + splitLong(ws, act, step, cut, e, maxLen)
    }

    private fun buildMoment(sig: VideoSignals, ws: List<W>, act: FloatArray, step: Long, s: Long, e: Long): Moment? {
        if (e - s < 2_000_000L) return null
        val n = ws.size
        val i0 = (s / step).toInt().coerceIn(0, n - 1); val i1 = (e / step).toInt().coerceIn(i0, n - 1)
        var vis = 0f; var cf = 0f; var cnt = 0; var ball = 0f; var kick = 0f; var away = 0f; var dirs = 0f; var spMax = 0f; var spMean = 0f; var near = 0f; val sps = ArrayList<Float>()
        var peakIdx = i0
        for (k in i0..i1) { val w = ws[k]; cnt++; vis += w.vis; cf += w.conf; ball = max(ball, w.ballNear); kick = max(kick, w.ballKick); away = max(away, w.ballAway); dirs += directionChange(ws, k); spMax = max(spMax, w.speed); spMean += w.speed; near += w.ballNear; if (w.vis > 0) sps.add(w.speed); if (act[k] > act[peakIdx]) peakIdx = k }
        val presence = vis / cnt
        if (presence < 0.6f) return null
        spMean /= cnt
        sps.sort(); val p75 = if (sps.isEmpty()) 0f else sps[(sps.size * 0.75f).toInt().coerceAtMost(sps.size - 1)]
        val (type, tconf, why) = classify(spMax, spMean, p75, near / cnt, dirs, kick, away, ball > 0f)
        val q = quality(sig, s, e)
        val typeBonus = if (type == MomentType.NAO_CLASSIFICADA) 0f else 0.5f * tconf
        val score = (0.30f * presence + 0.30f * act[peakIdx] + 0.15f * ball + 0.15f * q + 0.10f * typeBonus - 0.15f * (1f - presence)).coerceIn(0f, 1f)
        return Moment(sig.videoId, s, e, ws[peakIdx].t, type, tconf, cf / max(1f, vis), q, score, why, ball > 0f)
    }

    /**
     * Quando nenhum pico de atividade passa do limiar (ex.: criança em ritmo calmo), usa os trechos em que o atleta está em cena
     * como candidatos "ação em destaque" (sem rótulo de tipo): o app não inventa tipo de lance, mas aproveita o material.
     */
    private fun presenceMoments(sig: VideoSignals, ws: List<W>, act: FloatArray, step: Long): List<Moment> {
        val out = ArrayList<Moment>()
        var i = 0
        while (i < ws.size) {
            if (ws[i].vis == 0f) { i++; continue }
            var j = i; var gap = 0
            while (j + 1 < ws.size && (ws[j + 1].vis > 0f || gap < (1.2f / (step / 1e6f)).toInt())) { if (ws[j + 1].vis > 0f) gap = 0 else gap++; j++ }
            while (j > i && ws[j].vis == 0f) j--
            val s = ws[i].t; val e = ws[j].t
            if (e - s >= 2_500_000L) {
                var best = i; for (k in i..j) if (act[k] > act[best]) best = k
                val peak = ws[best].t
                val a = max(s, peak - 2_000_000L); val b = min(e, a + 6_000_000L)
                var vis = 0; var conf = 0f; var n = 0
                for (k in (a / step).toInt()..(b / step).toInt().coerceAtMost(ws.size - 1)) { n++; if (ws[k].vis > 0f) { vis++; conf += ws[k].conf } }
                val q = quality(sig, a, b)
                val pres = vis.toFloat() / max(1, n)
                if (pres >= 0.7f) out.add(Moment(sig.videoId, a, b, peak, MomentType.NAO_CLASSIFICADA, 0.3f, conf / max(1, vis), q, (0.5f * pres + 0.3f * q + 0.2f * act[best]).coerceIn(0f, 1f), "Atleta em cena; sem evidência suficiente para classificar o lance.", false))
            }
            i = j + 1
        }
        return out
    }

    private fun cumulativeShift(sig: VideoSignals, step: Long, n: Int): Array<Pair<Float, Float>> {
        val out = Array(n) { Pair(0f, 0f) }
        if (sig.camera.isEmpty()) return out
        var cx = 0f; var cy = 0f; var j = 0
        val cams = sig.camera.sortedBy { it.ptsUs }
        for (i in 0 until n) {
            val t = i * step
            while (j < cams.size && cams[j].ptsUs <= t) { cx += cams[j].dx; cy += cams[j].dy; j++ }
            out[i] = Pair(cx, cy)
        }
        return out
    }

    private fun directionChange(ws: List<W>, i: Int): Float {
        val a = ws.getOrNull(i - 2)?.heading ?: return 0f; val b = ws.getOrNull(i + 2)?.heading ?: return 0f
        if (a.isNaN() || b.isNaN()) return 0f
        var d = abs(b - a); if (d > Math.PI) d = (2 * Math.PI - d).toFloat()
        return (d / 1.6f).coerceIn(0f, 1f)
    }

    private fun quality(sig: VideoSignals, s: Long, e: Long): Float {
        val q = sig.quality.filter { it.ptsUs in s..e }
        val sharp = if (q.isEmpty()) 0.6f else q.map { it.sharp }.average().toFloat()
        val cam = sig.camera.filter { it.ptsUs in s..e }
        val shake = if (cam.size < 3) 0f else { val m = cam.map { it.dx }.average().toFloat(); sqrt(cam.map { (it.dx - m) * (it.dx - m) }.average().toFloat()) }
        return (sharp - (shake * 8f).coerceIn(0f, 0.4f)).coerceIn(0f, 1f)
    }

    /** Conservadora: retorna (tipo, confiança do tipo, motivo). */
    private fun classify(spMax: Float, spMean: Float, p75: Float, nearFrac: Float, dirs: Float, kick: Float, away: Float, hasBall: Boolean): Triple<MomentType, Float, String> {
        if (hasBall && kick > 0f && away > 0f) return Triple(MomentType.FINALIZACAO, 0.62f, "A bola acelerou rapidamente para longe do atleta logo após o contato (evidência de chute; não confirma gol).")
        if (hasBall && nearFrac > 0.5f && dirs >= 2f && spMean > 0.3f) return Triple(MomentType.DRIBLE, 0.6f, "Bola junto ao atleta com mudanças bruscas de direção.")
        if (hasBall && nearFrac > 0.5f && spMean > 0.4f) return Triple(MomentType.CONDUCAO, 0.62f, "Bola próxima ao atleta durante deslocamento contínuo.")
        if (p75 > 1.3f && spMax > 1.8f) return Triple(MomentType.VELOCIDADE, (0.5f + (p75 - 1.3f) / 3f).coerceAtMost(0.9f), "Deslocamento rápido sustentado (alturas corporais/s elevadas).")
        return Triple(MomentType.NAO_CLASSIFICADA, 0.3f, "Atividade do atleta acima da média; tipo de lance não determinado.")
    }
}
