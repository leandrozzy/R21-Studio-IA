package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Origin
import br.r21.studio.domain.TrackSample
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class TrackConfig(
    val detEvery: Int = 1,
    val lostEvery: Int = 3,
    val holdFrames: Int = 4,
    val acceptScore: Float = 0.50f,
    val acqScore: Float = 0.55f,
    val acqAppearance: Float = 0.50f,
    val acqTorso: Float = 0.48f,
    val trackTorso: Float = 0.20f,    // durante o rastreio a identidade é a TRILHA; só rompe se o uniforme for radicalmente outro
    val margin: Float = 0.06f,
    val probationFromRef: Int = 3,
    val probation: Int = 2,
    val embWeight: Float = 0.5f,      // peso da galeria de embeddings (quando há)
    val useBridge: Boolean = false,   // reservado (ponte NCC legada)
    val bridgeFrames: Int = 10,
)

/** Embeddings de aparência do corpo (ex.: OSNet, MIT). Opcional; sem ele o rastreador usa só a cor do uniforme. */
interface Embedder { fun embed(f: AFrame, boxPx: FloatArray): FloatArray? }

/**
 * Rastreador do atleta sobre um rastreio de TODOS os jogadores (MultiTracker, estilo ByteTrack): o alvo é uma trilha (id), então outro jogador,
 * mesmo de camisa igual, não "rouba" o alvo; se a trilha do alvo some, o app oculta e só reencontra por aparência com período de prova de N
 * confirmações na MESMA trilha. Compensação de movimento da câmera, filtros de forma/confiança e (opcional) galeria de embeddings.
 */
class TargetTracker(private val det: PersonDetector, private val cfg: TrackConfig = TrackConfig(), private val embedder: Embedder? = null, initialGallery: List<FloatArray> = emptyList()) : FrameTracker {
    private val mt = MultiTracker()
    private val ptCuts = ArrayList<Long>()
    override val cutsUs: MutableList<Long> get() = ptCuts
    private var refs: List<Appearance> = emptyList()
    private val gallery = ArrayList<FloatArray>(initialGallery)
    private var targetId = -1
    private var lastTargetId = -1   // última trilha do alvo: se ela reaparece, é o mesmo jogador (continuidade)
    private var cx = 0f; private var cy = 0f; private var bw = 0f; private var bh = 0f
    private var vx = 0f; private var vy = 0f
    private var fw = 1; private var fh = 1
    private var idx = 0; private var lastDetIdx = 0
    private var lost = false; private var lostSince = 0
    private var prevSmall: GlobalMotion.Small? = null
    private var probeId = -1; private var probeCount = 0
    private var acquiring = false
    private var missed = 0
    private var embCount = 0
    var detectorCalls = 0; private set
    override val balls = ArrayList<br.r21.studio.auto.BallSample>()
    override val camera = ArrayList<br.r21.studio.auto.CamSample>()
    private var prevPts = -1L
    val stats = LinkedHashMap<String, Int>().apply { listOf("quadros", "detecções", "associados", "descartados por uniforme", "descartados por forma/confiança", "descartados por pontuação", "ambíguos", "perdas", "reencontros", "trocas evitadas").forEach { put(it, 0) } }
    private fun inc(k: String) { stats[k] = (stats[k] ?: 0) + 1 }
    /** Embeddings aprendidos neste corte (para alimentar a galeria personalizada). */
    val learnedGallery: List<FloatArray> get() = gallery

    private fun toPx(b: NBox) = floatArrayOf(b.l * fw, b.t * fh, b.r * fw, b.b * fh)
    private fun plausible(d: Detection, lostMode: Boolean): Boolean {
        val p = toPx(d.box); val h = p[3] - p[1]; val wd = p[2] - p[0]
        val ok = !(h < max(8f, fh * 0.04f) || wd <= 1f || h / wd < 1.25f || h / wd > 5f || d.score < (if (lostMode) 0.45f else 0.33f))
        if (!ok) inc("descartados por forma/confiança")
        return ok
    }

    fun startFromReferences(f: AFrame, references: List<Appearance>) {
        fw = f.w; fh = f.h; refs = references; lost = true; acquiring = true; lostSince = 0; idx = 0; lastDetIdx = -99; targetId = -1; lastTargetId = -1
        prevSmall = GlobalMotion.shrink(f); prevPts = f.ptsUs; mt.reset()
        bw = fw * 0.08f; bh = fh * 0.2f; cx = fw / 2f; cy = fh / 2f
    }

