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
}
