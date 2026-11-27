package br.r21.studio.domain

import org.json.JSONArray
import org.json.JSONObject

enum class Modality(val label: String) { CAMPO("Campo"), FUTSAL("Futsal"), TREINO("Treino específico"), PERSONALIZADO("Personalizado") }
enum class MarkerMode(val label: String) {
    START_PLUS_DISCREET("Início + discreto"), CONTINUOUS("Contínuo"), START_ONLY("Só no início"),
    INTERVALS("Intervalos"), EVENTS("Nos eventos"), WHEN_CONFIDENT("Quando confiável"), OFF("Desligado")
}
enum class Framing(val label: String) {
    ORIGINAL("Original"), FIT_BARS("Preservar (barras)"), FIT_GRAPHIC("Preservar + fundo gráfico"),
    FIT_BLUR("Preservar + fundo desfocado"), CROP_CENTER("Recorte central"), FOLLOW("Seguir atleta")
}
enum class AspectOpt(val label: String, val ratio: Float) {
    R9_16("9:16", 9f / 16f), R16_9("16:9", 16f / 9f), R1_1("1:1", 1f), R4_5("4:5", 0.8f), R3_4("3:4", 0.75f), ORIGINAL("Original", 0f)
}
enum class AudioMode(val label: String) { ORIGINAL("Áudio original"), SILENT("Silêncio"), MUSIC("Só trilha própria"), MIX("Original + trilha") }
enum class MusicStyle(val label: String) { ENERGETICO("Energético"), CINEMATICO("Cinematográfico"), HIPHOP("Hip-hop instrumental"), MINIMALISTA("Minimalista") }
enum class Quality(val label: String) { ECONOMICA("Econômica"), AUTOMATICA("Automática"), ALTA("Alta"), MAXIMA("Máxima") }
enum class Perf(val label: String) { AUTOMATICO("Automático"), RAPIDO("Rápido"), EQUILIBRADO("Equilibrado"), PRECISAO("Precisão máxima") }
enum class PlateMode(val label: String) { FIXED("Posição fixa"), NEAR("Junto ao atleta"), OFF("Sem tarja") }

data class Palette(val id: String, val name: String, val primary: Int, val secondary: Int, val accent: Int, val text: Int, val dark: Int)

object Palettes {
    val RED = Palette("red", "Vermelho Transmissão", 0xFFE10B1F.toInt(), 0xFF0B0B0D.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFF17171B.toInt())
    val GOLD = Palette("gold", "Dourado", 0xFFFFC53D.toInt(), 0xFF0B0B0D.toInt(), 0xFFE10B1F.toInt(), 0xFFFFFFFF.toInt(), 0xFF1B1710.toInt())
    val NEON = Palette("neon", "Neon", 0xFF00F0A8.toInt(), 0xFF07120F.toInt(), 0xFF00B7FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF0C1C18.toInt())
    val GRAPHITE = Palette("graphite", "Grafite", 0xFFECECEC.toInt(), 0xFF2A2C31.toInt(), 0xFFE10B1F.toInt(), 0xFFFFFFFF.toInt(), 0xFF1D1F23.toInt())
    val WHITE = Palette("white", "Branco Clean", 0xFFFFFFFF.toInt(), 0xFF111114.toInt(), 0xFFE10B1F.toInt(), 0xFF111114.toInt(), 0xFFF2F2F2.toInt())
    val ALL = listOf(RED, GOLD, NEON, GRAPHITE, WHITE)
    fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: RED
}

