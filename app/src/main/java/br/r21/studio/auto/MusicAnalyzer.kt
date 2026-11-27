package br.r21.studio.auto

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Resultado da análise musical local (DSP em Kotlin, sem bibliotecas externas). */
data class MusicAnalysis(
    val bpm: Float, val beatsSec: FloatArray, val energy: FloatArray, val energyStepSec: Float,
    val climaxSec: Float, val durationSec: Float, val rms: Float, val bpmConfidence: Float,
) {
    fun energyAt(sec: Float): Float = energy.getOrElse((sec / energyStepSec).toInt().coerceIn(0, energy.size - 1)) { 0f }
    fun meanEnergy(a: Float, b: Float): Float {
        val i0 = (a / energyStepSec).toInt().coerceIn(0, energy.size - 1); val i1 = (b / energyStepSec).toInt().coerceIn(i0, energy.size - 1)
        var s = 0f; for (i in i0..i1) s += energy[i]; return s / (i1 - i0 + 1)
    }
    /** Batida mais próxima de t (segundos) dentro do trecho analisado. */
    fun nearestBeat(t: Float): Float = beatsSec.minByOrNull { abs(it - t) } ?: t
}

/** Onsets por fluxo espectral, tempo por autocorrelação, grade de batidas por fase, energia por RMS e clímax. */
object MusicAnalyzer {
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit; if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti } }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len; val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci; val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi; re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun analyze(mono: FloatArray, sr: Int): MusicAnalysis {
        val dur = mono.size.toFloat() / sr
        val n = 1024; val hop = 512
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / (n - 1))).toFloat() }
        val frames = ((mono.size - n) / hop).coerceAtLeast(1)
        val onset = FloatArray(frames)
        var prev = FloatArray(n / 2)
        val re = FloatArray(n); val im = FloatArray(n)
        val maxBin = min(n / 2, (6000f / sr * n).toInt())
        for (f in 0 until frames) {
            for (i in 0 until n) { re[i] = mono[f * hop + i] * win[i]; im[i] = 0f }
            fft(re, im)
            var flux = 0f
            val cur = FloatArray(n / 2)
            for (b in 1 until maxBin) { val m = ln(1f + 10f * sqrt(re[b] * re[b] + im[b] * im[b])); cur[b] = m; val d = m - prev[b]; if (d > 0) flux += d }
            onset[f] = flux; prev = cur
        }
        // normaliza (remove média móvel)
        val sm = FloatArray(frames); val w = 20
        for (i in 0 until frames) { var s = 0f; var c = 0; for (k in max(0, i - w)..min(frames - 1, i + w)) { s += onset[k]; c++ }; sm[i] = max(0f, onset[i] - s / c) }
        val fps = sr.toFloat() / hop
        // tempo: autocorrelação
        val minLag = (fps * 60f / 180f).toInt().coerceAtLeast(2); val maxLag = (fps * 60f / 60f).toInt().coerceAtMost(frames / 2)
        var best = 0f; var bestLag = minLag
        val ac = FloatArray(maxLag + 2)
        for (lag in minLag..maxLag) {
            var s = 0f; var i = 0
            while (i + lag < frames) { s += sm[i] * sm[i + lag]; i++ }
            s /= (frames - lag)
            // prior suave favorecendo 80..150 BPM
            val bpmL = 60f * fps / lag
            val prior = 1f / (1f + ((ln(bpmL / 115f)) / 0.55f).let { it * it })
            ac[lag] = s * prior
            if (ac[lag] > best) { best = ac[lag]; bestLag = lag }
        }
        // interpolação parabólica
        val l0 = ac.getOrElse(bestLag - 1) { 0f }; val l1 = ac[bestLag]; val l2 = ac.getOrElse(bestLag + 1) { 0f }
        val denom = (l0 - 2 * l1 + l2)
        val off = if (abs(denom) > 1e-9f) 0.5f * (l0 - l2) / denom else 0f
        val lagF = bestLag + off.coerceIn(-1f, 1f)
        val bpm = 60f * fps / lagF
        val meanAc = (minLag..maxLag).map { ac[it] }.average().toFloat().coerceAtLeast(1e-9f)
        val conf = ((best / meanAc - 1f) / 6f).coerceIn(0f, 1f)
        // fase da grade
        val period = lagF
        var bestPhase = 0f; var bestScore = -1f
        var ph = 0f
        while (ph < period) {
            var s = 0f; var t = ph
            while (t < frames - 1) { s += sm[t.toInt()]; t += period }
            if (s > bestScore) { bestScore = s; bestPhase = ph }
            ph += 0.5f
        }
        val beats = ArrayList<Float>(); var t = bestPhase
        while (t < frames) { beats.add((t + n / 2f / hop) / fps); t += period }
        // energia (RMS a cada 0,5 s)
        val step = 0.5f; val per = (step * sr).toInt()
        val ne = max(1, (mono.size / per))
        val energy = FloatArray(ne) { i -> var s = 0.0; val a = i * per; val b = min(mono.size, a + per); for (k in a until b) s += mono[k] * mono[k]; sqrt(s / max(1, b - a)).toFloat() }
        val mx = energy.maxOrNull()?.coerceAtLeast(1e-6f) ?: 1f
        for (i in energy.indices) energy[i] /= mx
        // clímax: janela de 8 s com maior energia média
        val wn = (8f / step).toInt().coerceAtMost(ne)
        var bi = 0; var bv = -1f
        for (i in 0..(ne - wn)) { var s = 0f; for (k in i until i + wn) s += energy[k]; if (s > bv) { bv = s; bi = i } }
        val climax = (bi + wn * 0.6f) * step
        var rs = 0.0; for (v in mono) rs += v * v
        return MusicAnalysis(bpm, beats.toFloatArray(), energy, step, climax, dur, sqrt(rs / max(1, mono.size)).toFloat(), conf)
    }
}
