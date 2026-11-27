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
    val detEvery: Int = 3,           // detecção periódica local (em quadros processados)
    val reacqEvery: Int = 4,         // varredura global enquanto perdido
    val bridgeFrames: Int = 10,      // quanto tempo o NCC pode "ponte" sem confirmação do detector
    val acceptScore: Float = 0.52f,  // limiar de associação durante o rastreamento
    val reacqScore: Float = 0.66f,   // limiar estrito ao reencontrar
    val reacqAppearance: Float = 0.62f,
    val margin: Float = 0.06f,       // margem mínima sobre o segundo candidato distinto
)

/**
 * Rastreador guiado por detector: a marcação só é exibida quando uma pessoa detectada é associada ao alvo
 * por posição prevista (com compensação do movimento da câmera), tamanho e aparência do uniforme.
 * Entre detecções, usa correspondência NCC apenas como ponte curta. Perdido => oculto; reaquisição estrita
 * com período de prova (2 confirmações) e recusa de casos ambíguos (outro atleta com uniforme parecido).
 */
class TargetTracker(private val det: PersonDetector, private val cfg: TrackConfig = TrackConfig()) : FrameTracker {
    private val pt = PlayerTracker(TrackerConfig(showThreshold = 0.5f))
    override val cutsUs: MutableList<Long> get() = pt.cutsUs
    private var ref: Appearance? = null
    private var cx = 0f; private var cy = 0f; private var bw = 0f; private var bh = 0f
    private var vx = 0f; private var vy = 0f
    private var fw = 1; private var fh = 1
    private var idx = 0; private var lastDetIdx = 0
    private var lost = false; private var lostSince = 0
    private var prevSmall: GlobalMotion.Small? = null
    private var cutsSeen = 0
    private var probe: NBox? = null; private var probeCount = 0
    private var hiddenRun = 0
    var detectorCalls = 0; private set
    override val balls = ArrayList<br.r21.studio.auto.BallSample>()
    override val camera = ArrayList<br.r21.studio.auto.CamSample>()
    private var prevPts = -1L

    private fun toPx(b: NBox) = floatArrayOf(b.l * fw, b.t * fh, b.r * fw, b.b * fh)

    override fun init(f: AFrame, box: NBox): TrackSample {
        fw = f.w; fh = f.h
        // encaixa na pessoa detectada (caixa justa) quando houver
        var b = box
        val dets = det.detectRoi(f, NBox(box.cx - box.w * 1.5f, box.cy - box.h * 1.2f, box.cx + box.w * 1.5f, box.cy + box.h * 1.2f).clamp())
        detectorCalls++
        val snap = dets.filter { it.box.iou(box) >= 0.25f || contains(it.box, box.cx, box.cy) }.maxByOrNull { it.box.iou(box) + 0.2f * it.score }
        if (snap != null) b = snap.box
        val p = toPx(b)
        cx = (p[0] + p[2]) / 2; cy = (p[1] + p[3]) / 2; bw = p[2] - p[0]; bh = p[3] - p[1]
        ref = Appearance.from(f, p[0], p[1], p[2], p[3])
        pt.init(f, b)
        prevSmall = GlobalMotion.shrink(f); prevPts = f.ptsUs
        vx = 0f; vy = 0f; lost = false; lastDetIdx = idx; cutsSeen = pt.cutsUs.size
        return TrackSample(f.ptsUs, b, true, 1f, Origin.USER)
    }

    private fun contains(b: NBox, x: Float, y: Float) = x in b.l..b.r && y in b.t..b.b

