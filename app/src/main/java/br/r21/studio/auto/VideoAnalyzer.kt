package br.r21.studio.auto

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import br.r21.studio.domain.NBox
import br.r21.studio.domain.Origin
import br.r21.studio.domain.Track
import br.r21.studio.domain.TrackSample
import br.r21.studio.domain.VideoInfo
import br.r21.studio.tracking.Appearance
import br.r21.studio.tracking.Detection
import br.r21.studio.tracking.FrameConvert
import br.r21.studio.tracking.FrameSource
import br.r21.studio.tracking.MediaFrameSource
import br.r21.studio.tracking.PersonDetector
import br.r21.studio.tracking.TRACKER_ENGINE_VERSION
import br.r21.studio.tracking.TargetTracker
import br.r21.studio.tracking.TrackConfig
import br.r21.studio.tracking.TrackStore
import br.r21.studio.tracking.TrackerConfig
import br.r21.studio.tracking.TrackingPipeline
import br.r21.studio.tracking.VideoProbe
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.max

/** Resultado da análise de um vídeo: trilha do atleta, sinais e momentos ranqueados. Tudo local e em cache. */
class VideoAnalysis(
    val videoId: Long, val info: VideoInfo, val signals: VideoSignals, val moments: List<Moment>,
    val warnings: List<String>, val coverage: Float, val seedsFound: Int, val ambiguousSeeds: Int, val stats: Map<String, Float>,
)

/**
 * Pipeline do vídeo: (1) varredura com o detector de pessoas (YOLOX) casando a aparência do UNIFORME com as referências do
 * atleta (sem rosto/biometria); (2) rastreamento a partir da melhor semente e, depois, em lacunas com novas sementes;
 * (3) sinais de câmera/bola/qualidade; (4) detecção e ranqueamento de momentos. Se a identidade for incerta, não afirma.
 */
class VideoAnalyzer(private val ctx: Context, private val detector: PersonDetector) {
    @Suppress("unused") private val unusedSeed = 0
    data class Seed(val tUs: Long, val box: NBox, val score: Float, val margin: Float)

    fun cacheKey(uri: String, size: Long, durUs: Long, refsHash: String, perfTag: String, seedsHash: String = ""): String =
        MessageDigest.getInstance("SHA-1").digest("$uri|$size|$durUs|$refsHash|$perfTag|$seedsHash|v$TRACKER_ENGINE_VERSION|a2".toByteArray()).joinToString("") { "%02x".format(it) }

