@file:OptIn(UnstableApi::class)

package br.r21.studio.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.GaussianBlurWithFrameOverlaid
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.VideoEncoderSettings
import br.r21.studio.audio.Sfx
import br.r21.studio.audio.Synth
import br.r21.studio.domain.AspectOpt
import br.r21.studio.domain.Framing
import br.r21.studio.domain.FramingPlan
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.MarkerMode
import br.r21.studio.domain.Modality
import br.r21.studio.domain.OutputSize
import br.r21.studio.domain.Piece
import br.r21.studio.domain.PieceKind
import br.r21.studio.domain.PlateMode
import br.r21.studio.domain.Quality
import br.r21.studio.domain.Texts
import br.r21.studio.domain.Track
import br.r21.studio.domain.VideoInfo
import br.r21.studio.graphics.SceneRenderer
import br.r21.studio.render.Exporter
import br.r21.studio.render.FramingMatrix
import br.r21.studio.tracking.VideoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.min

class ClipSource(val uri: Uri, val info: VideoInfo, val track: Track?)

class RenderSpec(
    val ctx: Context, val plan: EditPlan, val sources: Map<Long, ClipSource>, val settings: AutoSettings,
    val musicUri: Uri?, val introUri: Uri?, val outroUri: Uri?, val outFile: File, val workDir: File,
)

class RenderOutcome(val width: Int, val height: Int, val durationMs: Long, val sizeBytes: Long, val note: String, val peak: Float, val duckedFraction: Float, val plannedDurUs: Long)

/** Parte da linha do tempo de saída: corte do atleta, abertura do usuário ou encerramento do usuário. */
class RPiece(val kind: Int, val videoId: Long, val srcStart: Long, val srcEnd: Long, val speed: Float, val pieceKind: Int, val label: String, val outStart: Long, val outDur: Long, val uri: Uri? = null)

object PlanRenderer {
    const val CLIP = 0; const val INTRO = 1; const val OUTRO = 2
    private const val TRANSITION_US = 300_000L

    fun aspectOf(s: String): AspectOpt = when (s) { "16:9" -> AspectOpt.R16_9; "4:5" -> AspectOpt.R4_5; "1:1" -> AspectOpt.R1_1; else -> AspectOpt.R9_16 }

    /** Constrói a linha do tempo de saída (puro; testável). */
    fun buildPieces(plan: EditPlan, introDurUs: Long, outroDurUs: Long, introUri: Uri?, outroUri: Uri?): List<RPiece> {
        val out = ArrayList<RPiece>(); var t = 0L
        if (introUri != null && introDurUs > 0) { out.add(RPiece(INTRO, 0, 0, introDurUs, 1f, PieceKind.NORMAL, "", t, introDurUs, introUri)); t += introDurUs }
        for (s in plan.segments) {
            val d = s.outDurUs
            out.add(RPiece(CLIP, s.videoId, s.startUs, s.endUs, s.speed, if (s.replayOfPeak) PieceKind.REPLAY else if (s.speed < 1f) PieceKind.SLOW else PieceKind.NORMAL, s.label, t, d)); t += d
        }
        if (outroUri != null && outroDurUs > 0) out.add(RPiece(OUTRO, 0, 0, outroDurUs, 1f, PieceKind.NORMAL, "", t, outroDurUs, outroUri))
        return out
    }

    private fun clipCfg(s: AutoSettings): JobConfig {
        val mod = runCatching { Modality.valueOf(if (s.modality == "NEUTRO") "CAMPO" else s.modality) }.getOrDefault(Modality.CAMPO)
        return JobConfig(modality = mod, presetId = when (mod) { Modality.FUTSAL -> "fut_pro"; Modality.TREINO -> "esp_evol"; else -> "campo_pro" }, customPrimary = s.primaryColor,
            texts = Texts(name = s.athleteName, number = s.number), marker = MarkerMode.START_PLUS_DISCREET, foot = -1, plateMode = PlateMode.OFF, intro = -1, outro = -1, introSec = 0f, outroSec = 0f,
            safeZones = true, aspect = AspectOpt.R9_16)
    }

