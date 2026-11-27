package br.r21.studio.auto

import org.json.JSONArray
import org.json.JSONObject

/**
 * Tipos de lance. Apenas alguns podem ser sugeridos AUTOMATICAMENTE (com rótulo "provável");
 * os demais só existem por confirmação do usuário — o app nunca afirma gol, passe, assistência etc. por conta própria.
 */
enum class MomentType(val label: String, val autoSuggest: Boolean) {
    GOL_CONFIRMADO("Gol", false), GOL_PROVAVEL("Gol (provável)", false), FINALIZACAO("Finalização", true), PASSE("Passe", false),
    ASSISTENCIA("Assistência", false), DRIBLE("Drible", true), DESARME("Desarme", false), ROUBADA("Roubada de bola", false),
    CONDUCAO("Condução", true), CABECEIO("Cabeceio", false), DEFESA("Defesa", false), VELOCIDADE("Velocidade", true),
    TREINO("Treino", false), NAO_CLASSIFICADA("Ação em destaque", true)
}

data class Moment(
    val videoId: Long, val startUs: Long, val endUs: Long, val peakUs: Long, val type: MomentType, val typeConf: Float,
    val athleteConf: Float, val quality: Float, val score: Float, val reason: String, val hasBall: Boolean = false,
) {
    val durUs get() = endUs - startUs
    fun toJson() = JSONObject().put("v", videoId).put("s", startUs).put("e", endUs).put("p", peakUs).put("t", type.name).put("tc", typeConf.toDouble())
        .put("ac", athleteConf.toDouble()).put("q", quality.toDouble()).put("sc", score.toDouble()).put("r", reason).put("b", hasBall)
    companion object {
        fun fromJson(o: JSONObject) = Moment(o.getLong("v"), o.getLong("s"), o.getLong("e"), o.getLong("p"),
            runCatching { MomentType.valueOf(o.getString("t")) }.getOrDefault(MomentType.NAO_CLASSIFICADA), o.getDouble("tc").toFloat(),
            o.getDouble("ac").toFloat(), o.getDouble("q").toFloat(), o.getDouble("sc").toFloat(), o.optString("r"), o.optBoolean("b"))
    }
}

enum class OutKind(val label: String) { SHORT("Short"), INDIVIDUAL("Short individual"), HABILIDADE("Compilado por habilidade"), MELHORES("Melhores momentos"), COMPLETO("Vídeo completo") }
enum class EditStyle(val label: String, val minSeg: Float, val maxSeg: Float, val slowmo: Boolean) {
    AUTOMATICO("Automático", 3f, 6f, true), PROFISSIONAL("Profissional / scout", 4f, 7f, false), DINAMICO("Dinâmico", 2.5f, 4.5f, true),
    CINEMATICO("Cinematográfico", 5f, 8f, true), TREINO("Treino", 4f, 6f, false), CAMPEONATO("Campeonato", 3f, 6f, true)
}

data class PlanSegment(
    val videoId: Long, val startUs: Long, val endUs: Long, val peakUs: Long, val speed: Float, val type: String, val typeConf: Float,
    val athleteConf: Float, val reason: String, val label: String, val replayOfPeak: Boolean = false,
) {
    val outDurUs get() = ((endUs - startUs) / speed).toLong()
    fun toJson() = JSONObject().put("v", videoId).put("s", startUs).put("e", endUs).put("p", peakUs).put("sp", speed.toDouble()).put("t", type).put("tc", typeConf.toDouble())
        .put("ac", athleteConf.toDouble()).put("r", reason).put("l", label).put("rp", replayOfPeak)
    companion object { fun fromJson(o: JSONObject) = PlanSegment(o.getLong("v"), o.getLong("s"), o.getLong("e"), o.optLong("p", o.getLong("s")), o.getDouble("sp").toFloat(), o.optString("t"), o.optDouble("tc").toFloat(), o.optDouble("ac").toFloat(), o.optString("r"), o.optString("l"), o.optBoolean("rp")) }
}

data class PlanMusic(val trackId: Long, val title: String, val startSec: Float, val bpm: Float, val reason: String, val gain: Float = 1f) {
    fun toJson() = JSONObject().put("id", trackId).put("title", title).put("start", startSec.toDouble()).put("bpm", bpm.toDouble()).put("r", reason).put("g", gain.toDouble())
    companion object { fun fromJson(o: JSONObject) = PlanMusic(o.getLong("id"), o.optString("title"), o.getDouble("start").toFloat(), o.optDouble("bpm").toFloat(), o.optString("r"), o.optDouble("g", 1.0).toFloat()) }
}