    override fun init(f: AFrame, box: NBox): TrackSample {
        fw = f.w; fh = f.h
        val dets = det.detectRoi(f, NBox(box.cx - box.w * 3f, box.cy - box.h * 2f, box.cx + box.w * 3f, box.cy + box.h * 2f).clamp())
        detectorCalls++
        val snap = dets.filter { it.box.iou(box) >= 0.25f || (box.cx in it.box.l..it.box.r && box.cy in it.box.t..it.box.b) }.maxByOrNull { it.box.iou(box) + 0.2f * it.score }
        val b = snap?.box ?: box
        val p = toPx(b)
        cx = (p[0] + p[2]) / 2; cy = (p[1] + p[3]) / 2; bw = p[2] - p[0]; bh = p[3] - p[1]
        refs = listOf(Appearance.from(f, p[0], p[1], p[2], p[3]))
        embedder?.embed(f, p)?.let { gallery.add(it) }
        mt.reset()
        val valid = dets.filter { plausible(it, false) }
        val ms = mt.update(valid, fw, fh, 0f, 0f)
        val tm = ms.maxByOrNull { it.det.box.iou(b) }
        targetId = if (tm != null && tm.det.box.iou(b) >= 0.4f) tm.track.id else { val nt = MTrack(9999, cx, cy, bw, bh); mt.tracks.add(nt); 9999 }
        prevSmall = GlobalMotion.shrink(f); prevPts = f.ptsUs
        vx = 0f; vy = 0f; lost = false; acquiring = false; lastDetIdx = idx; missed = 0; probeId = -1
        return TrackSample(f.ptsUs, b, true, 1f, Origin.USER)
    }

    override fun step(f: AFrame): TrackSample {
        idx++; inc("quadros")
        val small = GlobalMotion.shrink(f)
        val k = f.w.toFloat() / small.w
        var gdx = 0f; var gdy = 0f
        val ps = prevSmall
        var cut = false
        if (ps != null && ps.w == small.w && ps.h == small.h) {
            cut = GlobalMotion.isCut(ps, small)
            if (!cut) {
                val cur = NBox((cx - bw / 2) / fw, (cy - bh / 2) / fh, (cx + bw / 2) / fw, (cy + bh / 2) / fh)
                val g = GlobalMotion.estimate(ps, small, if (lost) null else cur)
                gdx = g.first * k; gdy = g.second * k
            }
        }
        prevSmall = small
        if (ps != null) {
            val backward = prevPts >= 0 && f.ptsUs < prevPts
            camera.add(br.r21.studio.auto.CamSample(if (backward) f.ptsUs else prevPts, (if (backward) -gdx else gdx) / f.w, (if (backward) -gdy else gdy) / f.h))
        }
        prevPts = f.ptsUs
        if (cut) { cutsUs.add(f.ptsUs); mt.reset(); lost = true; lostSince = idx; probeId = -1; probeCount = 0; vx = 0f; vy = 0f; lastDetIdx = -99; targetId = -1 }

        // previsão do alvo (para a janela de busca)
        val tt0 = mt.tracks.firstOrNull { it.id == targetId }
        val priorX = (tt0?.let { it.cx + it.vx } ?: (cx + vx)) + gdx; val priorY = (tt0?.let { it.cy + it.vy } ?: (cy + vy)) + gdy

        val needDet = if (lost) (idx - lastDetIdx >= cfg.lostEvery) else (idx - lastDetIdx >= cfg.detEvery)
        var matches: List<MultiTracker.Match> = emptyList()
        if (needDet) {
            lastDetIdx = idx
            val dets: List<Detection> = if (lost) det.detectFull(f) else {
                val grow = if (missed > 0) 1.6f else 1f
                val side = (max(bh * 3.6f, bw * 6.5f) * grow).coerceAtLeast(min(f.w, f.h) * 0.6f * grow).coerceAtMost(min(f.w, f.h).toFloat())
                det.detectRoi(f, NBox.fromCenter(priorX / f.w, priorY / f.h, side / f.w, side / f.h).clamp())
            }
            detectorCalls++; inc("detecções")
            for (bl in det.lastBalls()) { val bp = toPx(bl.box); if (hypot((bp[0] + bp[2]) / 2 - priorX, (bp[1] + bp[3]) / 2 - priorY) < bh * 3.5f) balls.add(br.r21.studio.auto.BallSample(f.ptsUs, bl.box, bl.score)) }
            matches = mt.update(dets.filter { plausible(it, lost) }, fw, fh, gdx, gdy)
        } else mt.predictOnly(gdx, gdy)

        if (!lost) {
            val tt = mt.tracks.firstOrNull { it.id == targetId }
            if (tt == null) { return loseTarget(f) }
            val m = matches.firstOrNull { it.track === tt }
            if (m != null) {
                val p = toPx(m.det.box)
                val cand = Appearance.from(f, p[0], p[1], p[2], p[3])
                val torso = refs.maxOfOrNull { it.torsoSim(cand) } ?: 1f
                if (torso < cfg.trackTorso) { inc("descartados por uniforme"); inc("trocas evitadas"); missed++; return holdOrLose(f, tt) }
                cx = tt.cx; cy = tt.cy; bw = tt.w; bh = tt.h; vx = tt.vx; vy = tt.vy; missed = 0; inc("associados")
                if (m.det.score > 0.6f && torso > 0.5f) { refs.firstOrNull()?.blend(cand, 0.04f); learnEmbedding(f, p) }
                return TrackSample(f.ptsUs, m.det.box, true, min(1f, 0.55f + 0.45f * m.det.score), Origin.TRACKED)
            }
            if (!needDet) { cx = tt.cx; cy = tt.cy; return TrackSample(f.ptsUs, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh), true, 0.6f, Origin.TRACKED) }
            missed++
            return holdOrLose(f, tt)
        }

