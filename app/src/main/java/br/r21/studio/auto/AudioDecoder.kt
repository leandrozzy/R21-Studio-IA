package br.r21.studio.auto

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Decodifica o áudio de um arquivo (vídeo ou música) para PCM16 estéreo intercalado a 44,1 kHz, em um intervalo. */
object AudioDecoder {
    class Pcm(val data: ShortArray, val hadAudio: Boolean)

    fun hasAudio(ctx: Context, uri: Uri): Boolean {
        val ex = MediaExtractor()
        return try { ex.setDataSource(ctx, uri, null); (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } } catch (_: Exception) { false } finally { ex.release() }
    }

    fun durationUs(ctx: Context, uri: Uri): Long {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(ctx, uri, null)
            val i = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return 0L
            ex.getTrackFormat(i).let { if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) else 0L }
        } catch (_: Exception) { 0L } finally { ex.release() }
    }

    /** maxSamples limita a memória (frames estéreo). Retorna vazio se não houver faixa de áudio decodificável. */
    fun decode(ctx: Context, uri: Uri, startUs: Long, endUs: Long, maxFrames: Int = 44100 * 60 * 10, cancelled: () -> Boolean = { false }): Pcm {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return Pcm(ShortArray(0), false)
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0); codec.start()
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val chunks = ArrayList<ShortArray>(); var totalFrames = 0L
            val bi = MediaCodec.BufferInfo(); var inDone = false; var outDone = false
            // posição absoluta (em frames de saída nativos) para recortar o intervalo
            while (!outDone) {
                if (cancelled()) break
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(ii)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = codec.dequeueOutputBuffer(bi, 5_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat; sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (oi >= 0) {
                    val eos = bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (bi.size > 0) {
                        val pts = bi.presentationTimeUs
                        val buf = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
                        buf.position(bi.offset); buf.limit(bi.offset + bi.size)
                        val sb = buf.asShortBuffer(); val arr = ShortArray(sb.remaining()); sb.get(arr)
                        val frames = arr.size / ch
                        val durUs = frames * 1_000_000L / sr
                        if (pts + durUs >= startUs && pts <= endUs) {
                            // recorte fino
                            val f0 = if (pts < startUs) ((startUs - pts) * sr / 1_000_000L).toInt().coerceIn(0, frames) else 0
                            val f1 = if (pts + durUs > endUs) ((endUs - pts) * sr / 1_000_000L).toInt().coerceIn(f0, frames) else frames
                            if (f1 > f0) {
                                val st = ShortArray((f1 - f0) * 2)
                                for (k in f0 until f1) {
                                    val l = arr[k * ch]; val r = if (ch > 1) arr[k * ch + 1] else l
                                    st[(k - f0) * 2] = l; st[(k - f0) * 2 + 1] = r
                                }
                                chunks.add(st); totalFrames += (f1 - f0)
                            }
                        }
                        if (pts > endUs) outDone = true
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (eos) outDone = true
                    if (totalFrames * 44100L / sr > maxFrames) outDone = true
                }
            }
            val all = ShortArray((totalFrames * 2).toInt()); var o = 0
            for (c in chunks) { System.arraycopy(c, 0, all, o, c.size); o += c.size }
            return Pcm(if (sr == 44100) all else resample(all, sr, 44100), true)
        } catch (e: Exception) {
            return Pcm(ShortArray(0), false)
        } finally {
            try { codec?.stop() } catch (_: Exception) {}; try { codec?.release() } catch (_: Exception) {}; ex.release()
        }
    }

    /** Reamostragem linear (estéreo intercalado). */
    fun resample(src: ShortArray, from: Int, to: Int): ShortArray {
        val n = src.size / 2; val m = (n.toLong() * to / from).toInt()
        val out = ShortArray(m * 2)
        for (i in 0 until m) {
            val p = i.toDouble() * from / to; val i0 = p.toInt().coerceAtMost(n - 1); val i1 = (i0 + 1).coerceAtMost(n - 1); val f = (p - i0).toFloat()
            for (c in 0..1) out[i * 2 + c] = (src[i0 * 2 + c] * (1 - f) + src[i1 * 2 + c] * f).toInt().toShort()
        }
        return out
    }

    /** PCM estéreo 44,1k -> mono float 22,05k (média e decimação 2:1) para análise. */
    fun toAnalysisMono(pcm: ShortArray): FloatArray {
        val n = pcm.size / 4
        return FloatArray(n) { i -> ((pcm[i * 4].toInt() + pcm[i * 4 + 1] + pcm[i * 4 + 2] + pcm[i * 4 + 3]) / 4f) / 32768f }
    }
}
