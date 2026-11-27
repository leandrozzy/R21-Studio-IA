package br.r21.studio.auto

import android.content.Context
import android.content.Intent
import android.net.Uri
import br.r21.studio.R21App
import br.r21.studio.data.MusicEntity
import org.json.JSONObject
import java.io.File

/** Biblioteca musical do usuário (arquivos locais que ELE possui/licenciou). Análise local e cache em disco. */
object MusicService {
    const val LICENSE_WARNING = "Use somente músicas que você tem direito de usar. O app não verifica direitos autorais."

    suspend fun import(ctx: Context, uri: Uri, displayName: String): MusicEntity {
        try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val dao = R21App.instance.dao
        val dur = AudioDecoder.durationUs(ctx, uri) / 1000
        val base = MusicEntity(uri = uri.toString(), title = displayName.substringBeforeLast('.'), durationMs = dur)
        if (dur <= 0) return base.copy(id = dao.insertMusic(base.copy(enabled = false, error = "Não foi possível ler este áudio."))).copy(error = "Não foi possível ler este áudio.")
        val id = dao.insertMusic(base)
        return analyze(ctx, base.copy(id = id))
    }

    suspend fun analyze(ctx: Context, m: MusicEntity): MusicEntity {
        val dao = R21App.instance.dao
        val pcm = AudioDecoder.decode(ctx, Uri.parse(m.uri), 0, 10L * 60 * 1_000_000)
        if (!pcm.hadAudio || pcm.data.size < 44100 * 4) { val e = m.copy(enabled = false, error = "Áudio vazio ou formato não suportado."); dao.updateMusic(e); return e }
        val a = MusicAnalyzer.analyze(AudioDecoder.toAnalysisMono(pcm.data), 22050)
        val f = File(ctx.filesDir, "music/${m.id}.json").apply { parentFile?.mkdirs() }
        f.writeText(toJson(a).toString())
        val e = m.copy(bpm = a.bpm, bpmConf = a.bpmConfidence, analysisPath = f.absolutePath, durationMs = (a.durationSec * 1000).toLong(), error = "")
        dao.updateMusic(e); return e
    }

    fun load(m: MusicEntity): MusicAnalysis? = try { if (m.analysisPath.isBlank()) null else fromJson(JSONObject(File(m.analysisPath).readText())) } catch (_: Exception) { null }

    private fun toJson(a: MusicAnalysis) = JSONObject().put("bpm", a.bpm.toDouble()).put("beats", org.json.JSONArray(a.beatsSec.map { it.toDouble() }))
        .put("energy", org.json.JSONArray(a.energy.map { it.toDouble() })).put("step", a.energyStepSec.toDouble()).put("climax", a.climaxSec.toDouble())
        .put("dur", a.durationSec.toDouble()).put("rms", a.rms.toDouble()).put("conf", a.bpmConfidence.toDouble())

    private fun fromJson(o: JSONObject): MusicAnalysis {
        val b = o.getJSONArray("beats"); val e = o.getJSONArray("energy")
        return MusicAnalysis(o.getDouble("bpm").toFloat(), FloatArray(b.length()) { b.getDouble(it).toFloat() }, FloatArray(e.length()) { e.getDouble(it).toFloat() }, o.getDouble("step").toFloat(),
            o.getDouble("climax").toFloat(), o.getDouble("dur").toFloat(), o.getDouble("rms").toFloat(), o.getDouble("conf").toFloat())
    }
}