/** Plano editorial estruturado, versionado e validável. É o "contrato" entre o diretor e o renderizador. */
data class EditPlan(
    val version: Int = 1, val kind: OutKind, val title: String, val aspect: String, val style: String,
    val segments: List<PlanSegment>, val music: PlanMusic?, val intro: String, val outro: String,
    val warnings: List<String> = emptyList(), val summary: String = "",
) {
    val durationUs get() = segments.sumOf { it.outDurUs }
    fun toJson(): String = JSONObject().put("version", version).put("kind", kind.name).put("title", title).put("aspect", aspect).put("style", style)
        .put("segments", JSONArray().apply { segments.forEach { put(it.toJson()) } }).put("music", music?.toJson()).put("intro", intro).put("outro", outro)
        .put("warnings", JSONArray(warnings)).put("summary", summary).toString()
    companion object {
        fun fromJson(s: String): EditPlan {
            val o = JSONObject(s); val sg = o.getJSONArray("segments")
            return EditPlan(o.optInt("version", 1), runCatching { OutKind.valueOf(o.getString("kind")) }.getOrDefault(OutKind.SHORT), o.optString("title"), o.optString("aspect", "9:16"), o.optString("style"),
                (0 until sg.length()).map { PlanSegment.fromJson(sg.getJSONObject(it)) }, o.optJSONObject("music")?.let { PlanMusic.fromJson(it) }, o.optString("intro", "none"), o.optString("outro", "none"),
                o.optJSONArray("warnings")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(), o.optString("summary"))
        }
    }
}

data class VideoMeta(val id: Long, val durationUs: Long, val fps: Float, val width: Int, val height: Int)
data class Issue(val error: Boolean, val message: String)

object PlanValidator {
    fun validate(plan: EditPlan, videos: Map<Long, VideoMeta>, musicDurSec: Map<Long, Float> = emptyMap(), maxDurSec: Float = 600f): List<Issue> {
        val out = ArrayList<Issue>()
        if (plan.version != 1) out.add(Issue(true, "Versão de plano não suportada: ${plan.version}"))
        if (plan.segments.isEmpty()) { out.add(Issue(true, "Plano sem cortes.")); return out }
        val seen = ArrayList<PlanSegment>()
        for ((i, s) in plan.segments.withIndex()) {
            val v = videos[s.videoId]
            if (v == null) { out.add(Issue(true, "Corte ${i + 1}: vídeo ${s.videoId} inexistente.")); continue }
            if (s.startUs < 0 || s.endUs > v.durationUs + 1000 || s.endUs <= s.startUs) out.add(Issue(true, "Corte ${i + 1}: intervalo fora do vídeo."))
            if (s.endUs - s.startUs < 800_000) out.add(Issue(false, "Corte ${i + 1}: muito curto."))
            if (s.speed < 0.2f || s.speed > 2f) out.add(Issue(true, "Corte ${i + 1}: velocidade inválida (${s.speed})."))
            if (s.speed < 1f && v.fps < 45f && !s.replayOfPeak) out.add(Issue(false, "Corte ${i + 1}: câmera lenta com FPS baixo (${v.fps}); qualidade limitada."))
            if (s.speed < 1f && v.fps < 45f) out.add(Issue(true, "Corte ${i + 1}: câmera lenta exige fonte ≥ 50 fps (inventaria movimento)."))
            val lbl = s.label.lowercase()
            if (("gol" in lbl.split(" ", "!", "?")) && s.type != MomentType.GOL_CONFIRMADO.name) out.add(Issue(true, "Corte ${i + 1}: rótulo de gol sem confirmação do usuário."))
            if (s.label.isNotBlank() && s.typeConf < 0.6f) out.add(Issue(true, "Corte ${i + 1}: rótulo '${s.label}' com baixa confiança (${"%.2f".format(s.typeConf)})."))
            if (!s.replayOfPeak && seen.any { it.videoId == s.videoId && !it.replayOfPeak && minOf(it.endUs, s.endUs) - maxOf(it.startUs, s.startUs) > 500_000 }) out.add(Issue(false, "Corte ${i + 1}: repete trecho já usado."))
            seen.add(s)
        }
        if (plan.durationUs / 1e6f > maxDurSec) out.add(Issue(false, "Duração (${plan.durationUs / 1_000_000}s) acima do limite do formato."))
        plan.music?.let { m -> val d = musicDurSec[m.trackId]; if (d == null) out.add(Issue(true, "Música ${m.trackId} não encontrada.")) else if (m.startSec < 0 || m.startSec + plan.durationUs / 1e6f > d + 0.5f) out.add(Issue(false, "Trecho musical menor que o vídeo (será repetido com crossfade ou terminará antes).")) }
        return out
    }
}