object Catalog {
    val arrows = listOf("Triângulo sólido", "Triângulo contornado", "Seta esportiva", "Neon", "Dourada", "Vermelha", "Branca",
        "Pulsante", "Dupla", "Minimalista", "Holográfica", "Marcador de transmissão")
    val feet = listOf("Círculo amarelo", "Círculo vermelho", "Círculo branco", "Elipse dupla", "Neon", "Pulsante", "Mira", "Halo")
    val plates = listOf("Transmissão", "Vermelho/Preto", "Dourada", "Minimalista", "Neon", "Editorial", "Campeonato", "Base", "Futsal", "Treino Profissional")
    val intros = listOf("Varredura de linhas", "Impacto", "Faixas diagonais", "Partículas", "Máscara de texto", "Cortinas", "Pulso neon", "Minimalista")
    val outros = listOf("Chamada inscrição", "Faixas", "Impacto final", "Neon", "Minimalista", "Cortina")
    val topTexts = listOf("DE OLHO NO R21", "RODRIGO R21", "GOOOL!", "QUE JOGADA!", "FINALIZAÇÃO", "PASSE", "DRIBLE", "DESARME",
        "PRECISÃO", "VELOCIDADE", "TREINO DE FUTSAL", "ACOMPANHE A EVOLUÇÃO")
    val eventKinds = listOf("Gol", "Passe", "Assistência", "Drible", "Desarme", "Roubada", "Finalização", "Cabeceio", "Defesa", "Habilidade", "Personalizado")
}

data class Texts(
    val top: String = "", val name: String = "", val subtitle: String = "", val number: String = "",
    val position: String = "", val foot: String = "", val club: String = "", val nationality: String = "",
    val social: String = "", val introLine: String = "", val outroLine: String = "",
)

data class EventMark(val tUs: Long, val kind: String, val text: String)

data class Preset(
    val id: String, val name: String, val modality: Modality, val paletteId: String,
    val arrow: Int, val foot: Int, val plate: Int, val intro: Int, val outro: Int,
    val music: MusicStyle, val framing: Framing, val marker: MarkerMode, val topText: String,
    val introSec: Float = 1.2f, val outroSec: Float = 0f, val description: String = "",
)

