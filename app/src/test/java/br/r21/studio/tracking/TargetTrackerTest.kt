package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Track
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detector "oráculo" para testar a lógica de associação/identidade (o YOLOX real é validado à parte). */
class OracleDetector(private val src: SyntheticSource) : PersonDetector {
    override val name = "oracle"
    private fun frameOf(f: AFrame) = Math.round(f.ptsUs * src.fps / 1_000_000.0).toInt().coerceIn(0, src.frames - 1)
    private fun jitter(b: NBox, f: Int, i: Int): NBox {
        val j = ((f * 7 + i * 13) % 5 - 2) * 0.002f
        return NBox(b.l + j, b.t + j, b.r + j, b.b - j)
    }
    override fun detectFull(f: AFrame): List<Detection> = src.personBoxes(frameOf(f)).mapIndexed { i, b -> Detection(jitter(b, frameOf(f), i), 0.85f) }
    override fun detectRoi(f: AFrame, roi: NBox): List<Detection> = detectFull(f).filter { it.box.iou(roi) > 0f || (it.box.cx in roi.l..roi.r && it.box.cy in roi.t..roi.b) }
}

class TargetTrackerTest {
    private fun run(src: SyntheticSource, t0Frame: Int = 5): Track =
        TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }.run(t0Frame * 1_000_000L / src.fps, src.gtBox(t0Frame))

    private fun stats(src: SyntheticSource, tr: Track, r: IntRange): Triple<Int, Int, Float> {
        var vis = 0; var bad = 0; var iouSum = 0f; var n = 0
        for (f in r) {
            val st = tr.stateAt(f * 1_000_000L / src.fps) ?: continue
            vis++
            val iou = st.box.iou(src.gtBox(f)); iouSum += iou; n++
            if (iou < 0.1f) bad++
        }
        return Triple(vis, bad, if (n == 0) 0f else iouSum / n)
    }

    @Test fun followsTargetPreciselyAmongSimilarPeople() {
        val src = SyntheticSource(frames = 240)
        val (vis, bad, iou) = stats(src, run(src), 0 until 240)
        println("A vis=$vis bad=$bad iou=$iou")
        assertTrue("IoU $iou", iou > 0.75f); assertTrue("cobertura $vis", vis > 225); assertTrue("trocas $bad", bad == 0)
    }

    @Test fun hidesUnderOcclusionAndComesBackOnReentry() {
        val src = SyntheticSource(frames = 260, occluderRange = 90..120)
        val tr = run(src)
        var during = 0; for (f in 95..118) if (tr.stateAt(f * 1_000_000L / 30) != null) during++
        val (_, bad, _) = stats(src, tr, 0 until 260)
        val after = stats(src, tr, 135..259)
        println("B during=$during bad=$bad after=$after")
        assertTrue("some sob oclusão ($during)", during <= 4); assertTrue("sem troca de identidade ($bad)", bad <= 2)
        assertTrue("volta após oclusão (${after.first})", after.first > 100)
    }

    @Test fun disappearsWhenLeavesFrameAndReturnsAfterwards() {
        val src = SyntheticSource(frames = 300, absent = 80..150)
        val tr = run(src)
        var during = 0; for (f in 85..148) if (tr.stateAt(f * 1_000_000L / 30) != null) during++
        val (_, bad, _) = stats(src, tr, 0 until 300)
        val after = stats(src, tr, 165..200)
        println("C during=$during bad=$bad after=$after")
        assertTrue("nenhuma marcação enquanto ausente ($during)", during == 0)
        assertTrue("não migra para outra pessoa ($bad)", bad <= 2)
        assertTrue("reaparece ao voltar (${after.first})", after.first > 25 && after.third > 0.6f)
    }

    @Test fun reacquiresCorrectPersonAfterSceneCut() {
        val src = SyntheticSource(frames = 240, cutAtFrame = 100)
        val tr = run(src)
        val (_, bad, _) = stats(src, tr, 0 until 240)
        val after = stats(src, tr, 125..170)
        println("D bad=$bad after=$after cuts=${tr.cutsUs.toList()}")
        assertTrue(tr.cutsUs.isNotEmpty()); assertTrue("trocas $bad", bad <= 2); assertTrue("reencontra (${after.first})", after.first > 35 && after.third > 0.6f)
    }

    @Test fun recordsCameraMotionInForwardTimeForBothPasses() {
        val src = SyntheticSource(frames = 120, panPerFrame = 2.0f)
        val pipe = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }
        pipe.run(60 * 1_000_000L / 30, src.gtBox(60))
        val cam = pipe.camera.sortedBy { it.ptsUs }
        println("camera n=${cam.size} mean dx=${cam.map { it.dx }.average()} esperado=${-2.0 / 320}")
        assertTrue(cam.size > 100)
        val mean = cam.map { it.dx }.average().toFloat()
        assertTrue("o conteúdo anda para a esquerda (dx<0) em ambos os passes: $mean", mean < -0.003f && mean > -0.011f)
        assertTrue("passe para trás cobre antes do instante inicial", cam.first().ptsUs < 60 * 1_000_000L / 30 - 500_000)
        assertTrue(cam.count { it.dx > 0 } < cam.size / 10)
    }

    private fun refFrom(src: SyntheticSource, frame: Int): Appearance {
        var out: Appearance? = null
        src.frames(frame * 1_000_000L / src.fps, frame * 1_000_000L / src.fps) { f -> val b = src.gtBox(frame); out = Appearance.from(f, b.l * f.w, b.t * f.h, b.r * f.w, b.b * f.h); false }
        return out!!
    }

    @Test fun findsTheAthleteFromReferencesWithoutAnyManualSelection() {
        val src = SyntheticSource(frames = 240)
        val ref = refFrom(src, 10)   // referência: uniforme vermelho (o outro jogador é azul)
        val pipe = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }
        val tr = pipe.runFromReferences(listOf(ref))
        val (vis, bad, iou) = stats(src, tr, 0 until 240)
        println("REF vis=$vis bad=$bad iou=$iou")
        assertTrue("cobertura $vis", vis > 215); assertTrue("trocas $bad", bad <= 1); assertTrue("IoU $iou", iou > 0.75f)
    }

    @Test fun neverLocksOnAnotherPlayerWhenTheReferenceIsNotPresent() {
        val src = SyntheticSource(frames = 150, absent = 0..149)   // o alvo (vermelho) nunca aparece; só o azul
        val ref = refFrom(SyntheticSource(frames = 20), 5)
        val tr = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }.runFromReferences(listOf(ref))
        println("REF-ausente visível=${tr.visibleFraction}")
        assertTrue("não pode marcar outra pessoa (${tr.visibleFraction})", tr.visibleFraction < 0.02f)
    }

    @Test fun strideEveryThirdFrameStillTracksPrecisely() {
        val src = SyntheticSource(frames = 240)
        val strided = object : FrameSource by src {
            override val effectiveFrameUs get() = src.info.frameUs * 3
            override fun frames(startUs: Long, endUs: Long, block: (AFrame) -> Boolean) { var i = 0; src.frames(startUs, endUs) { f -> if (i++ % 3 == 0) block(f) else true } }
        }
        val tr = TrackingPipeline(strided, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }.runFromReferences(listOf(refFrom(src, 10)))
        val (vis, bad, iou) = stats(src, tr, 5 until 240)
        println("STRIDE3 vis=$vis bad=$bad iou=$iou")
        assertTrue(vis > 215 && bad <= 1 && iou > 0.75f)
    }

    @Test fun doesNotJumpToATeammateWithTheSameJerseyWhenTheTargetIsBrieflyMissed() {
        // colega de camisa IGUAL cruza o caminho do alvo e o detector falha no alvo por 8 quadros: a marcação não pode migrar
        val src = SyntheticSource(frames = 200, distractorJersey = intArrayOf(230, 30, 30), absent = 95..103)
        val tr = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }.run(5 * 1_000_000L / 30, src.gtBox(5))
        val (_, bad, _) = stats(src, tr, 0 until 200)
        println("MATE bad=$bad")
        assertTrue("migrou para o colega em $bad quadros", bad <= 2)
        val after = stats(src, tr, 130..190)
        assertTrue("volta ao alvo certo (${after.first})", after.first > 40 && after.third > 0.6f)
    }

    @Test fun oneSeedPerCutCoversBothClipsPrecisely() {
        val src = SyntheticSource(frames = 200, cutAtFrame = 100)
        val seeds = listOf(Pair(5 * 1_000_000L / 30, src.gtBox(5)), Pair(110 * 1_000_000L / 30, src.gtBox(110)))
        val tr = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(OracleDetector(src)) }.runSeeds(seeds)
        val (vis, bad, iou) = stats(src, tr, 0 until 200)
        println("SEEDS vis=$vis bad=$bad iou=$iou")
        assertTrue("cobertura $vis", vis > 185); assertTrue("trocas $bad", bad <= 2); assertTrue("IoU $iou", iou > 0.8f)
    }
}
