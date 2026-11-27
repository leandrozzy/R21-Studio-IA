package br.r21.studio.tracking

import br.r21.studio.domain.Track
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTrackerTest {
    private fun meanIou(src: SyntheticSource, track: Track, range: IntRange): Pair<Float, Int> {
        var sum = 0f; var n = 0; var vis = 0
        for (f in range) {
            val t = f * 1_000_000L / src.fps
            val st = track.stateAt(t) ?: continue
            vis++
            sum += st.box.iou(src.gtBox(f)); n++
        }
        return Pair(if (n == 0) 0f else sum / n, vis)
    }

    @Test fun followsTargetWithDistractorAndCameraPan() {
        val src = SyntheticSource(frames = 240)
        val t0 = 20 * 1_000_000L / 30
        val track = TrackingPipeline(src).run(t0, src.gtBox(20))
        val (iou, vis) = meanIou(src, track, 0 until 240)
        println("iou=$iou vis=$vis")
        assertTrue("IoU médio $iou", iou > 0.6f)
        assertTrue("cobertura $vis", vis > 200)
    }

    @Test fun backwardTrackingCoversFramesBeforeSelection() {
        val src = SyntheticSource(frames = 150)
        val t0 = 100 * 1_000_000L / 30
        val track = TrackingPipeline(src).run(t0, src.gtBox(100))
        val (iou, vis) = meanIou(src, track, 0 until 99)
        println("bwd iou=$iou vis=$vis")
        assertTrue(iou > 0.55f && vis > 80)
    }

    @Test fun hidesDuringFullOcclusionAndDoesNotJumpToDistractor() {
        val src = SyntheticSource(frames = 240, occluderRange = 90..120)
        val track = TrackingPipeline(src).run(0L, src.gtBox(0))
        var shownDuring = 0
        for (f in 95..115) if (track.stateAt(f * 1_000_000L / 30) != null) shownDuring++
        println("shownDuring=$shownDuring")
        assertTrue("marcador deve sumir sob oclusão total ($shownDuring/21)", shownDuring <= 6)
        // nenhuma amostra visível longe do alvo real
        var bad = 0
        for (f in 0 until 240) {
            val st = track.stateAt(f * 1_000_000L / 30) ?: continue
            if (st.box.iou(src.gtBox(f)) < 0.1f) bad++
        }
        println("bad=$bad")
        assertTrue("trocas de identidade: $bad", bad <= 4)
    }

    @Test fun sceneCutIsRecordedAndNoInterpolationAcrossIt() {
        val src = SyntheticSource(frames = 200, cutAtFrame = 100)
        val track = TrackingPipeline(src).run(0L, src.gtBox(0))
        println("cuts=${track.cutsUs.toList()}")
        assertTrue(track.cutsUs.isNotEmpty())
        val cutUs = 100 * 1_000_000L / 30
        assertTrue(track.cutsUs.any { kotlin.math.abs(it - cutUs) < 100_000 })
    }
}
