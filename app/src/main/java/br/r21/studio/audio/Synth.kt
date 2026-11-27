package br.r21.studio.audio

import br.r21.studio.domain.MusicStyle
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

enum class Sfx { WHOOSH, IMPACT, CLICK, RISER, STAB }
data class SfxEvent(val tSec: Float, val kind: Sfx, val gain: Float = 1f)

/**
 * Síntese 100% procedural (osciladores, envelopes, ruído determinístico, mixagem PCM).
 * Gera trilhas instrumentais originais e efeitos sonoros; sem amostras externas, sem IA musical.
 * Tudo é função do tempo (sem estado), logo é determinístico e pode ser gerado em blocos.
 */
object Synth {
    const val SR = 44100
    private const val TAU = (2 * PI).toFloat()

    private fun noise(i: Long, seed: Int): Float {
        var n = (i * 2654435761L + seed * 40503L).toInt()
        n = (n xor (n ushr 15)) * 0x2c1b3c6d
        n = (n xor (n ushr 12)) * 0x297a2d39
        n = n xor (n ushr 15)
        return (n and 0xFFFF) / 32768f - 1f
    }

    private fun midi(n: Int) = 440f * 2f.pow((n - 69) / 12f)
    private fun osc(f: Float, t: Float) = sin(TAU * f * t)
    private fun env(t: Float, decay: Float) = if (t < 0f) 0f else exp(-t * decay)
    private fun attack(t: Float, a: Float) = (t / a).coerceIn(0f, 1f)

    private fun kick(t: Float): Float { if (t < 0f || t > 0.45f) return 0f; val f = 50f + 110f * exp(-t * 28f); return sin(TAU * f * t + 0f) * env(t, 8f) * attack(t, 0.002f) }
    private fun snare(t: Float, i: Long): Float { if (t < 0f || t > 0.3f) return 0f; return (noise(i, 7) * 0.7f + osc(185f, t) * 0.5f) * env(t, 16f) }
    private fun hat(t: Float, i: Long): Float { if (t < 0f || t > 0.12f) return 0f; return (noise(i, 3) - noise(i - 1, 3)) * 0.5f * env(t, 55f) }
    private fun bass(t: Float, note: Int, len: Float): Float {
        if (t < 0f || t > len) return 0f; val f = midi(note)
        return (osc(f, t) + 0.3f * osc(f * 2f, t)) * env(t, 4.5f) * attack(t, 0.005f) * (1f - ((t - len * 0.8f) / (len * 0.2f)).coerceIn(0f, 1f))
    }
    private fun pluck(t: Float, note: Int): Float { if (t < 0f || t > 0.7f) return 0f; val f = midi(note); return (osc(f, t) + 0.5f * osc(2 * f, t) * exp(-t * 9f) + 0.2f * osc(3 * f, t)) * env(t, 6f) * attack(t, 0.003f) }
    private fun lead(t: Float, note: Int, len: Float): Float {
        if (t < 0f || t > len) return 0f; val f = midi(note)
        val sq = if (sin(TAU * f * t) >= 0f) 1f else -1f
        return (0.5f * sq + 0.5f * osc(f, t)) * env(t, 5f) * attack(t, 0.004f)
    }
    private fun pad(t: Float, notes: IntArray, barSec: Float): Float {
        val local = t % barSec
        var s = 0f
        for (n in notes) { val f = midi(n); s += osc(f, t) + osc(f * 1.004f, t) * 0.7f }
        return s / (notes.size * 1.7f) * attack(local, 0.6f) * (1f - ((local - barSec * 0.85f) / (barSec * 0.15f)).coerceIn(0f, 1f) * 0.5f)
    }

