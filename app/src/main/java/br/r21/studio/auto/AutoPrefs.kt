package br.r21.studio.auto

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.autoStore by preferencesDataStore("r21_auto_prefs")

/** Configuração persistente do Editor Autônomo (feita uma vez; sobrevive a reinícios). */
data class AutoSettings(
    val style: String = "AUTOMATICO", val outputs: String = "SHORT", val targetMinSec: Float = 15f, val targetMaxSec: Float = 45f,
    val musicEnabled: Boolean = true, val preserveAmbient: Boolean = true, val slowmo: Boolean = true,
    val introUri: String = "", val outroUri: String = "", val introMode: String = "auto", val outroMode: String = "auto",
    val quality: String = "AUTOMATICA", val resolutionH: Int = 1920, val athleteName: String = "Rodrigo R21", val number: String = "21",
    val foot: String = "Canhoto", val modality: String = "CAMPO", val club: String = "", val social: String = "",
    val primaryColor: Int = 0xFFE10B1F.toInt(), val showLabels: Boolean = true, val licenseAck: Boolean = false,
    val clubCampo: String = "Escola Flamengo Miramar-PB", val socialCampo: String = "@escolaflamengopb",
    val clubFutsal: String = "CFC Meninos da Paraíba", val socialFutsal: String = "@cfcmeninosdapb",
    val clubTreino: String = "", val socialTreino: String = "",
    val ownSocial: String = "YouTube @Rodrigo_Football_R21 | Instagram @rodrigo_football_r21",
) {
    /** Escola/clube conforme a modalidade DO PROJETO (NEUTRO = nenhuma). */
    fun clubFor(mod: String) = when (mod) { "FUTSAL" -> clubFutsal; "TREINO" -> clubTreino; "NEUTRO" -> ""; else -> clubCampo }
    /** @ da escola/clube + @ do próprio atleta (os dois aparecem separados por "|"). */
    fun socialFor(mod: String): String = listOf(when (mod) { "FUTSAL" -> socialFutsal; "TREINO" -> socialTreino; "NEUTRO" -> ""; else -> socialCampo }, ownSocial).filter { it.isNotBlank() }.joinToString("  |  ")

    fun outputKinds(): Set<OutKind> = outputs.split(",").mapNotNull { runCatching { OutKind.valueOf(it.trim()) }.getOrNull() }.toSet().ifEmpty { setOf(OutKind.SHORT) }
    fun editStyle(): EditStyle = runCatching { EditStyle.valueOf(style) }.getOrDefault(EditStyle.AUTOMATICO)
}

class AutoPrefs(private val ctx: Context) {
    private object K {
        val style = stringPreferencesKey("style"); val outputs = stringPreferencesKey("outputs"); val tmin = floatPreferencesKey("tmin"); val tmax = floatPreferencesKey("tmax")
        val music = booleanPreferencesKey("music"); val ambient = booleanPreferencesKey("ambient"); val slowmo = booleanPreferencesKey("slowmo")
        val intro = stringPreferencesKey("intro"); val outro = stringPreferencesKey("outro"); val imode = stringPreferencesKey("imode"); val omode = stringPreferencesKey("omode")
        val quality = stringPreferencesKey("quality"); val res = floatPreferencesKey("res"); val name = stringPreferencesKey("name"); val num = stringPreferencesKey("num")
        val foot = stringPreferencesKey("foot"); val mod = stringPreferencesKey("mod"); val club = stringPreferencesKey("club"); val social = stringPreferencesKey("social")
        val color = floatPreferencesKey("color"); val labels = booleanPreferencesKey("labels"); val lic = booleanPreferencesKey("lic")
        val cC = stringPreferencesKey("cc"); val sC = stringPreferencesKey("sc"); val cF = stringPreferencesKey("cf"); val sF = stringPreferencesKey("sf"); val cT = stringPreferencesKey("ct"); val sT = stringPreferencesKey("st"); val own = stringPreferencesKey("own")
    }

    val settings: Flow<AutoSettings> = ctx.autoStore.data.map { p ->
        val d = AutoSettings()
        AutoSettings(p[K.style] ?: d.style, p[K.outputs] ?: d.outputs, p[K.tmin] ?: d.targetMinSec, p[K.tmax] ?: d.targetMaxSec, p[K.music] ?: d.musicEnabled, p[K.ambient] ?: d.preserveAmbient,
            p[K.slowmo] ?: d.slowmo, p[K.intro] ?: "", p[K.outro] ?: "", p[K.imode] ?: d.introMode, p[K.omode] ?: d.outroMode, p[K.quality] ?: d.quality, (p[K.res] ?: 1920f).toInt(),
            p[K.name] ?: d.athleteName, p[K.num] ?: d.number, p[K.foot] ?: d.foot, p[K.mod] ?: d.modality, p[K.club] ?: "", p[K.social] ?: "", (p[K.color] ?: d.primaryColor.toFloat()).toInt(),
            p[K.labels] ?: d.showLabels, p[K.lic] ?: false, p[K.cC] ?: d.clubCampo, p[K.sC] ?: d.socialCampo, p[K.cF] ?: d.clubFutsal, p[K.sF] ?: d.socialFutsal, p[K.cT] ?: d.clubTreino, p[K.sT] ?: d.socialTreino, p[K.own] ?: d.ownSocial)
    }

    suspend fun update(f: (AutoSettings) -> AutoSettings) {
        val cur = settings.first()
        val n = f(cur)
        ctx.autoStore.edit { p ->
            p[K.style] = n.style; p[K.outputs] = n.outputs; p[K.tmin] = n.targetMinSec; p[K.tmax] = n.targetMaxSec; p[K.music] = n.musicEnabled; p[K.ambient] = n.preserveAmbient; p[K.slowmo] = n.slowmo
            p[K.intro] = n.introUri; p[K.outro] = n.outroUri; p[K.imode] = n.introMode; p[K.omode] = n.outroMode; p[K.quality] = n.quality; p[K.res] = n.resolutionH.toFloat()
            p[K.name] = n.athleteName; p[K.num] = n.number; p[K.foot] = n.foot; p[K.mod] = n.modality; p[K.club] = n.club; p[K.social] = n.social; p[K.color] = n.primaryColor.toFloat()
            p[K.labels] = n.showLabels; p[K.lic] = n.licenseAck
            p[K.cC] = n.clubCampo; p[K.sC] = n.socialCampo; p[K.cF] = n.clubFutsal; p[K.sF] = n.socialFutsal; p[K.cT] = n.clubTreino; p[K.sT] = n.socialTreino; p[K.own] = n.ownSocial
        }
    }
}