    override fun step(f: AFrame): TrackSample {
        idx++
        val small = GlobalMotion.shrink(f)
        val k = f.w.toFloat() / small.w
        var gdx = 0f; var gdy = 0f
        val ps = prevSmall
        if (ps != null && ps.w == small.w && ps.h == small.h) {
            val cur = NBox((cx - bw / 2) / fw, (cy - bh / 2) / fh, (cx + bw / 2) / fw, (cy + bh / 2) / fh)
            val g = GlobalMotion.estimate(ps, small, if (lost) null else cur)
            gdx = g.first * k; gdy = g.second * k
        }
        prevSmall = small
        if (ps != null) {
            val backward = prevPts >= 0 && f.ptsUs < prevPts
            // forma "para frente no tempo": amostra no instante anterior com o deslocamento do conteúdo anterior->posterior
            camera.add(br.r21.studio.auto.CamSample(if (backward) f.ptsUs else prevPts, (if (backward) -gdx else gdx) / f.w, (if (backward) -gdy else gdy) / f.h))
        }
        prevPts = f.ptsUs

        // ponte NCC (só enquanto não perdido); sempre executa para detectar cortes de cena
        if (!lost) pt.shift(gdx, gdy)
        val bridge = pt.step(f)
        val cut = pt.cutsUs.size > cutsSeen
        cutsSeen = pt.cutsUs.size
        if (cut) { lost = true; lostSince = idx; probe = null; probeCount = 0; vx = 0f; vy = 0f }

        val bridgeOk = !lost && !pt.isLost && bridge.visible
        val sinceDet = idx - lastDetIdx
        val needDet = if (lost) (idx - lastDetIdx >= (if (idx - lostSince > 90) cfg.reacqEvery * 3 else cfg.reacqEvery) || cut)
        else (sinceDet >= cfg.detEvery || !bridgeOk)

        var matched: Detection? = null
        var appScore = 0f
        var score = 0f
        if (needDet) {
            lastDetIdxTry = idx
            val prior: FloatArray = if (bridgeOk) floatArrayOf(pt.centerX, pt.centerY) else floatArrayOf(cx + vx + gdx, cy + vy + gdy)
            val dets: List<Detection> = if (lost) det.detectFull(f) else {
                val rw = max(bw * 3.2f, f.w * 0.30f) / f.w; val rh = max(bh * 1.8f, f.h * 0.22f) / f.h
                det.detectRoi(f, NBox.fromCenter(prior[0] / f.w, prior[1] / f.h, rw, rh).clamp())
            }
            detectorCalls++
            for (bl in det.lastBalls()) { val bp = toPx(bl.box); if (hypot((bp[0] + bp[2]) / 2 - prior[0], (bp[1] + bp[3]) / 2 - prior[1]) < bh * 3.5f) balls.add(br.r21.studio.auto.BallSample(f.ptsUs, bl.box, bl.score)) }
            val res = associate(f, dets, prior)
            matched = res.first; score = res.second; appScore = res.third
        }

        if (matched != null) {
            val p = toPx(matched.box)
            val ncx = (p[0] + p[2]) / 2; val ncy = (p[1] + p[3]) / 2
            if (lost) {
                // período de prova: 2 confirmações próximas
                val pr = probe
                if (pr != null && pr.iou(matched.box) > 0.1f || (pr != null && abs(pr.cx - matched.box.cx) < 0.12f && abs(pr.cy - matched.box.cy) < 0.12f)) probeCount++ else probeCount = 1
                probe = matched.box
                if (probeCount >= 2) {
                    lost = false; hiddenRun = 0
                    setFrom(f, p, ncx, ncy, true)
                    lastDetIdx = idx
                    return TrackSample(f.ptsUs, matched.box, true, min(1f, 0.5f + 0.5f * score), Origin.REACQUIRED)
                }
                return hidden(f)
            }
            val dxs = ncx - (cx + gdx); val dys = ncy - (cy + gdy)
            vx = (0.6f * vx + 0.4f * dxs).coerceIn(-bw * 1.5f, bw * 1.5f); vy = (0.6f * vy + 0.4f * dys).coerceIn(-bh * 0.8f, bh * 0.8f)
            setFrom(f, p, ncx, ncy, score > 0.8f)
            lastDetIdx = idx; hiddenRun = 0
            return TrackSample(f.ptsUs, matched.box, true, min(1f, 0.5f + 0.5f * score), Origin.TRACKED)
        }

        if (lost) return hidden(f)
        // sem detecção associada: ponte NCC curta
        if (bridgeOk && idx - lastDetIdx <= cfg.bridgeFrames) {
            cx = pt.centerX; cy = pt.centerY
            return TrackSample(f.ptsUs, bridge.box, true, min(bridge.conf, 0.75f), Origin.TRACKED)
        }
        // perdeu a confirmação do detector => oculta e passa a procurar
        lost = true; lostSince = idx; probe = null; probeCount = 0
        return hidden(f)
    }

