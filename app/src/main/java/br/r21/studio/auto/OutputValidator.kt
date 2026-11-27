package br.r21.studio.auto

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** Revisão do arquivo final: lê o MP4 exportado (decodificação real) e confere o que o plano prometeu. */
class ValidationReport(val ok: Boolean, val issues: List<Issue>, val metrics: Map<String, String>) {
    fun toJson(): String = JSONObject().put("ok", ok).put("issues", JSONArray().apply { issues.forEach { put(JSONObject().put("error", it.error).put("msg", it.message)) } })
        .put("metrics", JSONObject().apply { metrics.forEach { (k, v) -> put(k, v) } }).toString()
    companion object {
        fun fromJson(s: String): ValidationReport? = try {
            val o = JSONObject(s); val a = o.getJSONArray("issues"); val m = o.getJSONObject("metrics")
            ValidationReport(o.getBoolean("ok"), (0 until a.length()).map { Issue(a.getJSONObject(it).getBoolean("error"), a.getJSONObject(it).getString("msg")) }, m.keys().asSequence().associateWith { m.getString(it) })
        } catch (_: Exception) { null }
    }
}

object OutputValidator {
    fun validate(ctx: Context, file: File, uri: Uri?, expectedDurUs: Long, expectedW: Int, expectedH: Int, expectAudio: Boolean, mixPeak: Float, sourceHint: String = ""): ValidationReport {
        val issues = ArrayList<Issue>(); val m = LinkedHashMap<String, String>()
        if (!file.exists() || file.length() < 10_000) return ValidationReport(false, listOf(Issue(true, "Arquivo exportado ausente ou vazio.")), m)
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(file.absolutePath)
            val dur = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dw = if (rot == 90 || rot == 270) h else w; val dh = if (rot == 90 || rot == 270) w else h
            m["duração"] = "%.2f s (plano %.2f s)".format(dur / 1e6, expectedDurUs / 1e6); m["resolução"] = "${dw}x$dh"
            if (dur <= 0) issues.add(Issue(true, "Duração ilegível: arquivo possivelmente corrompido."))
            else if (abs(dur - expectedDurUs) > max(400_000L, expectedDurUs / 40)) issues.add(Issue(false, "Duração (%.2f s) difere do plano (%.2f s).".format(dur / 1e6, expectedDurUs / 1e6)))
            if (abs(dw - expectedW) > 2 || abs(dh - expectedH) > 2) issues.add(Issue(false, "Resolução ${dw}x$dh difere da esperada ${expectedW}x$expectedH (codificador do aparelho)."))
            // tracks
            val ex = MediaExtractor(); var hasV = false; var hasA = false; var fps = 0f
            try { ex.setDataSource(file.absolutePath); for (i in 0 until ex.trackCount) { val f = ex.getTrackFormat(i); val mime = f.getString(MediaFormat.KEY_MIME) ?: ""; if (mime.startsWith("video/")) { hasV = true; if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) fps = f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() } else if (mime.startsWith("audio/")) hasA = true } } finally { ex.release() }
            m["fps"] = "%.0f".format(fps); m["áudio"] = if (hasA) "presente" else "ausente"
            if (!hasV) issues.add(Issue(true, "Sem trilha de vídeo."))
            if (expectAudio && !hasA) issues.add(Issue(true, "Sem trilha de áudio, mas o plano previa áudio."))
            // quadros pretos inesperados (amostragem de 10 pontos, ignorando bordas)
            if (dur > 2_000_000) {
                var black = 0; val n = 10
                for (i in 1..n) {
                    val t = (dur * i / (n + 1))
                    val bmp = mmr.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, 64, 64) ?: continue
                    var s = 0L; val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    for (c in px) s += ((c shr 16 and 0xFF) * 3 + (c shr 8 and 0xFF) * 6 + (c and 0xFF)) / 10
                    if (s / px.size < 6) black++; bmp.recycle()
                }
                m["quadros pretos"] = "$black/10 amostras"
                if (black >= 2) issues.add(Issue(false, "$black de 10 amostras estão praticamente pretas (possível falha de decodificação ou transição longa)."))
            }
            // áudio: silêncio e clipping reais, decodificando o MP4 final
            if (hasA) {
                val pcm = AudioDecoder.decode(ctx, Uri.fromFile(file), 0, dur + 1_000_000, 44100 * 60 * 10)
                if (pcm.hadAudio && pcm.data.isNotEmpty()) {
                    var clip = 0L; var pk = 0; var silentWin = 0; var wins = 0
                    val win = 44100
                    var i = 0
                    while (i + win * 2 <= pcm.data.size) { var s = 0.0; for (k in i until i + win * 2) { val v = pcm.data[k].toInt(); s += v.toDouble() * v; if (abs(v) >= 32000) clip++; pk = maxOf(pk, abs(v)) }; if (kotlin.math.sqrt(s / (win * 2)) < 60) silentWin++; wins++; i += win * 2 }
                    m["pico de áudio"] = "%.2f".format(pk / 32768f); m["janelas silenciosas"] = "$silentWin/$wins"
                    if (clip > pcm.data.size * 0.002) issues.add(Issue(false, "Áudio com possível clipping (${clip} amostras no limite)."))
                    if (wins > 0 && silentWin == wins) issues.add(Issue(false, "Áudio totalmente silencioso."))
                } else issues.add(Issue(false, "Não foi possível decodificar o áudio do arquivo final para revisão."))
            }
            m["pico da mixagem"] = "%.2f".format(mixPeak)
            if (sourceHint.isNotBlank()) m["nota"] = sourceHint
        } catch (e: Exception) {
            issues.add(Issue(true, "Falha ao revisar o arquivo: ${e.message}"))
        } finally { try { mmr.release() } catch (_: Exception) {} }
        return ValidationReport(issues.none { it.error }, issues, m)
    }
    private fun maxOf(a: Int, b: Int) = if (a > b) a else b
    private fun max(a: Long, b: Long) = if (a > b) a else b
}
