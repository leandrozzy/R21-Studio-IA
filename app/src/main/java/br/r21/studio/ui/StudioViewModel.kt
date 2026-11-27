package br.r21.studio.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.r21.studio.R21App
import br.r21.studio.data.JobEntity
import br.r21.studio.data.JobStatus
import br.r21.studio.data.ProfileEntity
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.Modality
import br.r21.studio.domain.NBox
import br.r21.studio.domain.Preset
import br.r21.studio.domain.Presets
import br.r21.studio.domain.VideoInfo
import br.r21.studio.tracking.VideoProbe
import br.r21.studio.work.Queue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class StudioItem(val uri: Uri, val name: String, val info: VideoInfo?, val error: String = "", val selTimeUs: Long = -1, val box: NBox? = null, val events: List<br.r21.studio.domain.EventMark> = emptyList(), val seeds: List<br.r21.studio.domain.SeedMark> = emptyList())

class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val r21 get() = getApplication<R21App>()
    val items = mutableStateListOf<StudioItem>()
    var config by mutableStateOf(JobConfig())
    var profile by mutableStateOf<ProfileEntity?>(null)
    var loading by mutableStateOf(false)
    var lastMessage by mutableStateOf("")
    /** Quando não nulo, a seleção feita corrige este job existente (reprocessar). */
    var reselectJobId by mutableStateOf<Long?>(null)
    private var lastPresetTop = ""

    init {
        viewModelScope.launch {
            val s = r21.prefs.settings.first()
            config = config.copy(
                quality = runCatching { br.r21.studio.domain.Quality.valueOf(s.quality) }.getOrDefault(br.r21.studio.domain.Quality.AUTOMATICA),
                perf = runCatching { br.r21.studio.domain.Perf.valueOf(s.perf) }.getOrDefault(br.r21.studio.domain.Perf.AUTOMATICO),
                safeZones = s.safeZones, h265 = s.h265,
            )
        }
    }

    fun addUris(uris: List<Uri>, persist: Boolean = true) {
        viewModelScope.launch {
            loading = true
            for (u in uris) {
                if (items.any { it.uri == u }) continue
                val usable = withContext(Dispatchers.IO) { makeAccessible(u, persist) }
                val info = withContext(Dispatchers.IO) { VideoProbe.probe(r21, usable) }
                val name = withContext(Dispatchers.IO) { displayName(usable) }
                items.add(StudioItem(usable, name, info, if (info == null) "Formato/codec não suportado neste aparelho" else ""))
            }
            loading = false
        }
    }

    /** Persiste o acesso (SAF); se não for possível, copia temporariamente para o armazenamento do app. */
    private fun makeAccessible(u: Uri, persist: Boolean): Uri {
        if (persist) {
            try { r21.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); return u } catch (_: Exception) {}
        }
        if (u.scheme == "file") return u
        return try {
            val dir = File(r21.filesDir, "imports").apply { mkdirs() }
            val f = File(dir, "imp_${System.currentTimeMillis()}_${(Math.random() * 1000).toInt()}.mp4")
            r21.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            Uri.fromFile(f)
        } catch (e: Exception) { u }
    }

    private fun displayName(u: Uri): String = try {
        r21.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: (u.lastPathSegment ?: "vídeo")
    } catch (_: Exception) { u.lastPathSegment ?: "vídeo" }

    fun setSelection(index: Int, tUs: Long, box: NBox, events: List<br.r21.studio.domain.EventMark> = emptyList(), seeds: List<br.r21.studio.domain.SeedMark> = emptyList()) {
        if (index in items.indices) items[index] = items[index].copy(selTimeUs = tUs, box = box, events = events, seeds = seeds)
    }

    fun remove(i: Int) { if (i in items.indices) items.removeAt(i) }
    fun move(i: Int, d: Int) { val j = i + d; if (i in items.indices && j in items.indices) { val t = items[i]; items[i] = items[j]; items[j] = t } }

    fun applyPreset(p: Preset?) {
        val id = p?.id ?: "auto"
        val top = p?.topText ?: ""
        config = config.copy(presetId = id, texts = if (config.texts.top.isBlank() || config.texts.top == lastPresetTop) config.texts.copy(top = top) else config.texts,
            arrow = null, foot = null, plate = null, intro = null, outro = null, marker = null, framing = null, paletteId = null, music = null, introSec = null, outroSec = null)
        lastPresetTop = top
    }

    fun applyProfile(p: ProfileEntity?) {
        profile = p
        if (p == null) return
        val mod = runCatching { Modality.valueOf(p.modality) }.getOrDefault(config.modality)
        val socials = p.socials.lines().map { it.trim() }.filter { it.isNotEmpty() }
        config = config.copy(
            modality = mod,
            texts = config.texts.copy(name = p.sportName.ifBlank { p.fullName }, number = p.number, position = p.position, foot = p.foot, club = p.club,
                social = socials.joinToString("  |  ")),
            customPrimary = null,
        )
    }

    /** Cria um job por vídeo pronto e enfileira (análise e exportação automáticas, um por vez). */
    fun generate(onDone: () -> Unit) {
        val ready = items.filter { it.info != null && it.box != null }
        if (ready.isEmpty()) { lastMessage = "Selecione o jogador em pelo menos um vídeo."; return }
        viewModelScope.launch {
            val dao = r21.dao
            var order = withContext(Dispatchers.IO) { dao.maxOrder() }
            for (it in ready) {
                val b = it.box!!
                val cfg = config.copy(texts = config.texts, events = it.events, extraSeeds = it.seeds)
                val id = withContext(Dispatchers.IO) {
                    dao.insertJob(JobEntity(sourceUri = it.uri.toString(), displayName = it.name, durationUs = it.info!!.durationUs, width = it.info.width, height = it.info.height,
                        selTimeUs = it.selTimeUs, selL = b.l, selT = b.t, selR = b.r, selB = b.b, configJson = cfg.toJson(), status = JobStatus.PRONTO, orderIndex = ++order,
                        profileId = profile?.id ?: 0))
                }
                Queue.enqueue(r21, id)
            }
            items.removeAll(ready.toSet())
            lastMessage = ""
            onDone()
        }
    }
}