object Presets {
    val ALL: List<Preset> = listOf(
        // Campo
        Preset("campo_pro", "Campo Pro", Modality.CAMPO, "red", 0, 0, 0, 0, 0, MusicStyle.ENERGETICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "DE OLHO NO R21", description = "Transmissão vermelha e preta, seta sólida."),
        Preset("campo_cinema", "Campo Cinemático", Modality.CAMPO, "graphite", 9, 2, 5, 7, 4, MusicStyle.CINEMATICO, Framing.FIT_BLUR, MarkerMode.START_PLUS_DISCREET, "ACOMPANHE A EVOLUÇÃO", 1.5f, 1.5f, "Tons grafite, tarja editorial."),
        Preset("campo_premium", "Campo Premium", Modality.CAMPO, "gold", 4, 5, 2, 1, 2, MusicStyle.CINEMATICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "RODRIGO R21", 1.4f, 1.5f, "Dourado e preto, seta dourada."),
        Preset("campo_min", "Campo Minimalista", Modality.CAMPO, "white", 9, 2, 3, 7, 4, MusicStyle.MINIMALISTA, Framing.FIT_BARS, MarkerMode.START_ONLY, "", 0.8f, 0f, "Limpo e discreto."),
        Preset("campo_high", "Campo Highlights", Modality.CAMPO, "red", 2, 0, 6, 2, 1, MusicStyle.HIPHOP, Framing.CROP_CENTER, MarkerMode.CONTINUOUS, "QUE JOGADA!", 1.2f, 1.5f, "Ritmo de melhores momentos."),
        Preset("campo_trans", "Campo Transmissão", Modality.CAMPO, "red", 11, 1, 0, 0, 0, MusicStyle.ENERGETICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "DE OLHO NO R21", 1.2f, 1.5f, "Marcador estilo TV."),
        // Futsal
        Preset("fut_pro", "Futsal Pro", Modality.FUTSAL, "red", 0, 3, 8, 2, 1, MusicStyle.ENERGETICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "TREINO DE FUTSAL", description = "Quadra, vermelho e preto."),
        Preset("fut_arena", "Futsal Arena", Modality.FUTSAL, "graphite", 2, 6, 6, 5, 5, MusicStyle.HIPHOP, Framing.FIT_BLUR, MarkerMode.START_PLUS_DISCREET, "RODRIGO R21", 1.3f, 1.5f, "Arena grafite."),
        Preset("fut_neon", "Futsal Neon", Modality.FUTSAL, "neon", 3, 4, 4, 6, 3, MusicStyle.HIPHOP, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "QUE JOGADA!", 1.3f, 1.5f, "Neon esverdeado."),
        Preset("fut_high", "Futsal Highlights", Modality.FUTSAL, "red", 7, 5, 8, 1, 2, MusicStyle.ENERGETICO, Framing.CROP_CENTER, MarkerMode.CONTINUOUS, "DRIBLE", 1.0f, 1.5f, "Impacto e velocidade."),
        Preset("fut_premium", "Futsal Premium", Modality.FUTSAL, "gold", 4, 3, 2, 3, 2, MusicStyle.CINEMATICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "RODRIGO R21", 1.4f, 1.5f, "Dourado."),
        Preset("fut_trans", "Futsal Transmissão", Modality.FUTSAL, "red", 11, 0, 0, 0, 0, MusicStyle.ENERGETICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "DE OLHO NO R21", 1.2f, 1.5f, "Marcador de transmissão."),
        // Específico
        Preset("esp_evol", "Evolução R21", Modality.TREINO, "red", 0, 1, 7, 0, 0, MusicStyle.ENERGETICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "ACOMPANHE A EVOLUÇÃO", 1.3f, 1.8f, "Série de evolução."),
        Preset("esp_perf", "Performance", Modality.TREINO, "graphite", 8, 6, 9, 4, 4, MusicStyle.MINIMALISTA, Framing.FIT_BARS, MarkerMode.START_PLUS_DISCREET, "PRECISÃO", 1.0f, 1.2f, "Foco técnico."),
        Preset("esp_tec", "Técnica", Modality.TREINO, "white", 1, 2, 3, 7, 4, MusicStyle.MINIMALISTA, Framing.FIT_BARS, MarkerMode.CONTINUOUS, "PASSE", 0.8f, 0f, "Limpa e didática."),
        Preset("esp_int", "Alta Intensidade", Modality.TREINO, "red", 7, 5, 6, 1, 2, MusicStyle.HIPHOP, Framing.FOLLOW, MarkerMode.CONTINUOUS, "VELOCIDADE", 1.0f, 1.5f, "Câmera segue o atleta."),
        Preset("esp_dev", "Desenvolvimento", Modality.TREINO, "neon", 10, 7, 4, 6, 3, MusicStyle.CINEMATICO, Framing.FIT_BLUR, MarkerMode.START_PLUS_DISCREET, "ACOMPANHE A EVOLUÇÃO", 1.3f, 1.5f, "Holográfica."),
        Preset("esp_elite", "Elite Training", Modality.TREINO, "gold", 4, 3, 9, 3, 2, MusicStyle.CINEMATICO, Framing.FIT_GRAPHIC, MarkerMode.START_PLUS_DISCREET, "TREINO DE FUTSAL", 1.5f, 1.8f, "Dourado elite."),
    )
    fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: ALL[0]

    /** Seleção automática por modalidade, orientação e duração (sem classificar lances). */
    fun auto(modality: Modality, portrait: Boolean, durationSec: Float): Preset {
        val pool = ALL.filter { it.modality == (if (modality == Modality.PERSONALIZADO) Modality.CAMPO else modality) }
        val short = durationSec < 20f
        val id = when {
            !portrait -> pool.firstOrNull { it.framing == Framing.FIT_BARS || it.name.contains("Pro") }
            short -> pool.firstOrNull { it.name.contains("Highlights") }
            else -> pool.firstOrNull { it.name.contains("Pro") }
        }
        return id ?: pool.first()
    }
}