    private var lastDetIdxTry = 0

    private fun hidden(f: AFrame): TrackSample {
        hiddenRun++
        val b = NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh)
        return TrackSample(f.ptsUs, b, false, 0f, Origin.TRACKED)
    }

    private fun setFrom(f: AFrame, p: FloatArray, ncx: Float, ncy: Float, updateAppearance: Boolean) {
        val nw = p[2] - p[0]; val nh = p[3] - p[1]
        cx = ncx; cy = ncy
        bw = 0.5f * bw + 0.5f * nw; bh = 0.5f * bh + 0.5f * nh
        if (lost) { bw = nw; bh = nh }
        pt.init(f, NBox.fromCenter(cx / fw, cy / fh, bw / fw, bh / fh))
        if (updateAppearance) ref?.blend(Appearance.from(f, p[0], p[1], p[2], p[3]), 0.05f)
    }

    /** Associa detecções ao alvo. Retorna (melhor, pontuação, aparência) ou null se ambíguo/fraco. */
    private fun associate(f: AFrame, dets: List<Detection>, prior: FloatArray): Triple<Detection?, Float, Float> {
        val r = ref ?: return Triple(null, 0f, 0f)
        if (dets.isEmpty()) return Triple(null, 0f, 0f)
        class C(val d: Detection, val score: Float, val app: Float)
        val sigma = max(bh * 0.9f, 28f)
        val list = ArrayList<C>()
        for (d in dets) {
            val p = toPx(d.box)
            val dcx = (p[0] + p[2]) / 2; val dcy = (p[1] + p[3]) / 2
            val h = p[3] - p[1]
            if (h < 8f) continue
            val cand = Appearance.from(f, p[0], p[1], p[2], p[3])
            val app = cand.similarity(r)
            if (cand.torsoSim(r) < (if (lost) 0.55f else 0.40f)) continue // outro uniforme: nunca associa
            val dist = sqrt((dcx - prior[0]) * (dcx - prior[0]) + (dcy - prior[1]) * (dcy - prior[1]))
            val pos = if (lost) 0.5f else exp(-(dist * dist) / (2 * sigma * sigma))
            val size = min(h, bh) / max(h, bh)
            val sc = (if (lost) 0.80f * app + 0.10f * size + 0.10f * d.score else 0.50f * app + 0.32f * pos + 0.10f * size + 0.08f * d.score)
            list.add(C(d, sc, app))
        }
        if (list.isEmpty()) return Triple(null, 0f, 0f)
        list.sortByDescending { it.score }
        val best = list[0]
        val thr = if (lost) cfg.reacqScore else cfg.acceptScore
        if (best.score < thr) return Triple(null, best.score, best.app)
        if (lost && best.app < cfg.reacqAppearance) return Triple(null, best.score, best.app)
        // ambiguidade: outro candidato distinto (IoU baixo) quase tão bom
        val second = list.drop(1).firstOrNull { it.d.box.iou(best.d.box) < 0.4f }
        if (second != null && best.score - second.score < cfg.margin && (lost || second.app > best.app - 0.05f)) return Triple(null, best.score, best.app)
        return Triple(best.d, best.score, best.app)
    }

    @Suppress("unused") private fun u() = abs(0)
}