    fun analyze(
        videoId: Long, uri: Uri, refs: List<Appearance>, perf: Int, onProgress: (Float, String) -> Unit, cancelled: () -> Boolean,
        seeds: List<br.r21.studio.domain.SeedMark> = emptyList(), useEmbeddings: Boolean = false,
    ): VideoAnalysis {
        val info = VideoProbe.probe(ctx, uri) ?: throw IllegalStateException("Vídeo ilegível ou formato não suportado.")
        if (refs.isEmpty() && seeds.isEmpty()) throw IllegalStateException("Marque o atleta no vídeo (botão 'Marcar atleta') ou cadastre uma referência do uniforme em Edição Autônoma → Atleta.")
        // velocidade: só ~10 quadros/s são decodificados/convertidos e analisados (o resto é interpolado depois)
        val (analysisLong, stride) = when (perf) { 0 -> Pair(480, 4); 2 -> Pair(800, 2); else -> Pair(640, 3) }
        val src = MediaFrameSource(ctx, uri, info, analysisLong, stride)
        val warnings = ArrayList<String>()
        val quality = ArrayList<QSample>()
        var qi = 0
        val emb = if (useEmbeddings) br.r21.studio.tracking.Embedders.get(ctx) else null
        val gal = if (emb != null) br.r21.studio.tracking.AthleteGallery.load(ctx) else emptyList()
        val created = ArrayList<TargetTracker>()
        val pipe = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(detector, TrackConfig(detEvery = if (perf == 0) 2 else 1), emb, gal).also { created.add(it) } }
        pipe.frameObserver = { f -> if (qi++ % 5 == 0) quality.add(QSample(f.ptsUs, sharpness(f), brightness(f))) }
        val t0 = System.currentTimeMillis()
        val track = if (seeds.isNotEmpty()) pipe.runSeeds(seeds.map { Pair(it.tUs, it.box) }, { p -> onProgress(0.88f * p, "Rastreando o atleta") }, cancelled)
                    else pipe.runFromReferences(refs, { p -> onProgress(0.88f * p, "Rastreando o atleta") }, cancelled)
        if (seeds.isNotEmpty()) warnings.add("Rastreio a partir de ${seeds.size} ponto(s) marcado(s) por você.")
        val seconds = (System.currentTimeMillis() - t0) / 1000f
        if (emb != null && seeds.isNotEmpty()) br.r21.studio.tracking.AthleteGallery.addAll(ctx, created.flatMap { it.learnedGallery })
        if (track.visibleFraction < 0.02f) warnings.add(if (seeds.isEmpty()) "O atleta não foi encontrado: nenhuma pessoa combinou com as referências de uniforme (ex.: outra luz/uniforme). Use 'Marcar atleta' neste vídeo." else "O atleta não foi seguido a partir dos pontos marcados; marque mais pontos (um por corte).")
        pipe.stats.takeIf { it.isNotEmpty() }?.let { st -> warnings.add("Diagnóstico do rastreio: " + st.entries.joinToString(", ") { "${it.key}=${it.value}" }) }
        warnings.add("Análise: %.0f s para %.0f s de vídeo (%d quadros/s analisados).".format(seconds, info.durationUs / 1e6f, (1_000_000L / src.effectiveFrameUs).toInt()))
        onProgress(0.9f, "Calculando lances")
        return finish(videoId, info, track, pipe.camera, pipe.balls, quality, warnings, if (track.visibleFraction > 0.02f) 1 else 0, 0)
    }

    private fun finish(id: Long, info: VideoInfo, track: Track, cam: List<CamSample>, balls: List<BallSample>, q: List<QSample>, warnings: ArrayList<String>, seeds: Int, amb: Int): VideoAnalysis {
        val sig = VideoSignals(id, info.durationUs, info.aspect, track, cam.sortedBy { it.ptsUs }, balls.sortedBy { it.ptsUs }, q)
        val moments = MomentDetector.detect(sig)
        val cov = track.visibleFraction
        if (track.samples.isNotEmpty() && cov < 0.15f) warnings.add("O atleta aparece em menos de 15% do vídeo.")
        return VideoAnalysis(id, info, sig, moments, warnings, cov, seeds, amb, mapOf("moments" to moments.size.toFloat(), "balls" to balls.size.toFloat()))
    }

    private fun hiddenIntervals(t: Track, dur: Long): List<LongArray> {
        val out = ArrayList<LongArray>(); var start = 0L
        for (s in t.samples) { if (s.visible && s.alpha > 0.5f) { if (s.ptsUs - start > 0) out.add(longArrayOf(start, s.ptsUs)); start = s.ptsUs } }
        if (dur - start > 0) out.add(longArrayOf(start, dur))
        return out
    }

    /** Substitui, dentro do intervalo, as amostras ocultas do trilho base pelas visíveis do novo (nunca cria ambiguidade). */
    fun mergeTracks(base: Track, add: Track, a: Long, b: Long): Track {
        val keep = base.samples.filter { it.ptsUs < a || it.ptsUs > b || it.visible }
        val extra = add.samples.filter { it.ptsUs in a..b && it.visible && keep.none { k -> k.visible && kotlin.math.abs(k.ptsUs - it.ptsUs) < base.frameUs } }
        val hidden = base.samples.filter { it.ptsUs in a..b && !it.visible && extra.none { e -> kotlin.math.abs(e.ptsUs - it.ptsUs) < base.frameUs } }
        return Track((keep + extra + hidden).sortedBy { it.ptsUs }, (base.cutsUs + add.cutsUs).distinct().sorted().toLongArray(), base.engineVersion, base.frameUs)
    }

    private fun sharpness(f: br.r21.studio.tracking.AFrame): Float {
        var s = 0.0; var s2 = 0.0; var n = 0
        var y = 2
        while (y < f.h - 2) { var x = 2; while (x < f.w - 2) {
            val i = y * f.w + x
            val l = 4 * (f.y[i].toInt() and 0xFF) - (f.y[i - 1].toInt() and 0xFF) - (f.y[i + 1].toInt() and 0xFF) - (f.y[i - f.w].toInt() and 0xFF) - (f.y[i + f.w].toInt() and 0xFF)
            s += l; s2 += l.toDouble() * l; n++; x += 3 }; y += 3 }
        val v = (s2 / max(1, n) - (s / max(1, n)) * (s / max(1, n))).toFloat()
        return (v / 700f).coerceIn(0f, 1f)
    }

    private fun brightness(f: br.r21.studio.tracking.AFrame): Float { var s = 0L; var i = 0; while (i < f.y.size) { s += f.y[i].toInt() and 0xFF; i += 17 }; return s.toFloat() / (f.y.size / 17 + 1) / 255f }

    class CancelledException : RuntimeException()

    companion object {
        /** Aparência de referência a partir de um quadro e caixa normalizada (bitmap em pé). */
        fun appearanceFrom(bmp: Bitmap, box: NBox): Appearance {
            val f = FrameConvert.fromBitmap(bmp, 0, 640)
            return Appearance.from(f, box.l * f.w, box.t * f.h, box.r * f.w, box.b * f.h)
        }
        /** Aparência de referência pelo MESMO caminho de decodificação usado na análise (cores consistentes). */
        fun appearanceAt(ctx: Context, uri: Uri, tUs: Long, box: NBox): Appearance? {
            val info = VideoProbe.probe(ctx, uri) ?: return null
            var out: Appearance? = null
            MediaFrameSource(ctx, uri, info, 640, 1).frames(tUs, tUs + 600_000L) { f -> out = Appearance.from(f, box.l * f.w, box.t * f.h, box.r * f.w, box.b * f.h); false }
            return out
        }
        fun grab(ctx: Context, uri: Uri, tUs: Long): Bitmap? {
            val m = MediaMetadataRetriever()
            return try { m.setDataSource(ctx, uri); m.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST) } catch (_: Exception) { null } finally { try { m.release() } catch (_: Exception) {} }
        }
        fun floatsToBytes(a: FloatArray): ByteArray { val bb = java.nio.ByteBuffer.allocate(a.size * 4); a.forEach { bb.putFloat(it) }; return bb.array() }
        fun bytesToFloats(b: ByteArray): FloatArray { val bb = java.nio.ByteBuffer.wrap(b); return FloatArray(b.size / 4) { bb.float } }
    }
}

