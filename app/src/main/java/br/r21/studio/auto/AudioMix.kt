package br.r21.studio.auto

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/** Trecho de áudio estéreo intercalado (44,1 kHz) posicionado na linha do tempo de saída. */
class AudioPlacement(val pcm: ShortArray, val startSec: Float, val gain: Float = 1f, val fadeInSec: Float = 0.05f, val fadeOutSec: Float = 0.05f)

/**
 * Mixagem final: áudio original dos cortes (com fades), trilha com normalização de volume, ducking sobre o som original
 * (sidechain com envelope RMS), efeitos, e limitador (sem clipping). Blocos de 1 s; sem estourar memória.
 */
object AudioMix {
    const val SR = 44100

    class Result(val pcm: ShortArray, val peak: Float, val musicGainDb: Float, val duckedFraction: Float, val norm: Float = 1f)

    private fun rms(a: ShortArray): Float { if (a.isEmpty()) return 0f; var s = 0.0; for (v in a) s += v.toDouble() * v; return (sqrt(s / a.size) / 32768.0).toFloat() }

    fun mix(durationSec: Float, original: List<AudioPlacement>, music: AudioPlacement?, effects: List<AudioPlacement>,
            targetMusicRms: Float = 0.12f, duckDepth: Float = 0.65f, normOverride: Float? = null): Result {
        val total = (durationSec * SR).toInt()
        val out = FloatArray(total * 2)
        // 1) original
        val origEnv = FloatArray(total / 441 + 2) // envelope a ~100 Hz
        for (p in original) place(out, p, SR)
        // envelope RMS do original
        for (i in origEnv.indices) {
            var s = 0f; val a = i * 441; val b = min(total, a + 441)
            for (k in a until b) { val l = out[2 * k]; val r = out[2 * k + 1]; s += l * l + r * r }
            origEnv[i] = if (b > a) sqrt(s / (2 * (b - a))) else 0f
        }
        // 2) trilha normalizada + ducking
        var gainDb = 0f; var ducked = 0; var usedNorm = 1f
        if (music != null) {
            val r = rms(music.pcm)
            val norm = normOverride ?: if (r > 1e-4f) (targetMusicRms / r).coerceIn(0.1f, 6f) else 1f
            usedNorm = norm
            gainDb = 20f * kotlin.math.log10(norm * music.gain)
            var duck = 1f
            val mp = music.pcm; val start = (music.startSec * SR).toInt()
            for (i in 0 until total) {
                val mi = i - start
                if (mi < 0 || mi * 2 + 1 >= mp.size) continue
                val e = origEnv[min(origEnv.size - 1, i / 441)]
                val target = 1f - duckDepth * (e / 0.05f).coerceIn(0f, 1f)
                duck += (target - duck) * (if (target < duck) 0.002f else 0.0003f) // ataque rápido, soltura lenta
                if (duck < 0.8f) ducked++
                val t = i.toFloat() / SR
                val fi = if (music.fadeInSec > 0) (t - music.startSec) / music.fadeInSec else 1f
                val fo = if (music.fadeOutSec > 0) (durationSec - t) / music.fadeOutSec else 1f
                val fade = min(1f, min(fi, fo)).coerceIn(0f, 1f)
                val g = norm * music.gain * duck * fade / 32768f
                out[2 * i] += mp[mi * 2] * g; out[2 * i + 1] += mp[mi * 2 + 1] * g
            }
        }
        // 3) efeitos
        for (p in effects) place(out, p, SR)
        // 4) limitador suave
        var peak = 0f
        val pcm = ShortArray(total * 2)
        for (i in out.indices) {
            val v = tanh(out[i] * 0.95f) * 0.97f
            peak = max(peak, abs(v))
            pcm[i] = (v * 32767f).toInt().coerceIn(-32767, 32767).toShort()
        }
        return Result(pcm, peak, gainDb, if (total == 0) 0f else ducked.toFloat() / total, usedNorm)
    }

    private fun place(out: FloatArray, p: AudioPlacement, sr: Int) {
        val start = (p.startSec * sr).toInt(); val n = p.pcm.size / 2
        val fi = (p.fadeInSec * sr).toInt().coerceAtLeast(1); val fo = (p.fadeOutSec * sr).toInt().coerceAtLeast(1)
        for (k in 0 until n) {
            val i = start + k
            if (i < 0 || i * 2 + 1 >= out.size) continue
            val f = min(1f, min(k.toFloat() / fi, (n - k).toFloat() / fo))
            val g = p.gain * f / 32768f
            out[2 * i] += p.pcm[2 * k] * g; out[2 * i + 1] += p.pcm[2 * k + 1] * g
        }
    }
}
