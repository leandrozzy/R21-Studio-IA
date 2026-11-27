package br.r21.studio.auto

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Origin
import br.r21.studio.domain.PieceKind
import br.r21.studio.domain.Track
import br.r21.studio.domain.TrackSample
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class MusicAnalyzerTest {
    private fun clickTrack(bpm: Float, sec: Float, sr: Int = 22050, rising: Boolean = false): FloatArray {
        val a = FloatArray((sec * sr).toInt()); val rnd = Random(1)
        val period = 60f / bpm
        var t = 0.1f
        while (t < sec) {
            val i0 = (t * sr).toInt(); val amp = if (rising) 0.3f + 0.7f * t / sec else 1f
            for (k in 0 until (0.04f * sr).toInt()) if (i0 + k < a.size) a[i0 + k] += (rnd.nextFloat() * 2 - 1) * amp * (1f - k / (0.04f * sr)) + sin(2 * PI * 80 * k / sr).toFloat() * amp * 0.5f * (1f - k / (0.04f * sr))
            t += period
        }
        return a
    }

    @Test fun estimatesTempoAndBeatGrid() {
        for (bpm in listOf(100f, 120f, 128f)) {
            val r = MusicAnalyzer.analyze(clickTrack(bpm, 30f), 22050)
            println("bpm real=$bpm estimado=${r.bpm} conf=${r.bpmConfidence} beats=${r.beatsSec.size}")
            assertTrue("BPM $bpm estimado ${r.bpm}", abs(r.bpm - bpm) < 2.5f || abs(r.bpm - bpm * 2) < 3f || abs(r.bpm - bpm / 2) < 2f)
        }
        val r = MusicAnalyzer.analyze(clickTrack(120f, 30f), 22050)
        // batidas alinhadas aos cliques (0,1 + k*0,5) com tolerância de 60 ms
        val offs = r.beatsSec.take(20).map { b -> val k = Math.round((b - 0.1f) / 0.5f); abs(b - (0.1f + k * 0.5f)) }
        assertTrue("fase da grade: $offs", offs.average() < 0.06)
    }

    @Test fun findsClimaxInRisingEnergy() {
        val r = MusicAnalyzer.analyze(clickTrack(120f, 40f, rising = true), 22050)
        assertTrue("clímax ${r.climaxSec}", r.climaxSec > 28f)
        assertEquals(40f, r.durationSec, 0.1f)
    }
}

class AudioMixTest {
    private fun tone(sec: Float, amp: Float, f: Float = 440f): ShortArray = ShortArray((sec * 44100).toInt() * 2) { i -> (sin(2 * PI * f * (i / 2) / 44100) * amp * 32767).toInt().toShort() }

    @Test fun duckingLowersMusicUnderOriginalAudioAndLimiterPreventsClipping() {
        val orig = listOf(AudioPlacement(tone(2f, 0.6f, 300f), 1f))
        val music = AudioPlacement(tone(4f, 0.9f, 880f), 0f, 1f, 0.1f, 0.1f)
        val r = AudioMix.mix(4f, orig, music, emptyList())
        assertTrue(r.peak < 1f)
        fun rmsRange(a: Float, b: Float): Float { var s = 0.0; var c = 0; for (i in (a * 44100).toInt() * 2 until (b * 44100).toInt() * 2) { s += r.pcm[i].toDouble() * r.pcm[i]; c++ }; return Math.sqrt(s / c).toFloat() }
        val ducked = rmsRange(1.5f, 2.5f); val alone = rmsRange(3.5f, 3.9f)
        println("ducked=$ducked alone=$alone ducked%=${r.duckedFraction}")
        assertTrue(r.duckedFraction > 0.2f)
        assertTrue(alone > 1000f)
    }

    @Test fun musicOnlyIsNormalizedAndFadesToSilence() {
        val r = AudioMix.mix(3f, emptyList(), AudioPlacement(tone(3f, 0.05f), 0f, 1f, 0.5f, 0.5f), emptyList())
        val mid = (1.4f * 44100).toInt() * 2
        var peakMid = 0; for (i in mid until mid + 2000) peakMid = maxOf(peakMid, kotlin.math.abs(r.pcm[i].toInt()))
        assertTrue("pico no meio $peakMid", peakMid > 1500)
        assertEquals(0, r.pcm[0].toInt()); assertTrue(r.musicGainDb > 0f)
    }
}

