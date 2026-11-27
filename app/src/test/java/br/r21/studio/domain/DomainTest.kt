package br.r21.studio.domain

import br.r21.studio.text.PublishInput
import br.r21.studio.text.PublishText
import br.r21.studio.tracking.TrackSmoother
import br.r21.studio.tracking.TrackStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DomainTest {
    private val info = VideoInfo(1920, 1080, 0, 10_000_000, 30f, true, "video/avc", 0)
    private fun trackAt(cx: Float, cy: Float) = Track(
        (0..300).map { TrackSample(it * 33_333L, NBox.fromCenter(cx, cy, 0.05f, 0.2f), true, 0.9f, Origin.TRACKED) }, LongArray(0), br.r21.studio.tracking.TRACKER_ENGINE_VERSION, 33_333L)

    @Test fun fitRegionMapsSourceCornersInsideOutput() {
        val plan = FramingPlan(info, Framing.FIT_BARS, 9f / 16f, null)
        val r = plan.region(0)
        // 16:9 em 9:16: região mais alta que a fonte; vídeo ocupa faixa central
        assertEquals(1f, r.w, 1e-4f); assertTrue(r.h > 1f)
        val top = plan.toOutY(0f, r, 1920f); val bot = plan.toOutY(1f, r, 1920f)
        assertEquals(1080f * 9 / 16 * 1920f / 1080f * 0f + 607.5f, bot - top, 2f) // 1080x607.5
        assertEquals(960f, (top + bot) / 2, 1f)
        assertEquals(0f, plan.toOutX(0f, r, 1080f), 1e-2f); assertEquals(1080f, plan.toOutX(1f, r, 1080f), 1e-2f)
    }

    @Test fun cropCenterKeepsAspectOfOutput() {
        val plan = FramingPlan(info, Framing.CROP_CENTER, 9f / 16f, null)
        val r = plan.region(0)
        val pxAspect = (r.w * info.width) / (r.h * info.height)
        assertEquals(9f / 16f, pxAspect, 1e-3f); assertEquals(1f, r.h, 1e-4f)
    }

    @Test fun followCropStaysInsideSourceAndTracksAthlete() {
        val plan = FramingPlan(info, Framing.FOLLOW, 9f / 16f, trackAt(0.8f, 0.5f), 1.25f)
        val r = plan.region(5_000_000)
        assertTrue(r.left >= -1e-4f && r.left + r.w <= 1f + 1e-4f)
        assertTrue("segue o atleta", r.cx > 0.7f)
        val screenX = plan.toOutX(0.8f, r, 1080f)
        assertTrue(screenX in 0f..1080f)
    }

    @Test fun trackNeverInterpolatesAcrossHiddenGapOrCut() {
        val s = listOf(
            TrackSample(0, NBox(0.1f, 0.1f, 0.2f, 0.4f), true, 0.9f, 1), TrackSample(33_333, NBox(0.1f, 0.1f, 0.2f, 0.4f), true, 0.9f, 1),
            TrackSample(1_000_000, NBox(0.7f, 0.1f, 0.8f, 0.4f), true, 0.9f, 1),
        )
        val t = Track(s, longArrayOf(500_000), 1, 33_333)
        assertNull("sem estado no meio de um buraco com corte", t.stateAt(500_000))
        assertNotNull(t.stateAt(10_000))
    }

    @Test fun smootherReducesJitterAndFadesInAndOut() {
        val raw = (0..60).map { i -> TrackSample(i * 33_333L, NBox.fromCenter(0.5f + (if (i % 2 == 0) 0.01f else -0.01f), 0.5f, 0.1f, 0.3f), true, 0.9f, Origin.TRACKED) }
        val sm = TrackSmoother.smooth(raw, LongArray(0), 33_333)
        val mid = sm.samples[30]; assertTrue(kotlin.math.abs(mid.box.cx - 0.5f) < 0.004f)
        assertTrue(sm.samples.first().alpha < 0.5f); assertTrue(sm.samples.last().alpha < 0.5f); assertEquals(1f, mid.alpha, 1e-3f)
    }

    @Test fun trackStoreRoundTrip() {
        val t = trackAt(0.4f, 0.6f); val f = File.createTempFile("trk", ".trk"); f.deleteOnExit()
        TrackStore.write(t, f); val r = TrackStore.read(f)!!
        assertEquals(t.samples.size, r.samples.size); assertEquals(t.samples[10].box, r.samples[10].box)
    }

    @Test fun markerLogicRules() {
        assertEquals(0f, MarkerLogic.level(MarkerMode.OFF, 1f, emptyList(), 1f).alpha, 0f)
        assertEquals(1f, MarkerLogic.level(MarkerMode.START_PLUS_DISCREET, 1f, emptyList(), 1f).alpha, 0f)
        assertEquals(0.75f, MarkerLogic.level(MarkerMode.START_PLUS_DISCREET, 10f, emptyList(), 1f).alpha, 1e-3f)
        assertEquals(0f, MarkerLogic.level(MarkerMode.START_ONLY, 10f, emptyList(), 1f).alpha, 0f)
        assertEquals(1f, MarkerLogic.level(MarkerMode.EVENTS, 5f, listOf(5.2f), 1f).alpha, 1e-3f)
        assertEquals(0f, MarkerLogic.level(MarkerMode.EVENTS, 9f, listOf(5.2f), 1f).alpha, 0f)
        assertEquals(0f, MarkerLogic.level(MarkerMode.WHEN_CONFIDENT, 1f, emptyList(), 0.5f).alpha, 0f)
    }

    @Test fun configJsonRoundTripAndOutputSizes() {
        val c = JobConfig(modality = Modality.FUTSAL, presetId = "fut_neon", texts = Texts(top = "GOOOL!", name = "Ação ÇÃO"), arrow = 3, events = listOf(EventMark(1_000_000, "Gol", "GOL")), aspect = AspectOpt.R4_5)
        val r = JobConfig.fromJson(c.toJson())
        assertEquals(c, r)
        assertEquals(Pair(1080, 1920), OutputSize.compute(info, AspectOpt.R9_16, 1920))
        assertEquals(Pair(1920, 1080), OutputSize.compute(info, AspectOpt.R16_9, 1920))
        assertEquals(Pair(1080, 1350), OutputSize.compute(info, AspectOpt.R4_5, 1920))
        assertEquals(Pair(1280, 720), OutputSize.compute(info, AspectOpt.R16_9, 1280))
    }

    @Test fun eighteenDistinctPresetsAndAutoSelection() {
        assertEquals(18, Presets.ALL.size); assertEquals(18, Presets.ALL.map { it.id }.toSet().size)
        assertEquals(6, Presets.ALL.count { it.modality == Modality.CAMPO }); assertEquals(6, Presets.ALL.count { it.modality == Modality.FUTSAL })
        assertEquals(12, Catalog.arrows.size); assertEquals(8, Catalog.feet.size); assertEquals(10, Catalog.plates.size); assertEquals(8, Catalog.intros.size); assertEquals(6, Catalog.outros.size)
        assertEquals(Modality.FUTSAL, Presets.auto(Modality.FUTSAL, true, 10f).modality)
    }

    @Test fun publishTextRules() {
        val p = PublishText.generate(PublishInput(Modality.FUTSAL, "Rodrigo R21", "21", "CFC Meninos da Paraíba", listOf("@cfcmeninosdapb"), "Drible"))
        assertEquals(3, p.titles.size); assertEquals(3, p.descriptions.size); assertTrue(p.tags.size <= 12 && p.tags.size >= 10)
        assertTrue(p.titles.all { it.length <= 90 && it.startsWith("Drible") })
        assertTrue(p.descriptions.all { d -> d.count { it == '#' } == 2 })
        val noEvent = PublishText.generate(PublishInput(Modality.CAMPO, "Atleta", "", "", emptyList()))
        assertFalse(noEvent.asText().contains("Lance:"))
    }
}