    private fun globalCfg(s: AutoSettings, hasIntroFile: Boolean, hasOutroFile: Boolean): JobConfig {
        val base = clipCfg(s)
        val introSec = if (hasIntroFile || s.introMode == "omit") 0f else if (s.introMode == "full") 1.8f else if (s.introMode == "short") 1.0f else 1.2f
        val outroSec = if (hasOutroFile || s.outroMode == "omit") 0f else if (s.outroMode == "full") 2.0f else if (s.outroMode == "short") 1.2f else 1.5f
        val fields = HashSet<String>().apply { add("name"); if (s.number.isNotBlank()) add("number"); if (s.foot.isNotBlank() && s.showLabels && false) add("foot") }
        return base.copy(texts = Texts(name = s.athleteName, number = s.number, club = s.clubFor(s.modality), social = s.socialFor(s.modality)), plateFields = fields, plateMode = PlateMode.FIXED,
            intro = if (introSec > 0f) null else -1, outro = if (outroSec > 0f) null else -1, introSec = introSec, outroSec = outroSec, marker = MarkerMode.OFF)
    }

    private class PlanOverlay(
        val pieces: List<RPiece>, val clipRenderers: Map<Long, SceneRenderer>, val global: SceneRenderer, val w: Int, val h: Int,
    ) : BitmapOverlay() {
        private val ring = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
        private val canvases = Array(3) { Canvas(ring[it]) }
        private val empty = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private var idx = 0
        private val starts = LongArray(pieces.size) { pieces[it].outStart }
        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            idx = (idx + 1) % 3
            val bmp = ring[idx]; bmp.eraseColor(0); val c = canvases[idx]
            val t = presentationTimeUs
            var pi = starts.indexOfLast { it <= t }.coerceAtLeast(0)
            val p = pieces[pi]; val local = t - p.outStart
            var drew = false
            if (p.kind == CLIP) {
                val r = clipRenderers[p.videoId]
                if (r != null) drew = r.draw(c, w, h, p.srcStart + (local * p.speed).toLong(), local, p.pieceKind, doClip = true, doGlobal = false, markerRelUs = local) or drew
                if (p.label.isNotBlank()) drew = global.drawLabel(c, w, h, p.label, local / 1e6f - 0.15f) or drew
            }
            drew = global.draw(c, w, h, 0, t, 0, doClip = false, doGlobal = true) or drew
            // transição na emenda (início desta peça) e na próxima
            fun trans(boundary: Long, into: RPiece, from: RPiece?) {
                if (into.kind != CLIP || into.pieceKind == PieceKind.REPLAY || from == null || from.pieceKind == PieceKind.REPLAY) return
                val pr = (t - (boundary - TRANSITION_US / 2)).toFloat() / TRANSITION_US
                if (pr in 0f..1f) drew = global.drawTransition(c, w, h, pr) or drew
            }
            if (pi > 0) trans(p.outStart, p, pieces[pi - 1])
            if (pi + 1 < pieces.size) trans(pieces[pi + 1].outStart, pieces[pi + 1], p)
            return if (drew) bmp else empty
        }
    }

    suspend fun render(spec: RenderSpec, onProgress: (Float, String) -> Unit): RenderOutcome {
        val ctx = spec.ctx.applicationContext; val plan = spec.plan; val s = spec.settings
        var note = ""
        val firstInfo = spec.sources.values.first().info
        val aspect = aspectOf(plan.aspect)
        val h265 = false
        val vMime = androidx.media3.common.MimeTypes.VIDEO_H264
        val reqH = Exporter.pickHeight(s.resolutionH, vMime, aspect, firstInfo)
        if (reqH < s.resolutionH) note += " Resolução reduzida para ${reqH * 9 / 16}p (limite do codificador)."
        val (outW, outH) = OutputSize.compute(firstInfo, aspect, reqH)
        val outAspect = outW.toFloat() / outH

        val introDur = spec.introUri?.let { u -> VideoProbe.probe(ctx, u)?.durationUs?.coerceAtMost(if (s.introMode == "short") 3_000_000L else 8_000_000L) } ?: 0L
        val outroDur = spec.outroUri?.let { u -> VideoProbe.probe(ctx, u)?.durationUs?.coerceAtMost(if (s.outroMode == "short") 3_000_000L else 8_000_000L) } ?: 0L
        val pieces = buildPieces(plan, introDur, outroDur, spec.introUri.takeIf { introDur > 0 }, spec.outroUri.takeIf { outroDur > 0 })
        val totalOut = pieces.sumOf { it.outDur }

        return try { run(spec, pieces, totalOut, outW, outH, outAspect, vMime, Framing.FIT_BLUR, note, onProgress) }
        catch (e: ExportException) {
            run(spec, pieces, totalOut, outW, outH, outAspect, vMime, Framing.FIT_GRAPHIC, "$note Fundo desfocado indisponível neste aparelho; usado fundo gráfico.", onProgress)
        }
    }

    private suspend fun run(spec: RenderSpec, pieces: List<RPiece>, totalOut: Long, outW: Int, outH: Int, outAspect: Float, vMime: String, blurMode: Framing, note0: String, onProgress: (Float, String) -> Unit): RenderOutcome {
        val ctx = spec.ctx.applicationContext; val s = spec.settings
        var note = note0
        // renderizadores por fonte
        val ccfg = clipCfg(s)
        val renderers = HashMap<Long, SceneRenderer>(); val plans = HashMap<Long, FramingPlan>()
        for ((id, src) in spec.sources) {
            val fr = if (kotlin.math.abs(src.info.aspect - outAspect) < 0.03f) Framing.ORIGINAL else blurMode
            val fp = FramingPlan(src.info, fr, outAspect, src.track, 1.25f)
            plans[id] = fp
            renderers[id] = SceneRenderer(ccfg, src.info, src.track, fp, 0, src.info.durationUs)
        }
        val gcfg = globalCfg(s, pieces.any { it.kind == INTRO }, pieces.any { it.kind == OUTRO })
        val first = spec.sources.values.first()
        val global = SceneRenderer(gcfg, first.info, null, FramingPlan(first.info, Framing.ORIGINAL, outAspect, null), 0, totalOut, listOf(Piece(0, totalOut, 1f, 0, totalOut)))

        // ---- áudio: mixagem própria (original por corte + música com ducking + efeitos) ----
        onProgress(0.02f, "Mixando áudio")
        val wav = File(spec.workDir, "mix_${System.nanoTime()}.wav")
        val audio = withContext(Dispatchers.Default) { mixAudio(ctx, spec, pieces, totalOut, wav) }

        // ---- vídeo ----
        val items = pieces.map { p ->
            val eff = ArrayList<Effect>()
            val uri: Uri; val a: Long; val b: Long
            if (p.kind == CLIP) {
                val src = spec.sources[p.videoId]!!
                uri = src.uri; a = p.srcStart; b = p.srcEnd
                val fp = plans[p.videoId]!!
                if (fp.mode == Framing.FIT_BLUR) {
                    eff.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_STRETCH_TO_FIT))
                    val sa = src.info.aspect
                    val (sx, sy) = if (sa >= outAspect) Pair(1f, outAspect / sa) else Pair(sa / outAspect, 1f)
                    eff.add(GaussianBlurWithFrameOverlaid(18f, sx, sy))
                } else {
                    eff.add(FramingMatrix(fp, 0L))
                    eff.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_STRETCH_TO_FIT))
                }
                if (p.speed != 1f) eff.add(SpeedChangeEffect(p.speed))
            } else {
                uri = p.uri!!; a = 0; b = p.srcEnd
                eff.add(Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            }
            val mi = MediaItem.Builder().setUri(uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(a).setEndPositionUs(b).build()).build()
            EditedMediaItem.Builder(mi).setRemoveAudio(true).setEffects(Effects(emptyList(), eff)).build()
        }
        val seqs = listOf(EditedMediaItemSequence.Builder(items).build(), EditedMediaItemSequence.Builder(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build()).build())
        val overlay = PlanOverlay(pieces, renderers, global, outW, outH)
        val comp = Composition.Builder(seqs)
            .setEffects(Effects(emptyList(), listOf<Effect>(OverlayEffect(listOf(overlay)))))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL).build()
        val q = runCatching { Quality.valueOf(s.quality) }.getOrDefault(Quality.AUTOMATICA)
        val fps = pieces.filter { it.kind == CLIP }.mapNotNull { spec.sources[it.videoId]?.info?.fps }.minOrNull() ?: 30f
        val enc = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(Exporter.bitrateFor(outW, outH, fps, q, false)).setiFrameIntervalSeconds(1f).build())
            .setEnableFallback(true).build()
        spec.outFile.parentFile?.mkdirs(); if (spec.outFile.exists()) spec.outFile.delete()
        val res = try { Exporter.runTransformer(ctx, comp, enc, vMime, spec.outFile) { p -> onProgress(0.05f + 0.95f * p, "Renderizando") } } finally { try { wav.delete() } catch (_: Exception) {} }
        return RenderOutcome(res.width, res.height, res.durationMs, spec.outFile.length(), note.trim(), audio.first, audio.second, totalOut)
    }

    /** Mixagem em janelas (memória limitada). Retorna (pico, fração com ducking). */
    private fun mixAudio(ctx: Context, spec: RenderSpec, pieces: List<RPiece>, totalOut: Long, wav: File): Pair<Float, Float> {
        val s = spec.settings; val plan = spec.plan
        wav.parentFile?.mkdirs()
        var peak = 0f; var ducked = 0f; var norm: Float? = null; var windows = 0
        RandomAccessFile(wav, "rw").use { raf ->
            raf.setLength(0); raf.write(ByteArray(44))
            // janelas = grupos de peças consecutivas de até ~25 s de saída
            var i = 0; var written = 0L
            while (i < pieces.size) {
                var j = i; var dur = 0L
                while (j < pieces.size && (dur == 0L || dur + pieces[j].outDur <= 25_000_000L)) { dur += pieces[j].outDur; j++ }
                val wStart = pieces[i].outStart
                val orig = ArrayList<AudioPlacement>(); val fx = ArrayList<AudioPlacement>()
                for (k in i until j) {
                    val p = pieces[k]
                    val at = (p.outStart - wStart) / 1e6f
                    if (p.kind == CLIP) {
                        val src = spec.sources[p.videoId]
                        if (s.preserveAmbient && p.speed == 1f && src != null && src.info.hasAudio) {
                            val pcm = AudioDecoder.decode(ctx, src.uri, p.srcStart, p.srcEnd)
                            if (pcm.hadAudio && pcm.data.isNotEmpty()) orig.add(AudioPlacement(pcm.data, at, 1f, 0.05f, 0.05f))
                        }
                        if (k > i || p.outStart > 0) fx.add(sfx(Sfx.WHOOSH, at - 0.12f, 0.6f))
                    } else if (p.uri != null) {
                        val pcm = AudioDecoder.decode(ctx, p.uri, 0, p.srcEnd)
                        if (pcm.hadAudio && pcm.data.isNotEmpty()) orig.add(AudioPlacement(pcm.data, at, 1f, 0.1f, 0.3f))
                    }
                }
                if (i == 0) fx.add(sfx(Sfx.IMPACT, 0.05f, 0.7f))
                val wDurSec = dur / 1e6f
                var music: AudioPlacement? = null
                val m = plan.music
                if (m != null && spec.musicUri != null && s.musicEnabled) {
                    val mStart = ((m.startSec + wStart / 1e6f) * 1e6f).toLong()
                    val pcm = AudioDecoder.decode(ctx, spec.musicUri, mStart, mStart + (wDurSec * 1e6f).toLong() + 200_000L)
                    if (pcm.hadAudio && pcm.data.isNotEmpty()) music = AudioPlacement(pcm.data, 0f, m.gain, if (i == 0) 0.6f else 0f, if (j >= pieces.size) 1.5f else 0f)
                }
                val r = AudioMix.mix(wDurSec, orig, music, fx, normOverride = norm)
                if (norm == null && music != null) norm = r.norm
                peak = max(peak, r.peak); ducked += r.duckedFraction * wDurSec; windows++
                val bb = java.nio.ByteBuffer.allocate(r.pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN); r.pcm.forEach { bb.putShort(it) }
                raf.write(bb.array()); written += r.pcm.size / 2
                i = j
            }
            val dataLen = (written * 4).toInt()
            raf.seek(0)
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + dataLen); h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(2)
            h.putInt(44100); h.putInt(44100 * 4); h.putShort(4); h.putShort(16); h.put("data".toByteArray()); h.putInt(dataLen)
            raf.write(h.array())
        }
        return Pair(peak, if (totalOut > 0) ducked / (totalOut / 1e6f) else 0f)
    }

    private fun sfx(kind: Sfx, atSec: Float, gain: Float): AudioPlacement {
        val n = (1.1f * 44100).toInt()
        val pcm = ShortArray(n * 2)
        for (i in 0 until n) { val v = (Synth.sfx(kind, i / 44100f, i.toLong()) * 0.7f * 32767f).toInt().coerceIn(-32767, 32767).toShort(); pcm[2 * i] = v; pcm[2 * i + 1] = v }
        return AudioPlacement(pcm, max(0f, atSec), gain, 0.005f, 0.05f)
    }

    @Suppress("unused") private fun unused() = min(1, 2)
}