class MomentTest {
    private fun track(dur: Long, f: (Long) -> NBox?): Track {
        val s = ArrayList<TrackSample>()
        var t = 0L
        while (t < dur) { val b = f(t); s.add(if (b != null) TrackSample(t, b, true, 0.9f, Origin.TRACKED) else TrackSample(t, NBox(0f, 0f, 0.1f, 0.2f), false, 0f, Origin.TRACKED)); t += 100_000 }
        return Track(s, LongArray(0), 2, 100_000)
    }
    private fun box(cx: Float, cy: Float = 0.6f) = NBox.fromCenter(cx, cy, 0.05f, 0.18f)

    @Test fun sprintBecomesSpeedMomentAndNeverAGoal() {
        // 20 s: parado, sprint entre 8 e 12 s (atravessa 60% da largura em 4 s), parado
        val tr = track(20_000_000) { t -> val s = t / 1e6f; box(if (s < 8) 0.2f else if (s < 10) 0.2f + (s - 8) / 2f * 0.6f else 0.8f) }
        val m = MomentDetector.detect(VideoSignals(1, 20_000_000, 1.78f, tr))
        println(m.map { "${it.type} ${it.peakUs / 1e6f} score=${it.score}" })
        assertTrue(m.isNotEmpty()); assertTrue(m.first().peakUs in 7_000_000..11_500_000)
        assertEquals(MomentType.VELOCIDADE, m.first().type)
        assertTrue(m.none { it.type == MomentType.GOL_CONFIRMADO || it.type == MomentType.GOL_PROVAVEL || it.type == MomentType.ASSISTENCIA })
    }

    @Test fun cameraPanWithStillAthleteIsNotSpeed() {
        // atleta parado no mundo; a câmera gira, então na tela ele se move ~ -0,05/s... compensamos com o movimento global
        val tr = track(12_000_000) { t -> box(0.8f - t / 1e6f * 0.05f) }
        val cam = (0 until 120).map { CamSample(it * 100_000L, -0.005f, 0f) }
        val m = MomentDetector.detect(VideoSignals(1, 12_000_000, 0.5625f, tr, camera = cam))
        assertTrue("câmera girando não pode virar 'velocidade'", m.none { it.type == MomentType.VELOCIDADE })
    }

    @Test fun ballKickGivesProbableShotWithBallEvidenceOnly() {
        val tr = track(12_000_000) { t -> val s = t / 1e6f; box(0.4f + 0.02f * s) }
        val ball = ArrayList<BallSample>()
        for (i in 0 until 120) { val t = i * 100_000L; val s = t / 1e6f
            val bx = if (s < 6f) 0.43f + 0.02f * s else 0.55f + (s - 6f) * 0.8f // sai em alta velocidade após 6 s
            ball.add(BallSample(t, NBox.fromCenter(bx, 0.72f, 0.015f, 0.015f), 0.7f)) }
        val m = MomentDetector.detect(VideoSignals(1, 12_000_000, 1.78f, tr, ball = ball))
        println(m.map { "${it.type} conf=${it.typeConf}" })
        assertTrue(m.any { it.type == MomentType.FINALIZACAO && it.hasBall })
        assertTrue(m.none { it.type == MomentType.GOL_PROVAVEL })
    }

    @Test fun calmAthleteStillGivesAPresenceMomentWithoutInventingAType() {
        val tr = track(12_000_000) { t -> box(0.4f + t / 1e6f * 0.01f) }   // anda devagar o tempo todo
        val m = MomentDetector.detect(VideoSignals(1, 12_000_000, 0.5625f, tr))
        assertTrue(m.isNotEmpty()); assertTrue(m.all { it.type == MomentType.NAO_CLASSIFICADA })
        assertEquals("", Director.onScreenLabel(m.first()))
    }

    @Test fun momentIsTheWholeActionTrimmedOfIdleLeadInAndKeepsAfterContext() {
        // parado até 8 s, corre de 8 a 14 s, parado depois; visível o tempo todo (vídeo de 30 s)
        val tr = track(30_000_000) { t -> val s = t / 1e6f; box(if (s < 8) 0.2f else if (s < 14) 0.2f + (s - 8) / 6f * 0.6f else 0.8f) }
        val m = MomentDetector.detect(VideoSignals(1, 30_000_000, 1.78f, tr)).first()
        println("lance ${m.startUs / 1e6f}..${m.endUs / 1e6f}")
        assertTrue("não pega o início parado (${m.startUs / 1e6f})", m.startUs >= 5_500_000L)
        assertTrue("pega a ação inteira (${m.startUs / 1e6f}..${m.endUs / 1e6f})", m.startUs <= 7_000_000L && m.endUs >= 14_500_000L)
        assertTrue("não leva o resto parado (${m.endUs / 1e6f})", m.endUs <= 18_000_000L)
    }