data class JobConfig(
    val modality: Modality = Modality.CAMPO,
    val presetId: String = "auto",
    val texts: Texts = Texts(),
    val plateFields: Set<String> = setOf("name", "number"),
    val paletteId: String? = null,
    val customPrimary: Int? = null,
    val arrow: Int? = null, val foot: Int? = null, val plate: Int? = null, val intro: Int? = null, val outro: Int? = null,
    val introSec: Float? = null, val outroSec: Float? = null,
    val marker: MarkerMode? = null,
    val plateMode: PlateMode = PlateMode.FIXED,
    val plateSec: Float = 3.5f,
    val aspect: AspectOpt = AspectOpt.R9_16,
    val framing: Framing? = null,
    val followZoom: Float = 1.25f,
    val safeZones: Boolean = true,
    val audio: AudioMode = AudioMode.ORIGINAL,
    val music: MusicStyle? = null,
    val musicVolume: Float = 0.35f,
    val originalVolume: Float = 1f,
    val sfx: Boolean = true,
    val quality: Quality = Quality.AUTOMATICA,
    val resolutionH: Int = 1920, // altura de saída para 9:16; equivalente em outros aspectos
    val perf: Perf = Perf.AUTOMATICO,
    val events: List<EventMark> = emptyList(),
    val trimStartUs: Long = 0L, val trimEndUs: Long = 0L,
    val markerOnUncertain: Boolean = false,
    val h265: Boolean = false,
    val fpsCap: Int = 0,
    val textStartSec: Float = 4f,
    val textExitBeforeEndSec: Float = 5f,
    val speedSegs: List<SpeedSeg> = emptyList(),
    val freezes: List<Freeze> = emptyList(),
    val extraSeeds: List<SeedMark> = emptyList(),
) {
    fun preset(info: VideoInfo?): Preset =
        if (presetId == "auto") Presets.auto(modality, (info?.aspect ?: 0.56f) < 1f, (info?.durationUs ?: 0L) / 1e6f)
        else Presets.byId(presetId)

    fun palette(info: VideoInfo?): Palette {
        val base = Palettes.byId(paletteId ?: preset(info).paletteId)
        return if (customPrimary != null) base.copy(primary = customPrimary) else base
    }

    fun toJson(): String = JSONObject().apply {
        put("modality", modality.name); put("presetId", presetId)
        put("texts", JSONObject().apply {
            put("top", texts.top); put("name", texts.name); put("subtitle", texts.subtitle); put("number", texts.number)
            put("position", texts.position); put("foot", texts.foot); put("club", texts.club); put("nationality", texts.nationality)
            put("social", texts.social); put("introLine", texts.introLine); put("outroLine", texts.outroLine)
        })
        put("plateFields", JSONArray(plateFields.toList()))
        paletteId?.let { put("paletteId", it) }; customPrimary?.let { put("customPrimary", it) }
        arrow?.let { put("arrow", it) }; foot?.let { put("foot", it) }; plate?.let { put("plate", it) }
        intro?.let { put("intro", it) }; outro?.let { put("outro", it) }
        introSec?.let { put("introSec", it.toDouble()) }; outroSec?.let { put("outroSec", it.toDouble()) }
        marker?.let { put("marker", it.name) }
        put("plateMode", plateMode.name); put("plateSec", plateSec.toDouble())
        put("aspect", aspect.name); framing?.let { put("framing", it.name) }; put("followZoom", followZoom.toDouble())
        put("safeZones", safeZones); put("audio", audio.name); music?.let { put("music", it.name) }
        put("musicVolume", musicVolume.toDouble()); put("originalVolume", originalVolume.toDouble()); put("sfx", sfx)
        put("quality", quality.name); put("resolutionH", resolutionH); put("perf", perf.name)
        put("events", JSONArray().apply { events.forEach { put(JSONObject().put("t", it.tUs).put("k", it.kind).put("x", it.text)) } })
        put("trimStartUs", trimStartUs); put("trimEndUs", trimEndUs); put("markerOnUncertain", markerOnUncertain)
        put("h265", h265); put("fpsCap", fpsCap)
        put("textStartSec", textStartSec.toDouble()); put("textExit", textExitBeforeEndSec.toDouble())
        put("time", Timeline.segsToJson(speedSegs, freezes))
        put("seeds", JSONArray().apply { extraSeeds.forEach { put(JSONObject().put("t", it.tUs).put("l", it.l.toDouble()).put("tp", it.t.toDouble()).put("r", it.r.toDouble()).put("b", it.b.toDouble())) } })
    }.toString()

    companion object {
        private inline fun <reified E : Enum<E>> JSONObject.en(k: String): E? = optString(k, "").let { s -> enumValues<E>().firstOrNull { it.name == s } }
        fun fromJson(s: String): JobConfig = try {
            val o = JSONObject(s); val t = o.optJSONObject("texts") ?: JSONObject()
            val pf = o.optJSONArray("plateFields")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: setOf("name", "number")
            val ev = o.optJSONArray("events")?.let { a -> (0 until a.length()).map { val e = a.getJSONObject(it); EventMark(e.getLong("t"), e.optString("k"), e.optString("x")) } } ?: emptyList()
            JobConfig(
                modality = o.en<Modality>("modality") ?: Modality.CAMPO, presetId = o.optString("presetId", "auto"),
                texts = Texts(t.optString("top"), t.optString("name"), t.optString("subtitle"), t.optString("number"), t.optString("position"),
                    t.optString("foot"), t.optString("club"), t.optString("nationality"), t.optString("social"), t.optString("introLine"), t.optString("outroLine")),
                plateFields = pf, paletteId = if (o.has("paletteId")) o.getString("paletteId") else null,
                customPrimary = if (o.has("customPrimary")) o.getInt("customPrimary") else null,
                arrow = if (o.has("arrow")) o.getInt("arrow") else null, foot = if (o.has("foot")) o.getInt("foot") else null,
                plate = if (o.has("plate")) o.getInt("plate") else null, intro = if (o.has("intro")) o.getInt("intro") else null,
                outro = if (o.has("outro")) o.getInt("outro") else null,
                introSec = if (o.has("introSec")) o.getDouble("introSec").toFloat() else null,
                outroSec = if (o.has("outroSec")) o.getDouble("outroSec").toFloat() else null,
                marker = o.en<MarkerMode>("marker"), plateMode = o.en<PlateMode>("plateMode") ?: PlateMode.FIXED,
                plateSec = o.optDouble("plateSec", 3.5).toFloat(), aspect = o.en<AspectOpt>("aspect") ?: AspectOpt.R9_16,
                framing = o.en<Framing>("framing"), followZoom = o.optDouble("followZoom", 1.25).toFloat(),
                safeZones = o.optBoolean("safeZones", true), audio = o.en<AudioMode>("audio") ?: AudioMode.ORIGINAL,
                music = o.en<MusicStyle>("music"), musicVolume = o.optDouble("musicVolume", 0.35).toFloat(),
                originalVolume = o.optDouble("originalVolume", 1.0).toFloat(), sfx = o.optBoolean("sfx", true),
                quality = o.en<Quality>("quality") ?: Quality.AUTOMATICA, resolutionH = o.optInt("resolutionH", 1920),
                perf = o.en<Perf>("perf") ?: Perf.AUTOMATICO, events = ev,
                trimStartUs = o.optLong("trimStartUs", 0L), trimEndUs = o.optLong("trimEndUs", 0L),
                markerOnUncertain = o.optBoolean("markerOnUncertain", false), h265 = o.optBoolean("h265", false), fpsCap = o.optInt("fpsCap", 0),
                textStartSec = o.optDouble("textStartSec", 4.0).toFloat(), textExitBeforeEndSec = o.optDouble("textExit", 5.0).toFloat(),
                extraSeeds = o.optJSONArray("seeds")?.let { a -> (0 until a.length()).map { val e = a.getJSONObject(it); SeedMark(e.getLong("t"), e.getDouble("l").toFloat(), e.getDouble("tp").toFloat(), e.getDouble("r").toFloat(), e.getDouble("b").toFloat()) } } ?: emptyList(),
                speedSegs = Timeline.segsFromJson(o.optJSONObject("time")).first, freezes = Timeline.segsFromJson(o.optJSONObject("time")).second,
            )
        } catch (e: Exception) { JobConfig() }
    }
}

data class Selection(val tUs: Long, val box: NBox)

/** Ponto de seleção do atleta (um por corte): instante + caixa normalizada. */
data class SeedMark(val tUs: Long, val l: Float, val t: Float, val r: Float, val b: Float) {
    val box get() = NBox(l, t, r, b)
}
