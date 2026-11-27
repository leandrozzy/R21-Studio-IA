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
    val detEvery: Int = 1,           // detecção local a cada N quadros processados
    val lostEvery: Int = 3,          // varredura global enquanto perdido/procurando
    val holdFrames: Int = 4,         // quadros mantendo a previsão sem detecção antes de ocultar
    val acceptScore: Float = 0.50f,  // limiar de associação durante o rastreamento
    val acqScore: Float = 0.55f,     // limiar ao (re)encontrar o atleta
    val acqAppearance: Float = 0.50f,
    val acqTorso: Float = 0.48f,
    val trackTorso: Float = 0.30f,
    val margin: Float = 0.06f,
    val probationFromRef: Int = 3,   // confirmações consecutivas ao achar o atleta pelas referências
    val probation: Int = 2,
    val useBridge: Boolean = false,  // ponte NCC por quadro (lenta); desligada por padrão
    val bridgeFrames: Int = 10,
)

/**
 * Rastreador guiado por detector (rápido): em cada quadro processado, uma busca local do detector (YOLOX) em torno da posição
 * prevista (movimento próprio + câmera) associa a pessoa ao alvo por posição, tamanho e aparência do uniforme.
 * Sem NCC por quadro (era o gargalo); perdido => oculto e procura por varredura global com as referências (período de prova).
 */
class TargetTracker(private val det: PersonDetector, private val cfg: TrackConfig = TrackConfig()) : FrameTracker {
    private val pt = PlayerTracker(TrackerConfig(showThreshold = 0.5f))
    private val ptCuts = ArrayList<Long>()
    override val cutsUs: MutableList<Long> get() = if (cfg.useBridge) pt.cutsUs else ptCuts
    private var refs: List<Appearance> = emptyList()
    private var cx = 0f; private var cy = 0f; private var bw = 0f; private var bh = 0f
    private var vx = 0f; private var vy = 0f
    private var fw = 1; private var fh = 1
    private var idx = 0; private var lastDetIdx = 0
    private var lost = false; private var lostSince = 0
    private var prevSmall: GlobalMotion.Small? = null
    private var cutsSeen = 0
    private var probe: NBox? = null; private var probeCount = 0
    private var acquiring = false
    private var missed = 0
    var detectorCalls = 0; private set
    /** Diagnóstico do rastreio (mostrado ao usuário para ajustar com dados reais). */
    val stats = LinkedHashMap<String, Int>().apply { listOf("quadros", "detecções", "associados", "descartados por uniforme", "descartados por pontuação", "ambíguos", "perdas", "reencontros").forEach { put(it, 0) } }
    private fun inc(k: String) { stats[k] = (stats[k] ?: 0) + 1 }
    override val balls = ArrayList<br.r21.studio.auto.BallSample>()
    override val camera = ArrayList<br.r21.studio.auto.CamSample>()
    private var prevPts = -1L
    /** Outros jogadores (constant-velocity simples) para não deixá-los 'roubar' o alvo em multidão/uniforme igual. */
    private class Other(var cx: Float, var cy: Float, var w: Float, var h: Float, var vx: Float = 0f, var vy: Float = 0f, var age: Int = 1, var miss: Int = 0)
    private val others = ArrayList<Other>()
    private fun otherBox(o: Other, gx: Float, gy: Float) = floatArrayOf(o.cx + gx + o.vx - o.w / 2, o.cy + gy + o.vy - o.h / 2, o.cx + gx + o.vx + o.w / 2, o.cy + gy + o.vy + o.h / 2)
    private fun iouPx(a: FloatArray, b: FloatArray): Float { val iw = max(0f, min(a[2], b[2]) - max(a[0], b[0])); val ih = max(0f, min(a[3], b[3]) - max(a[1], b[1])); val i = iw * ih; val u = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i; return if (u <= 0f) 0f else i / u }

    private fun toPx(b: NBox) = floatArrayOf(b.l * fw, b.t * fh, b.r * fw, b.b * fh)
    private fun contains(b: NBox, x: Float, y: Float) = x in b.l..b.r && y in b.t..b.b

