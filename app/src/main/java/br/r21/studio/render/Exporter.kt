@file:OptIn(UnstableApi::class)

package br.r21.studio.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.MediaCodecList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.GaussianBlurWithFrameOverlaid
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import br.r21.studio.audio.Sfx
import br.r21.studio.audio.SfxEvent
import br.r21.studio.audio.Synth
import br.r21.studio.domain.AudioMode
import br.r21.studio.domain.Framing
import br.r21.studio.domain.FramingPlan
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.OutputSize
import br.r21.studio.domain.Quality
import br.r21.studio.domain.Track
import br.r21.studio.domain.VideoInfo
import br.r21.studio.graphics.SceneRenderer
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min

/** Efeito de enquadramento dependente de timestamp (mesma função usada na prévia). */
class FramingMatrix(private val plan: FramingPlan, private val clipStartUs: Long) : MatrixTransformation {
    override fun getMatrix(presentationTimeUs: Long): Matrix {
        val r = plan.region(clipStartUs + presentationTimeUs)
        val nx = 2f * r.cx - 1f
        val ny = 1f - 2f * r.cy
        return Matrix().apply { postTranslate(-nx, -ny); postScale(1f / r.w, 1f / r.h) }
    }
}

/** Sobreposição renderizada pelo mesmo SceneRenderer, em função do PTS do quadro exportado. */
class SceneOverlay(private val renderer: SceneRenderer, private val w: Int, private val h: Int, private val pieces: List<br.r21.studio.domain.Piece>) : BitmapOverlay() {
    private val ring = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
    private val canvases = Array(3) { Canvas(ring[it]) }
    private val empty = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private var idx = 0
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        idx = (idx + 1) % 3
        val bmp = ring[idx]
        bmp.eraseColor(0)
        val (piece, _) = br.r21.studio.domain.Timeline.locate(pieces, presentationTimeUs)
        val drew = renderer.draw(canvases[idx], w, h, br.r21.studio.domain.Timeline.srcAt(pieces, presentationTimeUs), presentationTimeUs, piece.kind)
        return if (drew) bmp else empty
    }
}

data class ExportParams(
    val context: Context,
    val source: Uri,
    val info: VideoInfo,
    val cfg: JobConfig,
    val track: Track?,
    val outFile: File,
    val framingOverride: Framing? = null,
)

data class ExportOutcome(val width: Int, val height: Int, val durationMs: Long, val sizeBytes: Long, val mime: String, val note: String)

object Exporter {

    /** Maior altura (equivalente 9:16) que o codificador suporta, com fallback 1080p/720p. */
    fun pickHeight(requested: Int, mime: String, aspect: br.r21.studio.domain.AspectOpt, info: VideoInfo): Int {
        val candidates = listOf(requested, 2560, 1920, 1280).filter { it <= requested }.distinct()
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (hh in candidates) {
            val (w, h) = OutputSize.compute(info, aspect, hh)
            for (ci in list.codecInfos) {
                if (!ci.isEncoder) continue
                if (!ci.supportedTypes.any { it.equals(mime, true) }) continue
                val v = try { ci.getCapabilitiesForType(mime).videoCapabilities } catch (_: Exception) { null } ?: continue
                if (v.isSizeSupported(w, h) || v.isSizeSupported(h, w)) return hh
            }
        }
        return 1280
    }

    fun bitrateFor(w: Int, h: Int, fps: Float, q: Quality, h265: Boolean): Int {
        val bpp = when (q) { Quality.ECONOMICA -> 0.07f; Quality.AUTOMATICA -> 0.10f; Quality.ALTA -> 0.14f; Quality.MAXIMA -> 0.20f }
        val raw = w.toLong() * h * (if (fps > 1f) min(fps, 60f) else 30f) * bpp * (if (h265) 0.65f else 1f)
        return raw.toLong().coerceIn(2_000_000L, 60_000_000L).toInt()
    }

    suspend fun export(p: ExportParams, onProgress: (Float) -> Unit): ExportOutcome {
        val cfg = p.cfg
        val info = p.info
        var framing = p.framingOverride ?: cfg.framing ?: cfg.preset(info).framing
        var note = ""
        try {
            return runOnce(p, framing, onProgress, note)
        } catch (e: ExportException) {
            if (framing == Framing.FIT_BLUR) {
                framing = Framing.FIT_GRAPHIC
                note = "Fundo desfocado indisponível neste aparelho; usado fundo gráfico."
                return runOnce(p, framing, onProgress, note)
            }
            throw e
        }
    }

