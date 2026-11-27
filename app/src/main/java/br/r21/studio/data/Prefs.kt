package br.r21.studio.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("r21_prefs")

data class Settings(
    val theme: String = "system", val quality: String = "AUTOMATICA", val perf: String = "AUTOMATICO",
    val haptics: Boolean = true, val safeZones: Boolean = true, val pauseOnLowBattery: Boolean = true,
    val h265: Boolean = false, val keepTracksCache: Boolean = true, val embeddings: Boolean = false,
)

class Prefs(private val ctx: Context) {
    private val kTheme = stringPreferencesKey("theme"); private val kQ = stringPreferencesKey("quality"); private val kP = stringPreferencesKey("perf")
    private val kH = booleanPreferencesKey("haptics"); private val kS = booleanPreferencesKey("safe"); private val kB = booleanPreferencesKey("battery")
    private val kH265 = booleanPreferencesKey("h265"); private val kCache = booleanPreferencesKey("cache"); private val kEmb = booleanPreferencesKey("emb")

    val settings: Flow<Settings> = ctx.store.data.map {
        Settings(it[kTheme] ?: "system", it[kQ] ?: "AUTOMATICA", it[kP] ?: "AUTOMATICO", it[kH] ?: true, it[kS] ?: true, it[kB] ?: true, it[kH265] ?: false, it[kCache] ?: true, it[kEmb] ?: false)
    }

    suspend fun update(f: (Settings) -> Settings) {
        ctx.store.edit { p ->
            val cur = Settings(p[kTheme] ?: "system", p[kQ] ?: "AUTOMATICA", p[kP] ?: "AUTOMATICO", p[kH] ?: true, p[kS] ?: true, p[kB] ?: true, p[kH265] ?: false, p[kCache] ?: true, p[kEmb] ?: false)
            val n = f(cur)
            p[kTheme] = n.theme; p[kQ] = n.quality; p[kP] = n.perf; p[kH] = n.haptics; p[kS] = n.safeZones; p[kB] = n.pauseOnLowBattery; p[kH265] = n.h265; p[kCache] = n.keepTracksCache; p[kEmb] = n.embeddings
        }
    }
}