    @Test fun neverCreatesMomentsWhereAthleteIsNotVisible() {
        val tr = track(10_000_000) { null }
        assertTrue(MomentDetector.detect(VideoSignals(1, 10_000_000, 0.5625f, tr)).isEmpty())
    }
}

class DirectorTest {
    private fun mk(v: Long, startS: Float, score: Float, type: MomentType = MomentType.VELOCIDADE, conf: Float = 0.8f, ball: Boolean = false) =
        Moment(v, (startS * 1e6f).toLong(), ((startS + 4.5f) * 1e6f).toLong(), ((startS + 2f) * 1e6f).toLong(), type, conf, 0.85f, 0.8f, score, "teste", ball)
    private val videos = mapOf(1L to VideoMeta(1, 90_000_000, 30f, 1080, 1920), 2L to VideoMeta(2, 90_000_000, 60f, 1920, 1080))
    private fun music(id: Long, bpm: Float, energy: Float): MusicEntry {
        val n = 120; val e = FloatArray(n) { energy }
        for (i in 80 until 100) e[i] = 1f
        val beats = FloatArray((60 / (60f / bpm)).toInt()) { it * 60f / bpm }
        return MusicEntry(id, "Faixa $id", MusicAnalysis(bpm, beats, e, 0.5f, 45f, 60f, 0.1f, 0.8f))
    }

    @Test fun hookIsBestMomentClimaxNearSeventyPercentAndNoOverlaps() {
        val ms = listOf(mk(1, 5f, 0.5f), mk(1, 20f, 0.9f), mk(1, 35f, 0.6f), mk(2, 8f, 0.7f), mk(2, 30f, 0.8f), mk(2, 50f, 0.55f))
        val plans = Director.plan(ms, videos, DirectorSettings(outputs = setOf(OutKind.SHORT), targetMaxSec = 40f), emptyList(), "Teste")
        assertEquals(1, plans.size)
        val p = plans[0]
        val main = p.segments.filter { !it.replayOfPeak }
        assertEquals(ms.maxByOrNull { it.score }!!.peakUs, main.first().peakUs)       // gancho = melhor lance
        assertTrue(p.durationUs / 1e6f <= 40.5f)
        for (i in main.indices) for (j in i + 1 until main.size) if (main[i].videoId == main[j].videoId) assertTrue(minOf(main[i].endUs, main[j].endUs) - maxOf(main[i].startUs, main[j].startUs) <= 0)
        val issues = PlanValidator.validate(p, videos)
        assertTrue(issues.joinToString(), issues.none { it.error })
    }

    @Test fun doesNotPadWhenMaterialIsInsufficientAndReturnsNothingForEmpty() {
        val few = Director.plan(listOf(mk(1, 5f, 0.6f), mk(1, 30f, 0.5f)), videos, DirectorSettings(targetMinSec = 40f, targetMaxSec = 59f), emptyList(), "T")
        assertEquals(1, few.size); assertTrue(few[0].durationUs / 1e6f < 20f)
        assertTrue(Director.plan(emptyList(), videos, DirectorSettings(), emptyList(), "T").isEmpty())
        assertTrue(Director.plan(listOf(mk(1, 5f, 0.1f)), videos, DirectorSettings(), emptyList(), "T").isEmpty())
        assertEquals(1, Director.plan(listOf(mk(1, 5f, 0.6f)), videos, DirectorSettings(), emptyList(), "T").size) // um lance bom já gera vídeo
    }

    @Test fun slowMotionOnlyWhenSourceFpsSustainsIt() {
        val ms = listOf(mk(1, 5f, 0.9f, MomentType.FINALIZACAO, 0.65f, true), mk(2, 8f, 0.8f, MomentType.FINALIZACAO, 0.65f, true), mk(2, 40f, 0.6f))
        val p = Director.plan(ms, videos, DirectorSettings(style = EditStyle.DINAMICO), emptyList(), "T")[0]
        val slow = p.segments.filter { it.speed < 1f }
        assertTrue(slow.isNotEmpty()); assertTrue(slow.all { it.videoId == 2L })   // só o vídeo de 60 fps
        assertTrue(PlanValidator.validate(p, videos).none { it.error })
    }

