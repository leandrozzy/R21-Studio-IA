package br.r21.studio.audio

import br.r21.studio.domain.MusicStyle
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SynthTest {
    private fun render(style: MusicStyle?, dur: Float = 6f, sfx: List<SfxEvent> = listOf(SfxEvent(0.5f, Sfx.WHOOSH), SfxEvent(1.0f, Sfx.IMPACT))): Pair<File, ShortArray> {
        val f = File.createTempFile("synth", ".wav"); f.deleteOnExit()
        Synth.renderWav(f, dur, style, 0.9f, sfx)
        val bytes = f.readBytes()
        val sb = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val arr = ShortArray(sb.remaining()); sb.get(arr)
        return Pair(f, arr)
    }

    @Test fun allStylesProduceValidNonClippingAudioOfExactLength() {
        for (s in MusicStyle.values()) {
            val (f, pcm) = render(s)
            val hdr = f.readBytes().copyOfRange(0, 44)
            assertEquals("RIFF", String(hdr, 0, 4)); assertEquals("WAVE", String(hdr, 8, 4))
            assertEquals(6 * 44100 * 2, pcm.size)
            val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
            val rms = Math.sqrt(pcm.map { it.toDouble() * it }.average())
            println("$s peak=$peak rms=$rms")
            assertTrue("clipping em $s", peak < 32767)
            assertTrue("silêncio em $s", rms > 300)
        }
    }

    @Test fun deterministicOutput() {
        val a = render(MusicStyle.HIPHOP).second; val b = render(MusicStyle.HIPHOP).second
        assertArrayEquals(a, b)
    }

    @Test fun silenceTrackWithOnlySfxHasEffectsAndFadesToSilence() {
        val (_, pcm) = render(null, 3f)
        val early = pcm.copyOfRange(44100, 44100 * 2).maxOf { kotlin.math.abs(it.toInt()) }
        val late = pcm.copyOfRange(44100 * 2 * 2, pcm.size).maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue(early > 1000); assertEquals(0, late)
    }
}