    private val AM = intArrayOf(57, 60, 64) // Lá menor
    private val CHORDS = arrayOf(intArrayOf(57, 60, 64), intArrayOf(53, 57, 60), intArrayOf(48, 52, 55), intArrayOf(55, 59, 62))
    private val BASS_E = intArrayOf(33, 33, 36, 33, 38, 33, 36, 40)  // energético
    private val BASS_H = intArrayOf(33, 0, 0, 33, 0, 36, 0, 31)      // hip-hop
    private val ARP = intArrayOf(69, 72, 76, 72, 79, 76, 72, 76)
    private val MEL_H = intArrayOf(69, 0, 72, 0, 67, 0, 69, 0)
    private val MIN = intArrayOf(69, 72, 76, 81, 76, 72, 67, 71)

    /** Amostra mono (música) em t. */
    fun music(style: MusicStyle, t: Float, idx: Long): Float {
        when (style) {
            MusicStyle.ENERGETICO -> {
                val beat = 60f / 128f; val b = floor(t / beat).toInt(); val lt = t - b * beat
                val e = beat / 2f; val s8 = floor(t / e).toInt(); val l8 = t - s8 * e
                var s = kick(lt) * 0.95f
                s += hat(((t + beat / 2f) % beat), idx) * 0.35f
                if (b % 4 == 2 || b % 4 == 0 && false) s += snare(lt, idx) * 0.3f
                s += bass(l8, BASS_E[s8 % 8], e * 0.95f) * 0.55f
                s += lead(l8, ARP[(s8 + (b / 8) % 2 * 3) % 8], e * 0.8f) * 0.16f
                s += pad(t, CHORDS[(b / 8) % 4], beat * 8f) * 0.12f
                return s
            }
            MusicStyle.CINEMATICO -> {
                val beat = 60f / 90f; val b = floor(t / beat).toInt(); val lt = t - b * beat
                val bar = beat * 4f
                var s = pad(t, CHORDS[(floor(t / (bar * 2f)).toInt()) % 4], bar * 2f) * 0.45f
                val boomT = t % bar; s += sin(TAU * (38f + 30f * exp(-boomT * 6f)) * boomT) * env(boomT, 2.2f) * 0.7f
                if (b % 2 == 1) s += hat(lt, idx) * 0.1f
                s += pluck(t % (beat * 2f), ARP[(b / 2) % 8] - 12) * 0.12f
                return s
            }
            MusicStyle.HIPHOP -> {
                val beat = 60f / 92f; val b = floor(t / beat).toInt(); val lt = t - b * beat
                val e = beat / 2f; val s8 = floor(t / e).toInt()
                val swing = if (s8 % 2 == 1) e * 0.12f else 0f
                val l8 = t - s8 * e - swing
                var s = 0f
                if (b % 4 == 0 || (b % 4 == 2 && s8 % 2 == 1)) s += kick(lt) * 0.9f
                if (b % 4 == 1 || b % 4 == 3) s += snare(lt, idx) * 0.42f
                s += hat(l8, idx) * 0.28f
                val bn = BASS_H[s8 % 8]; if (bn != 0) s += bass(l8, bn, e * 1.6f) * 0.75f
                val mn = MEL_H[s8 % 8]; if (mn != 0) s += pluck(l8, mn) * 0.2f
                s += pad(t, CHORDS[(b / 8) % 4], beat * 8f) * 0.08f
                return s
            }
            MusicStyle.MINIMALISTA -> {
                val beat = 60f / 100f; val e = beat / 2f; val s8 = floor(t / e).toInt(); val l8 = t - s8 * e
                var s = pluck(l8, MIN[s8 % 8]) * 0.32f
                s += pad(t, CHORDS[(s8 / 16) % 4], beat * 8f) * 0.18f
                s += hat(l8, idx) * 0.07f
                return s
            }
        }
    }