        // ---- perdido/procurando: escolhe uma trilha por identidade (aparência), com período de prova NA MESMA trilha ----
        if (!needDet) return hidden(f)
        class C(val m: MultiTracker.Match, val score: Float, val app: Float, val dist: Float)
        val sigma = max(bh * 0.6f, 24f)
        val list = ArrayList<C>()
        for (m in matches) {
            val isLast = m.track.id == lastTargetId && !acquiring
            // jogador que já vinha sendo acompanhado ANTES de perdermos o alvo (e não é a trilha do alvo) é outro jogador
            if (!isLast && !acquiring && m.track.hits - (idx - lostSince) >= 3) { inc("trocas evitadas"); continue }
            val p = toPx(m.det.box)
            val cand = Appearance.from(f, p[0], p[1], p[2], p[3])
            var app = refs.maxOfOrNull { it.similarity(cand) } ?: 0f
            val torso = refs.maxOfOrNull { it.torsoSim(cand) } ?: 0f
            if (torso < cfg.acqTorso) { inc("descartados por uniforme"); continue }
            if (embedder != null && gallery.isNotEmpty()) embedder.embed(f, p)?.let { e -> val c = gallery.maxOf { dot(it, e) }; app += cfg.embWeight * (c - 0.65f) }
            val dist = hypot((p[0] + p[2]) / 2 - priorX, (p[1] + p[3]) / 2 - priorY)
            val sinceLost = idx - lostSince
            val pos = if (!acquiring && sinceLost < 60) exp(-(dist * dist) / (2 * (sigma * (3f + 0.3f * sinceLost)) * (sigma * (3f + 0.3f * sinceLost)))) else 0.5f
            var sc = if (!acquiring) 0.45f * app + 0.10f * 0.6f + 0.07f * m.det.score + 0.38f * pos else 0.70f * app + 0.06f + 0.10f * m.det.score + 0.10f * pos
            if (isLast) sc += 0.25f
            list.add(C(m, sc, app, dist))
        }
        list.sortByDescending { it.score }
        val best = list.firstOrNull()
        if (best == null || best.score < cfg.acqScore || best.app < cfg.acqAppearance) { if (best != null) inc("descartados por pontuação"); probeId = -1; probeCount = 0; return hidden(f) }
        val second = list.firstOrNull { it !== best && it.m.track.id != best.m.track.id }
        if (second != null && best.score - second.score < cfg.margin && !(!acquiring && best.dist < bh * 1.6f && second.dist > bh * 3f)) { inc("ambíguos"); probeId = -1; probeCount = 0; return hidden(f) }
        if (best.m.track.id == probeId) probeCount++ else { probeId = best.m.track.id; probeCount = 1 }
        val needed = if (acquiring) cfg.probationFromRef else if (best.m.track.id == lastTargetId) 1 else cfg.probation
        if (probeCount >= needed) {
            lost = false; acquiring = false; missed = 0; targetId = best.m.track.id; inc("reencontros")
            val t = best.m.track; cx = t.cx; cy = t.cy; bw = t.w; bh = t.h; vx = t.vx; vy = t.vy
            val p = toPx(best.m.det.box); refs = listOf(Appearance.from(f, p[0], p[1], p[2], p[3])); learnEmbedding(f, p)
            return TrackSample(f.ptsUs, best.m.det.box, true, min(1f, 0.5f + 0.5f * best.score), Origin.REACQUIRED)
        }
        return hidden(f)
    }

    private fun holdOrLose(f: AFrame, tt: MTrack): TrackSample {
        if (missed <= cfg.holdFrames) { cx = tt.cx; cy = tt.cy; return TrackSample(f.ptsUs, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh), true, 0.45f, Origin.TRACKED) }
        return loseTarget(f)
    }

    private fun loseTarget(f: AFrame): TrackSample {
        if (targetId > 0) lastTargetId = targetId
        lost = true; lostSince = idx; probeId = -1; probeCount = 0; lastDetIdx = -99; targetId = -1; inc("perdas")
        return hidden(f)
    }

    private fun hidden(f: AFrame): TrackSample = TrackSample(f.ptsUs, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh), false, 0f, Origin.TRACKED)

    private fun learnEmbedding(f: AFrame, p: FloatArray) {
        val e = embedder ?: return
        if (embCount++ % 6 != 0 || gallery.size >= 24) return
        e.embed(f, p)?.let { v -> if (gallery.none { dot(it, v) > 0.97f }) gallery.add(v) }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
    @Suppress("unused") private fun u() = abs(0f) + sqrt(0f)
}