    /** Modo autônomo: nenhum alvo marcado; começa "perdido" e procura pelas referências do atleta. */
    fun startFromReferences(f: AFrame, references: List<Appearance>) {
        fw = f.w; fh = f.h; refs = references; lost = true; acquiring = true; lostSince = 0; idx = 0; lastDetIdx = -99
        prevSmall = GlobalMotion.shrink(f); prevPts = f.ptsUs
        bw = fw * 0.08f; bh = fh * 0.2f; cx = fw / 2f; cy = fh / 2f
    }

    override fun init(f: AFrame, box: NBox): TrackSample {
        fw = f.w; fh = f.h
        var b = box
        val dets = det.detectRoi(f, NBox(box.cx - box.w * 1.5f, box.cy - box.h * 1.2f, box.cx + box.w * 1.5f, box.cy + box.h * 1.2f).clamp())
        detectorCalls++
        val snap = dets.filter { it.box.iou(box) >= 0.25f || contains(it.box, box.cx, box.cy) }.maxByOrNull { it.box.iou(box) + 0.2f * it.score }
        if (snap != null) b = snap.box
        val p = toPx(b)
        cx = (p[0] + p[2]) / 2; cy = (p[1] + p[3]) / 2; bw = p[2] - p[0]; bh = p[3] - p[1]
        refs = listOf(Appearance.from(f, p[0], p[1], p[2], p[3]))
        if (cfg.useBridge) pt.init(f, b)
        prevSmall = GlobalMotion.shrink(f); prevPts = f.ptsUs
        vx = 0f; vy = 0f; lost = false; acquiring = false; lastDetIdx = idx; missed = 0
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
        if (cut) { cutsUs.add(f.ptsUs); lost = true; lostSince = idx; probe = null; probeCount = 0; vx = 0f; vy = 0f; lastDetIdx = -99 }

        var bridge: TrackSample? = null
        if (cfg.useBridge && !lost) { pt.shift(gdx, gdy); bridge = pt.step(f) }
        val priorX = cx + gdx + vx; val priorY = cy + gdy + vy

        val needDet = if (lost) (idx - lastDetIdx >= cfg.lostEvery) else (idx - lastDetIdx >= cfg.detEvery)
        var matched: Detection? = null; var score = 0f
        if (needDet) {
            lastDetIdx = idx
            val dets: List<Detection> = if (lost) det.detectFull(f) else {
                // janela de busca ampla (câmera em movimento + atleta rápido); mais ampla ainda logo após perder o atleta
                val grow = if (missed > 0) 1.6f else 1f
                val side = (max(bh * 3.4f, bw * 6f) * grow).coerceAtLeast(min(f.w, f.h) * 0.55f * grow).coerceAtMost(min(f.w, f.h).toFloat())
                det.detectRoi(f, NBox.fromCenter(priorX / f.w, priorY / f.h, side / f.w, side / f.h).clamp())
            }
            detectorCalls++; inc("detecções")
            for (bl in det.lastBalls()) { val bp = toPx(bl.box); if (hypot((bp[0] + bp[2]) / 2 - priorX, (bp[1] + bp[3]) / 2 - priorY) < bh * 3.5f) balls.add(br.r21.studio.auto.BallSample(f.ptsUs, bl.box, bl.score)) }
            val res = associate(f, dets, floatArrayOf(priorX, priorY), gdx, gdy)
            matched = res.first; score = res.second
        }

        if (matched != null) {
            val p = toPx(matched.box)
            val ncx = (p[0] + p[2]) / 2; val ncy = (p[1] + p[3]) / 2
            if (lost) {
                val pr = probe
                if (pr != null && (pr.iou(matched.box) > 0.1f || (abs(pr.cx - matched.box.cx) < 0.12f && abs(pr.cy - matched.box.cy) < 0.12f))) probeCount++ else probeCount = 1
                probe = matched.box
                if (probeCount >= (if (acquiring) cfg.probationFromRef else cfg.probation)) {
                    lost = false; acquiring = false; missed = 0; inc("reencontros")
                    cx = ncx; cy = ncy; bw = p[2] - p[0]; bh = p[3] - p[1]; vx = 0f; vy = 0f
                    refs = listOf(Appearance.from(f, p[0], p[1], p[2], p[3])).also { _ -> }
                    if (cfg.useBridge) pt.init(f, matched.box)
                    return TrackSample(f.ptsUs, matched.box, true, min(1f, 0.5f + 0.5f * score), Origin.REACQUIRED)
                }
                return hidden(f)
            }
            val dxs = ncx - priorX + vx; val dys = ncy - priorY + vy
            vx = (0.6f * vx + 0.4f * dxs).coerceIn(-bw * 1.5f, bw * 1.5f); vy = (0.6f * vy + 0.4f * dys).coerceIn(-bh * 0.8f, bh * 0.8f)
            cx = ncx; cy = ncy; bw = 0.5f * bw + 0.5f * (p[2] - p[0]); bh = 0.5f * bh + 0.5f * (p[3] - p[1])
            if (score > 0.8f) refs.firstOrNull()?.blend(Appearance.from(f, p[0], p[1], p[2], p[3]), 0.05f)
            missed = 0; inc("associados")
            return TrackSample(f.ptsUs, matched.box, true, min(1f, 0.5f + 0.5f * score), Origin.TRACKED)
        }

        if (lost) return hidden(f)
        // sem detecção associada neste quadro
        if (cfg.useBridge && bridge != null && bridge.visible && idx - lastDetIdx <= cfg.bridgeFrames) { cx = pt.centerX; cy = pt.centerY; return TrackSample(f.ptsUs, bridge.box, true, min(bridge.conf, 0.7f), Origin.TRACKED) }
        if (!needDet) {
            // quadro sem detecção programada: segue a previsão
            cx = priorX; cy = priorY
            return TrackSample(f.ptsUs, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh), true, 0.6f, Origin.TRACKED)
        }
        missed++
        if (missed <= cfg.holdFrames) { cx = priorX; cy = priorY; return TrackSample(f.ptsUs, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh), true, 0.45f, Origin.TRACKED) }
        lost = true; lostSince = idx; probe = null; probeCount = 0; lastDetIdx = -99; inc("perdas")
        return hidden(f)
    }

    private fun hidden(f: AFrame): TrackSample = TrackSample(f.ptsUs, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh), false, 0f, Origin.TRACKED)

    private fun associate(f: AFrame, dets: List<Detection>, prior: FloatArray, gdx: Float, gdy: Float): Pair<Detection?, Float> {
        if (refs.isEmpty() || dets.isEmpty()) { updateOthers(dets, null, gdx, gdy, f); return Pair(null, 0f) }
        class C(val d: Detection, val score: Float, val app: Float, val iouP: Float, val dist: Float)
        val sigma = max(bh * 0.6f, 24f)
        val pred = floatArrayOf(prior[0] - bw / 2, prior[1] - bh / 2, prior[0] + bw / 2, prior[1] + bh / 2)
        val list = ArrayList<C>()
        for (d in dets) {
            val p = toPx(d.box)
            val dcx = (p[0] + p[2]) / 2; val dcy = (p[1] + p[3]) / 2
            val h = p[3] - p[1]; val wd = p[2] - p[0]
            // só pessoas plausíveis: em pé (altura/largura 1,25–5), tamanho mínimo e confiança do detector
            if (h < max(8f, fh * 0.04f) || wd <= 1f || h / wd < 1.25f || h / wd > 5f || d.score < (if (lost) 0.45f else 0.33f)) { inc("descartados por forma/confiança"); continue }
            val cand = Appearance.from(f, p[0], p[1], p[2], p[3])
            val app = refs.maxOf { it.similarity(cand) }; val torso = refs.maxOf { it.torsoSim(cand) }
            val dist = sqrt((dcx - prior[0]) * (dcx - prior[0]) + (dcy - prior[1]) * (dcy - prior[1]))
            val iouP = iouPx(pred, p)
            val gate = if (lost) cfg.acqTorso else cfg.trackTorso
            if (torso < gate) { inc("descartados por uniforme"); continue }
            val sc: Float
            if (lost) {
                val sinceLost = idx - lostSince
                val pos = if (!acquiring && sinceLost < 60) exp(-(dist * dist) / (2 * (sigma * (3f + 0.3f * sinceLost)) * (sigma * (3f + 0.3f * sinceLost)))) else 0.5f
                val size = if (bh <= 1f || acquiring) 0.6f else min(h, bh) / max(h, bh)
                sc = if (!acquiring) 0.45f * app + 0.10f * size + 0.07f * d.score + 0.38f * pos else 0.70f * app + 0.10f * size + 0.10f * d.score + 0.10f * pos
            } else {
                // rastreio: CONTINUIDADE manda (quem ocupa a posição prevista); aparência confirma. Quem está longe da previsão não é o alvo.
                if (iouP < 0.12f && dist > bh * 0.75f) continue
                val size = min(h, bh) / max(h, bh)
                sc = 0.40f * min(1f, iouP / 0.55f) + 0.30f * app + 0.15f * exp(-(dist * dist) / (2 * sigma * sigma)) + 0.08f * size + 0.07f * d.score
            }
            list.add(C(d, sc, app, iouP, dist))
        }
        if (list.isEmpty()) { updateOthers(dets, null, gdx, gdy, f); return Pair(null, 0f) }
        list.sortByDescending { it.score }
        // quem já é explicado pela trilha contínua de OUTRO jogador (colega de camisa igual cruzando) não pode ser o alvo
        fun claimed(c: C): Boolean {
            val p = toPx(c.d.box)
            val iouO = others.filter { it.age >= 3 }.maxOfOrNull { iouPx(otherBox(it, gdx, gdy), p) } ?: 0f
            return iouO > 0.55f && (lost || iouO >= c.iouP - 0.1f)
        }
        val freeList = list.filter { !claimed(it) }
        if (freeList.isEmpty()) { updateOthers(dets, null, gdx, gdy, f); return Pair(null, list[0].score) }
        val best = freeList[0]
        if (best.score < (if (lost) cfg.acqScore else cfg.acceptScore)) { inc("descartados por pontuação"); updateOthers(dets, null, gdx, gdy, f); return Pair(null, best.score) }
        if (lost && best.app < cfg.acqAppearance) { inc("descartados por pontuação"); updateOthers(dets, null, gdx, gdy, f); return Pair(null, best.score) }
        val second = freeList.firstOrNull { it !== best && it.d.box.iou(best.d.box) < 0.4f }
        if (lost && second != null && best.score - second.score < cfg.margin && !(!acquiring && best.dist < bh * 1.6f && second.dist > bh * 3f)) { inc("ambíguos"); updateOthers(dets, null, gdx, gdy, f); return Pair(null, best.score) }
        updateOthers(dets, best.d, gdx, gdy, f)
        return Pair(best.d, best.score)
    }

    /** Atualiza as trilhas dos outros jogadores com as detecções que NÃO foram escolhidas como alvo. */
    private fun updateOthers(dets: List<Detection>, chosen: Detection?, gdx: Float, gdy: Float, f: AFrame) {
        val free = dets.filter { it !== chosen }.map { it to toPx(it.box) }.toMutableList()
        val used = HashSet<Other>()
        for (o in others) {
            val ob = otherBox(o, gdx, gdy)
            val m = free.maxByOrNull { iouPx(ob, it.second) }
            if (m != null && iouPx(ob, m.second) >= 0.25f) {
                val p = m.second; val ncx = (p[0] + p[2]) / 2; val ncy = (p[1] + p[3]) / 2
                o.vx = 0.6f * o.vx + 0.4f * (ncx - o.cx - gdx); o.vy = 0.6f * o.vy + 0.4f * (ncy - o.cy - gdy)
                o.cx = ncx; o.cy = ncy; o.w = p[2] - p[0]; o.h = p[3] - p[1]; o.age++; o.miss = 0; used.add(o); free.remove(m)
            } else { o.miss++; o.cx += gdx + o.vx; o.cy += gdy + o.vy }
        }
        others.removeAll { it.miss > 8 }
        for ((_, p) in free) if (others.size < 14) others.add(Other((p[0] + p[2]) / 2, (p[1] + p[3]) / 2, p[2] - p[0], p[3] - p[1]))
    }
}