    fun sfx(kind: Sfx, t: Float, idx: Long): Float = when (kind) {
        Sfx.WHOOSH -> if (t in 0f..0.6f) { val k = t / 0.6f; noise(idx, 11) * sin(PI.toFloat() * k).pow(2) * 0.5f * (0.4f + 0.6f * k) + osc(200f + 1800f * k * k, t) * 0.08f * sin(PI.toFloat() * k) } else 0f
        Sfx.IMPACT -> if (t in 0f..0.8f) (sin(TAU * (45f + 90f * exp(-t * 20f)) * t) * 0.9f + noise(idx, 13) * 0.4f * exp(-t * 30f)) * env(t, 5f) else 0f
        Sfx.CLICK -> if (t in 0f..0.06f) osc(1600f, t) * env(t, 90f) * 0.5f else 0f
        Sfx.RISER -> if (t in 0f..1.0f) { val k = t; (noise(idx, 17) * 0.3f + osc(220f + 1400f * k * k, t) * 0.2f) * k * k * (if (t > 0.95f) (1f - t) * 20f else 1f) } else 0f
        Sfx.STAB -> if (t in 0f..0.9f) { var s = 0f; for ((i, n) in intArrayOf(60, 64, 67, 72).withIndex()) s += osc(midi(n), t - i * 0.03f.coerceAtMost(t)) * 0.2f; s * env(t, 4f) * attack(t, 0.004f) } else 0f
    }

    /**
     * Renderiza a trilha para WAV PCM16 estéreo. Retorna o arquivo. Evita clipping com limitador suave.
     * duckWindows: intervalos (s) em que a trilha é reduzida a 40%.
     */
    fun renderWav(
        out: File, durationSec: Float, style: MusicStyle?, volume: Float, sfx: List<SfxEvent>,
        duck: List<Pair<Float, Float>> = emptyList(), fadeSec: Float = 0.8f, sampleRate: Int = SR,
    ): File {
        val total = (durationSec * sampleRate).toLong()
        out.parentFile?.mkdirs()
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(0)
            raf.write(ByteArray(44))
            val chunk = sampleRate
            val buf = ByteArray(chunk * 4)
            var written = 0L
            var gDuck = 1f
            while (written < total) {
                val n = minOf(chunk.toLong(), total - written).toInt()
                for (k in 0 until n) {
                    val i = written + k
                    val t = i.toFloat() / sampleRate
                    var m = 0f
                    if (style != null) {
                        m = music(style, t, i) * volume
                        val target = if (duck.any { t >= it.first && t <= it.second }) 0.4f else 1f
                        gDuck += (target - gDuck) * 0.0008f
                        m *= gDuck
                        m *= minOf(1f, t / fadeSec, (durationSec - t) / fadeSec).coerceIn(0f, 1f)
                    }
                    var fx = 0f
                    for (e in sfx) { val lt = t - e.tSec; if (lt >= 0f && lt < 1.1f) fx += sfx(e.kind, lt, i) * e.gain * 0.7f }
                    val pan = 0.5f + 0.08f * sin(TAU * 0.13f * t)
                    val l = tanh((m * (1.05f - pan * 0.1f) + fx) * 0.9f) * 0.89f
                    val r = tanh((m * (0.95f + pan * 0.1f) + fx) * 0.9f) * 0.89f
                    val sl = (l * 32767f).toInt().coerceIn(-32768, 32767); val sr = (r * 32767f).toInt().coerceIn(-32768, 32767)
                    buf[k * 4] = sl.toByte(); buf[k * 4 + 1] = (sl shr 8).toByte(); buf[k * 4 + 2] = sr.toByte(); buf[k * 4 + 3] = (sr shr 8).toByte()
                }
                raf.write(buf, 0, n * 4)
                written += n
            }
            val dataLen = (total * 4).toInt()
            raf.seek(0)
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + dataLen); h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
            h.putInt(16); h.putShort(1); h.putShort(2); h.putInt(sampleRate); h.putInt(sampleRate * 4); h.putShort(4); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(dataLen)
            raf.write(h.array())
        }
        return out
    }

    @Suppress("unused") private fun unusedHelpers(o: OutputStream) = abs(0f) + AM.size
}
