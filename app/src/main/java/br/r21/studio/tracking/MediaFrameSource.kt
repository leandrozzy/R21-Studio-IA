package br.r21.studio.tracking

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import br.r21.studio.domain.VideoInfo
import kotlin.math.max
import kotlin.math.min

object VideoProbe {
    fun probe(context: Context, uri: Uri): VideoInfo? {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, uri)
            var w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            var h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            var fps = 30f
            var hasAudio = false
            var mime = ""
            val ex = MediaExtractor()
            try {
                ex.setDataSource(context, uri, null)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (m.startsWith("audio/")) hasAudio = true
                    if (m.startsWith("video/") && mime.isEmpty()) {
                        mime = m
                        if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            fps = try { f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() } catch (e: Exception) { f.getFloat(MediaFormat.KEY_FRAME_RATE) }
                        }
                    }
                }
            } finally { ex.release() }
            val size = try { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L } catch (e: Exception) { 0L }
            return VideoInfo(w, h, rot, durMs * 1000L, fps, hasAudio, mime, size)
        } catch (e: Exception) {
            return null
        } finally { try { mmr.release() } catch (_: Exception) {} }
    }
}

/**
 * Decodificação sequencial real com MediaExtractor + MediaCodec. Nunca guarda o vídeo inteiro;
 * entrega quadros reduzidos "em pé" (rotação aplicada) para a análise.
 */
class MediaFrameSource(
    private val context: Context,
    private val uri: Uri,
    override val info: VideoInfo,
    private val analysisLong: Int = 480,
    private val stride: Int = 1,
) : FrameSource {
    override val effectiveFrameUs: Long get() = info.frameUs * stride


    override fun frames(startUs: Long, endUs: Long, block: (AFrame) -> Boolean) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            var track = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { track = i; break }
            }
            if (track < 0) return
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val bi = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var outIdx = 0
            while (!outputDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(bi, 5_000)
                if (oi >= 0) {
                    val eos = bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val pts = bi.presentationTimeUs
                    var stop = false
                    if (bi.size > 0 && pts >= startUs) {
                        if (pts > endUs) {
                            stop = true
                        } else if (outIdx++ % stride != 0) {
                            // quadro pulado: nem converte (a conversão é o custo principal)
                        } else {
                            val img = codec.getOutputImage(oi)
                            if (img != null) {
                                val f = try { convert(img, pts) } finally { img.close() }
                                if (!block(f)) stop = true
                            }
                        }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (eos || stop) outputDone = true
                }
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            ex.release()
        }
    }

    private fun convert(img: android.media.Image, pts: Long): AFrame {
        val crop = img.cropRect
        val sw = crop.width(); val sh = crop.height()
        val rot = info.rotation
        val uw = if (rot == 90 || rot == 270) sh else sw
        val uh = if (rot == 90 || rot == 270) sw else sh
        val scale = min(1f, analysisLong.toFloat() / max(uw, uh))
        val aw = max(16, (uw * scale).toInt() / 2 * 2)
        val ah = max(16, (uh * scale).toInt() / 2 * 2)
        val hi = if (img.format == 54) 1 else 0 // P010: byte alto
        val yp = img.planes[0]; val up = img.planes[1]; val vp = img.planes[2]
        val yb = yp.buffer; val ub = up.buffer; val vb = vp.buffer
        val yRow = yp.rowStride; val yPix = yp.pixelStride
        val uRow = up.rowStride; val uPix = up.pixelStride
        val vRow = vp.rowStride; val vPix = vp.pixelStride
        val y = ByteArray(aw * ah)
        val cw = aw / 2; val ch = ah / 2
        val u = ByteArray(cw * ch)
        val v = ByteArray(cw * ch)
        val cwSrc = (sw + 1) / 2; val chSrc = (sh + 1) / 2
        fun mapX(nx: Float, ny: Float): Float = when (rot) { 90 -> ny; 180 -> 1f - nx; 270 -> 1f - ny; else -> nx }
        fun mapY(nx: Float, ny: Float): Float = when (rot) { 90 -> 1f - nx; 180 -> 1f - ny; 270 -> nx; else -> ny }
        for (j in 0 until ah) {
            for (i in 0 until aw) {
                var acc = 0
                for (t in 0 until 4) {
                    val nx = (i + 0.25f + (t and 1) * 0.5f) / aw
                    val ny = (j + 0.25f + (t shr 1) * 0.5f) / ah
                    val px = (crop.left + mapX(nx, ny) * sw).toInt().coerceIn(crop.left, crop.right - 1)
                    val py = (crop.top + mapY(nx, ny) * sh).toInt().coerceIn(crop.top, crop.bottom - 1)
                    acc += yb.get(py * yRow + px * yPix + hi).toInt() and 0xFF
                }
                y[j * aw + i] = (acc shr 2).toByte()
            }
        }
        for (j in 0 until ch) {
            for (i in 0 until cw) {
                val nx = (i + 0.5f) / cw; val ny = (j + 0.5f) / ch
                val px = (mapX(nx, ny) * cwSrc).toInt().coerceIn(0, cwSrc - 1)
                val py = (mapY(nx, ny) * chSrc).toInt().coerceIn(0, chSrc - 1)
                u[j * cw + i] = ub.get(py * uRow + px * uPix + hi)
                v[j * cw + i] = vb.get(py * vRow + px * vPix + hi)
            }
        }
        return AFrame(pts, aw, ah, y, u, v, limited709 = true)
    }
}