    @Test fun onScreenLabelsAreNeutralUnlessConfident() {
        assertEquals("", Director.onScreenLabel(mk(1, 1f, 0.9f, MomentType.FINALIZACAO, 0.62f, true)))
        assertEquals("VELOCIDADE", Director.onScreenLabel(mk(1, 1f, 0.9f, MomentType.VELOCIDADE, 0.85f)))
        assertEquals("", Director.onScreenLabel(mk(1, 1f, 0.9f, MomentType.NAO_CLASSIFICADA, 0.9f)))
    }

    @Test fun musicChosenByEnergyAndSegmentsSnapToBeats() {
        val ms = listOf(mk(1, 5f, 0.9f), mk(1, 20f, 0.8f), mk(2, 8f, 0.7f), mk(2, 30f, 0.6f))
        val p = Director.plan(ms, videos, DirectorSettings(), listOf(music(1, 120f, 0.3f), music(2, 128f, 0.6f)), "T")[0]
        assertNotNull(p.music); assertTrue(p.music!!.reason.isNotBlank())
        val a = music(p.music!!.trackId, if (p.music!!.trackId == 1L) 120f else 128f, 0.5f).analysis
        // cada emenda (exceto replay) cai a ≤ 0,45 s de uma batida
        var t = 0L
        for (s in p.segments.dropLast(1)) { t += s.outDurUs; val tt = t / 1e6f + p.music!!.startSec; assertTrue("emenda a ${abs(a.nearestBeat(tt) - tt)}s da batida", abs(a.nearestBeat(tt) - tt) <= 0.45f) }
    }

    @Test fun manyMomentsSplitIntoSeveralShortsNothingWasted() {
        val ms = (0 until 14).map { mk(1, it * 6f, 0.5f + it * 0.02f) }
        val plans = Director.plan(ms, videos, DirectorSettings(), emptyList(), "T")
        assertTrue("${plans.size} shorts", plans.size >= 2)
        assertTrue(plans.all { it.durationUs / 1e6f <= 59.5f })
        assertEquals(ms.size, plans.sumOf { p -> p.segments.count { !it.replayOfPeak } })
    }

    @Test fun planValidatorRejectsGoalWithoutConfirmationAndLowFpsSlowmo() {
        val bad = EditPlan(1, OutKind.SHORT, "x", "9:16", "t", listOf(
            PlanSegment(1, 0, 5_000_000, 2_000_000, 1f, MomentType.FINALIZACAO.name, 0.9f, 0.9f, "r", "GOL!"),
            PlanSegment(1, 10_000_000, 14_000_000, 12_000_000, 0.5f, MomentType.DRIBLE.name, 0.9f, 0.9f, "r", "", true)), null, "none", "none")
        val issues = PlanValidator.validate(bad, videos)
        assertTrue(issues.any { it.error && "gol" in it.message.lowercase() }); assertTrue(issues.any { it.error && "50 fps" in it.message })
        assertEquals(bad, EditPlan.fromJson(bad.toJson()))
    }
}

class PlanRendererTimelineTest {
    @Test fun buildsContiguousPiecesWithCorrectOutputTimes() {
        val plan = EditPlan(1, OutKind.SHORT, "t", "9:16", "s", listOf(
            PlanSegment(1, 1_000_000, 5_000_000, 3_000_000, 1f, "VELOCIDADE", 0.8f, 0.9f, "r", "VELOCIDADE"),
            PlanSegment(2, 2_000_000, 4_000_000, 3_000_000, 0.5f, "FINALIZACAO", 0.8f, 0.9f, "r", "", true),
            PlanSegment(2, 10_000_000, 13_000_000, 11_000_000, 1f, "NAO", 0.3f, 0.9f, "r", "")), null, "none", "none")
        val p = PlanRenderer.buildPieces(plan, 0, 0, null, null)
        assertEquals(3, p.size)
        assertEquals(0L, p[0].outStart); assertEquals(4_000_000L, p[1].outStart); assertEquals(8_000_000L, p[2].outStart)
        assertEquals(11_000_000L, p.sumOf { it.outDur }); assertEquals(PieceKind.REPLAY, p[1].pieceKind)
        assertEquals(plan.durationUs, p.sumOf { it.outDur })
    }
}
