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
    data class Seed(val tUs: Long, val box: NBox, val score: Float, val margin: Float)

    fun cacheKey(uri: String, size: Long, durUs: Long, refsHash: String, perfTag: String): String =
        MessageDigest.getInstance("SHA-1").digest("$uri|$size|$durUs|$refsHash|$perfTag|v$TRACKER_ENGINE_VERSION|a1".toByteArray()).joinToString("") { "%02x".format(it) }

    fun analyze(
        videoId: Long, uri: Uri, refs: List<Appearance>, perf: Int, onProgress: (Float, String) -> Unit, cancelled: () -> Boolean,
    ): VideoAnalysis {
        val info = VideoProbe.probe(ctx, uri) ?: throw IllegalStateException("Vídeo ilegível ou formato não suportado.")
        val analysisLong = if (perf == 0) 480 else if (perf == 2) 800 else 640
        val src = MediaFrameSource(ctx, uri, info, analysisLong)
        val warnings = ArrayList<String>()
        val dur = info.durationUs
        if (refs.isEmpty()) throw IllegalStateException("Cadastre ao menos uma referência do atleta (uniforme) em Edição Autônoma → Atleta.")

        // ---- 1) varredura de sementes ----
        val scanEvery = if (dur > 120_000_000L) 1_500_000L else 1_000_000L
        val seeds = ArrayList<Seed>(); val quality = ArrayList<QSample>()
        var next = 0L; var ambiguous = 0; var scanned = 0
        src.frames(0, dur) { f ->
            if (cancelled()) throw CancelledException()
            if (f.ptsUs >= next) {
                next = f.ptsUs + scanEvery; scanned++
                quality.add(QSample(f.ptsUs, sharpness(f), brightness(f)))
                val dets = detector.detectFull(f).filter { it.score >= 0.45f && it.box.h * f.h >= 24f }
                val scored = dets.map { d -> val p = floatArrayOf(d.box.l * f.w, d.box.t * f.h, d.box.r * f.w, d.box.b * f.h); val a = Appearance.from(f, p[0], p[1], p[2], p[3]); Triple(d, refs.maxOf { it.similarity(a) }, refs.maxOf { it.torsoSim(a) }) }
                    .filter { it.third >= 0.5f }.sortedByDescending { it.second }
                if (scored.isNotEmpty() && scored[0].second >= 0.62f) {
                    val second = scored.drop(1).firstOrNull { it.first.box.iou(scored[0].first.box) < 0.4f }
                    val margin = scored[0].second - (second?.second ?: 0f)
                    if (second != null && margin < 0.05f) ambiguous++ else seeds.add(Seed(f.ptsUs, scored[0].first.box, scored[0].second, margin))
                }
                onProgress(0.30f * f.ptsUs / dur, "Procurando o atleta ($scanned amostras)")
            }
            true
        }
        if (ambiguous > 0) warnings.add("Uniforme muito parecido com o de outro jogador em $ambiguous amostras: essas amostras foram ignoradas para não identificar a pessoa errada.")
        if (seeds.isEmpty()) {
            warnings.add("O atleta não foi identificado com confiança neste vídeo (nenhuma pessoa combinou com as referências).")
            return finish(videoId, info, Track(emptyList(), LongArray(0), TRACKER_ENGINE_VERSION, info.frameUs), emptyList(), emptyList(), quality, warnings, 0, ambiguous)
        }

        // ---- 2) rastreamento: melhor semente em todo o vídeo, depois lacunas ----
        val tcfg = TrackConfig(detEvery = if (perf == 0) 5 else if (perf == 2) 2 else 3)
        val balls = ArrayList<BallSample>(); val cam = ArrayList<CamSample>(); val tracks = ArrayList<Track>()
        fun run(seed: Seed, a: Long, b: Long, p0: Float, p1: Float): Track {
            val pipe = TrackingPipeline(src, TrackerConfig(), 1) { TargetTracker(detector, tcfg) }
            val t = pipe.run(seed.tUs, seed.box, { p -> onProgress(p0 + (p1 - p0) * p, "Rastreando o atleta") }, cancelled, a, b)
            balls.addAll(pipe.balls); cam.addAll(pipe.camera); return t
        }
        val best = seeds.maxByOrNull { it.score + it.margin }!!
        var merged = run(best, 0, dur, 0.30f, 0.75f)
        tracks.add(merged)
        var runs = 0
        while (runs < 5) {
            val gaps = hiddenIntervals(merged, dur).filter { it[1] - it[0] >= 3_000_000L }
            var progressed = false
            for (g in gaps) {
                val s = seeds.filter { it.tUs in g[0]..g[1] && it.score >= 0.64f }.maxByOrNull { it.score + it.margin } ?: continue
                val t = run(s, g[0], g[1], 0.75f, 0.85f); merged = mergeTracks(merged, t, g[0], g[1]); runs++; progressed = true
                if (runs >= 5) break
            }
            if (!progressed) break
        }
        onProgress(0.88f, "Calculando lances")
        return finish(videoId, info, merged, cam, balls, quality, warnings, seeds.size, ambiguous)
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