/** Persistência da análise (cache): trilha + sinais + momentos. Permite regenerar com outro estilo/música sem repetir a IA. */
object AnalysisStore {
    fun save(dir: File, key: String, a: VideoAnalysis) {
        dir.mkdirs()
        TrackStore.write(a.signals.track, File(dir, "$key.trk"))
        DataOutputStream(File(dir, "$key.sig").outputStream().buffered()).use { o ->
            o.writeInt(a.signals.camera.size); a.signals.camera.forEach { o.writeLong(it.ptsUs); o.writeFloat(it.dx); o.writeFloat(it.dy) }
            o.writeInt(a.signals.ball.size); a.signals.ball.forEach { o.writeLong(it.ptsUs); o.writeFloat(it.box.l); o.writeFloat(it.box.t); o.writeFloat(it.box.r); o.writeFloat(it.box.b); o.writeFloat(it.conf) }
            o.writeInt(a.signals.quality.size); a.signals.quality.forEach { o.writeLong(it.ptsUs); o.writeFloat(it.sharp); o.writeFloat(it.bright) }
        }
        File(dir, "$key.json").writeText(JSONObject().put("videoId", a.videoId).put("w", a.info.width).put("h", a.info.height).put("rot", a.info.rotation).put("dur", a.info.durationUs).put("fps", a.info.fps.toDouble())
            .put("audio", a.info.hasAudio).put("mime", a.info.mime).put("size", a.info.sizeBytes).put("coverage", a.coverage.toDouble()).put("seeds", a.seedsFound).put("amb", a.ambiguousSeeds)
            .put("warnings", JSONArray(a.warnings)).put("moments", JSONArray().apply { a.moments.forEach { put(it.toJson()) } }).toString())
    }

    fun load(dir: File, key: String, videoId: Long): VideoAnalysis? = try {
        val j = JSONObject(File(dir, "$key.json").readText())
        val track = TrackStore.read(File(dir, "$key.trk")) ?: return null
        val cam = ArrayList<CamSample>(); val ball = ArrayList<BallSample>(); val q = ArrayList<QSample>()
        DataInputStream(File(dir, "$key.sig").inputStream().buffered()).use { i ->
            repeat(i.readInt()) { cam.add(CamSample(i.readLong(), i.readFloat(), i.readFloat())) }
            repeat(i.readInt()) { ball.add(BallSample(i.readLong(), NBox(i.readFloat(), i.readFloat(), i.readFloat(), i.readFloat()), i.readFloat())) }
            repeat(i.readInt()) { q.add(QSample(i.readLong(), i.readFloat(), i.readFloat())) }
        }
        val info = VideoInfo(j.getInt("w"), j.getInt("h"), j.getInt("rot"), j.getLong("dur"), j.getDouble("fps").toFloat(), j.getBoolean("audio"), j.getString("mime"), j.getLong("size"))
        val ms = j.getJSONArray("moments"); val moments = (0 until ms.length()).map { Moment.fromJson(ms.getJSONObject(it)).copy(videoId = videoId) }
        val w = j.getJSONArray("warnings")
        VideoAnalysis(videoId, info, VideoSignals(videoId, info.durationUs, info.aspect, track, cam, ball, q), moments, (0 until w.length()).map { w.getString(it) }, j.getDouble("coverage").toFloat(), j.getInt("seeds"), j.getInt("amb"), emptyMap())
    } catch (_: Exception) { null }
}