class TimelineTest {
    @Test fun noEffectsIsSinglePiece() {
        val p = Timeline.build(0, 10_000_000, emptyList(), emptyList())
        assertEquals(1, p.size); assertEquals(10_000_000L, Timeline.outDuration(p)); assertEquals(3_000_000L, Timeline.srcAt(p, 3_000_000))
    }

    @Test fun replayDuplicatesSegmentSlowedAndMapsTime() {
        val p = Timeline.build(0, 10_000_000, listOf(SpeedSeg(4_000_000, 6_000_000, 0.5f, true)), emptyList())
        // [0..4] [4..6] [replay 4..6 @0.5 = 4s] [6..10]
        assertEquals(3, p.size); assertEquals(PieceKind.REPLAY, p[1].kind)
        assertEquals(14_000_000L, Timeline.outDuration(p))
        assertEquals(PieceKind.REPLAY, Timeline.locate(p, 7_000_000).first.kind)
        assertEquals(5_000_000L, Timeline.srcAt(p, 8_000_000)) // 2s dentro do replay @0.5 => 1s de origem após 4s
        assertEquals(1_000_000L, Timeline.outTimeOf(p, 1_000_000))
    }

    @Test fun slowMotionAndFreezeChangeDuration() {
        val p = Timeline.build(0, 10_000_000, listOf(SpeedSeg(2_000_000, 4_000_000, 0.5f, false)), listOf(Freeze(6_000_000, 1500)))
        assertEquals(10_000_000L + 2_000_000L + 1_500_000L, Timeline.outDuration(p))
        assertTrue(p.any { it.kind == PieceKind.SLOW }); assertTrue(p.any { it.kind == PieceKind.FREEZE })
        val fz = p.first { it.kind == PieceKind.FREEZE }; assertEquals(6_000_000L, fz.srcStart)
    }

    @Test fun trimAndJsonRoundTrip() {
        val c = JobConfig(speedSegs = listOf(SpeedSeg(1, 2_000_000, 0.25f, true)), freezes = listOf(Freeze(3_000_000, 1000)), textStartSec = 4f)
        assertEquals(c, JobConfig.fromJson(c.toJson()))
        val p = Timeline.build(2_000_000, 8_000_000, emptyList(), emptyList()); assertEquals(6_000_000L, Timeline.outDuration(p))
    }
}