    private suspend fun runOnce(p: ExportParams, framing: Framing, onProgress: (Float) -> Unit, noteIn: String): ExportOutcome {
        val ctx = p.context.applicationContext
        val cfg = p.cfg; val info = p.info
        var note = noteIn
        val h265 = cfg.h265 && hasEncoder(MimeTypes.VIDEO_H265)
        val vMime = if (h265) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
        if (cfg.h265 && !h265) note += " H.265 indisponível; usado H.264."
        val reqH = pickHeight(cfg.resolutionH, vMime, cfg.aspect, info)
        if (reqH < cfg.resolutionH) note += " Resolução reduzida para ${reqH * 9 / 16}p (codec do aparelho)."
        val (outW, outH) = OutputSize.compute(info, cfg.aspect, reqH)

        val clipStart = cfg.trimStartUs.coerceIn(0L, info.durationUs)
        val clipEnd = (if (cfg.trimEndUs > clipStart) cfg.trimEndUs else info.durationUs).coerceAtMost(info.durationUs)
        val pieces = br.r21.studio.domain.Timeline.build(clipStart, clipEnd, cfg.speedSegs, cfg.freezes)
        val clipDurSec = br.r21.studio.domain.Timeline.outDuration(pieces) / 1e6f
        var framingEff = framing
        if (pieces.size > 1 && framing == Framing.FOLLOW) { framingEff = Framing.CROP_CENTER; note += " Com replay/câmera lenta o enquadramento 'Seguir atleta' vira recorte central." }

        val outAspect = outW.toFloat() / outH
        val plan = FramingPlan(info, framingEff, outAspect, p.track, cfg.followZoom)
        val renderer = SceneRenderer(cfg, info, p.track, plan, clipStart, clipEnd, pieces)

        fun itemEffects(piece: br.r21.studio.domain.Piece): Pair<List<AudioProcessor>, List<Effect>> {
            val v = ArrayList<Effect>()
            if (framingEff == Framing.FIT_BLUR) {
                v.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_STRETCH_TO_FIT))
                val sa = info.aspect
                val (sx, sy) = if (sa >= outAspect) Pair(1f, outAspect / sa) else Pair(sa / outAspect, 1f)
                v.add(GaussianBlurWithFrameOverlaid(18f, sx, sy))
            } else {
                v.add(FramingMatrix(plan, if (pieces.size == 1) clipStart else piece.srcStart))
                v.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_STRETCH_TO_FIT))
            }
            val a = ArrayList<AudioProcessor>()
            if (piece.speed != 1f) {
                val sp = object : androidx.media3.common.audio.SpeedProvider {
                    override fun getSpeed(timeUs: Long) = piece.speed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long) = androidx.media3.common.C.TIME_UNSET
                }
                val pr = Effects.createExperimentalSpeedChangingEffect(sp)
                a.add(pr.first); v.add(pr.second)
            }
            val vol = if (piece.kind == br.r21.studio.domain.PieceKind.FREEZE) 0f else cfg.originalVolume
            if ((cfg.audio == AudioMode.ORIGINAL || cfg.audio == AudioMode.MIX) && vol != 1f) {
                a.add(ChannelMixingAudioProcessor().apply { for (ch in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.create(ch, ch).scaleBy(vol)) })
            }
            return Pair(a, v)
        }

        val removeOriginal = cfg.audio == AudioMode.SILENT || cfg.audio == AudioMode.MUSIC || !info.hasAudio
        val items = pieces.map { piece ->
            val (ap, ve) = itemEffects(piece)
            val end = if (piece.kind == br.r21.studio.domain.PieceKind.FREEZE) piece.srcStart + br.r21.studio.domain.Timeline.FREEZE_CLIP_US else piece.srcEnd
            val mi = MediaItem.Builder().setUri(p.source)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(piece.srcStart).setEndPositionUs(end).build()).build()
            EditedMediaItem.Builder(mi).setRemoveAudio(cfg.audio == AudioMode.SILENT || cfg.audio == AudioMode.MUSIC).setEffects(Effects(ap, ve)).build()
        }
        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences.add(EditedMediaItemSequence.Builder(items).build())

        var wav: File? = null
        val sfxEvents = sfxPlan(cfg, info, pieces)
        if (cfg.audio == AudioMode.MUSIC || cfg.audio == AudioMode.MIX) {
            val style = cfg.music ?: cfg.preset(info).music
            wav = File(p.outFile.parentFile, p.outFile.nameWithoutExtension + "_trilha.wav")
            withContext(Dispatchers.Default) {
                Synth.renderWav(wav, clipDurSec, style, cfg.musicVolume.coerceIn(0f, 1f), sfxEvents, duckPlan(cfg, pieces))
            }
            sequences.add(EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build()).build())
        } else if (cfg.sfx && cfg.audio != AudioMode.SILENT) {
            wav = File(p.outFile.parentFile, p.outFile.nameWithoutExtension + "_sfx.wav")
            withContext(Dispatchers.Default) { Synth.renderWav(wav, clipDurSec, null, 0f, sfxEvents) }
            sequences.add(EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build()).build())
        }

        val composition = Composition.Builder(sequences)
            .setEffects(Effects(emptyList(), listOf<Effect>(OverlayEffect(listOf(SceneOverlay(renderer, outW, outH, pieces))))))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
        if (cfg.fpsCap > 0 && info.fps > cfg.fpsCap + 0.5f) note += " Limite de FPS aplicado ao codificador quando suportado."

        val bitrate = bitrateFor(outW, outH, if (cfg.fpsCap > 0) min(cfg.fpsCap.toFloat(), info.fps) else info.fps, cfg.quality, h265)
        val encoderFactory = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).setiFrameIntervalSeconds(1f).build())
            .setEnableFallback(true)
            .build()

        p.outFile.parentFile?.mkdirs()
        if (p.outFile.exists()) p.outFile.delete()
        val result = runTransformer(ctx, composition, encoderFactory, vMime, p.outFile, onProgress)
        try { wav?.delete() } catch (_: Exception) {}
        if (removeOriginal && cfg.audio == AudioMode.ORIGINAL && !info.hasAudio) note += " O vídeo original não tem áudio."
        return ExportOutcome(result.width, result.height, result.durationMs, p.outFile.length(), vMime, note.trim())
    }

    private suspend fun runTransformer(
        ctx: Context, composition: Composition, encoderFactory: DefaultEncoderFactory, vMime: String, out: File, onProgress: (Float) -> Unit,
    ): ExportResult = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont: CancellableContinuation<ExportResult> ->
            val handler = Handler(Looper.getMainLooper())
            val transformer = Transformer.Builder(ctx)
                .setVideoMimeType(vMime)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(exportResult) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                })
                .build()
            val holder = ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    if (!cont.isActive) return
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    handler.postDelayed(this, 500)
                }
            }
            cont.invokeOnCancellation { handler.post { try { transformer.cancel() } catch (_: Exception) {}; handler.removeCallbacks(poll) } }
            try {
                transformer.start(composition, out.absolutePath)
                handler.postDelayed(poll, 500)
            } catch (e: Exception) { if (cont.isActive) cont.resumeWithException(e) }
        }
    }

    private fun hasEncoder(mime: String): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }

    /** Efeitos sonoros sincronizados aos elementos gráficos (tempos no vídeo exportado). */
    fun sfxPlan(cfg: JobConfig, info: VideoInfo, pieces: List<br.r21.studio.domain.Piece>): List<SfxEvent> {
        if (!cfg.sfx) return emptyList()
        val preset = cfg.preset(info)
        val out = ArrayList<SfxEvent>()
        val introSec = cfg.introSec ?: preset.introSec
        val outroSec = cfg.outroSec ?: preset.outroSec
        val dur = br.r21.studio.domain.Timeline.outDuration(pieces) / 1e6f
        val hasIntro = (cfg.intro ?: preset.intro) >= 0 && introSec > 0f
        if (hasIntro) { out.add(SfxEvent(0.05f, Sfx.WHOOSH)); out.add(SfxEvent(introSec * 0.25f, Sfx.IMPACT, 0.8f)) }
        val short = dur < cfg.textStartSec + cfg.textExitBeforeEndSec + 2f
        val textStart = if (short) dur * 0.25f else cfg.textStartSec
        val textExit = if (short) dur * 0.8f else dur - cfg.textExitBeforeEndSec
        if (cfg.texts.top.isNotBlank()) { out.add(SfxEvent(textStart, Sfx.WHOOSH, 0.6f)); out.add(SfxEvent(textExit, Sfx.WHOOSH, 0.4f)) }
        if (cfg.plateMode != br.r21.studio.domain.PlateMode.OFF && cfg.plateFields.isNotEmpty()) out.add(SfxEvent(textStart + 0.15f, Sfx.CLICK, 0.7f))
        for (e in cfg.events) { val t = br.r21.studio.domain.Timeline.outTimeOf(pieces, e.tUs) / 1e6f; if (t in 0f..dur) { out.add(SfxEvent(max(0f, t - 0.3f), Sfx.RISER, 0.5f)); out.add(SfxEvent(t, Sfx.STAB, 0.8f)) } }
        if ((cfg.outro ?: preset.outro) >= 0 && outroSec > 0f) out.add(SfxEvent(dur - outroSec, Sfx.WHOOSH, 0.7f))
        return out
    }

    fun duckPlan(cfg: JobConfig, pieces: List<br.r21.studio.domain.Piece>): List<Pair<Float, Float>> =
        cfg.events.map { val t = br.r21.studio.domain.Timeline.outTimeOf(pieces, it.tUs) / 1e6f; Pair(t - 0.6f, t + 1.4f) }
}
