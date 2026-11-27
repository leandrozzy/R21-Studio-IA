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
import br.r21.studio.auto.AutoQueue
import br.r21.studio.auto.AutoSettings
import br.r21.studio.auto.AutoStatus
import br.r21.studio.auto.AutoWorker
import br.r21.studio.auto.Duplicates
import br.r21.studio.data.AutoProjectEntity
import br.r21.studio.data.AutoVideoEntity
import br.r21.studio.tracking.VideoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AutoDraftVideo(val uri: Uri, val name: String, val info: br.r21.studio.domain.VideoInfo?, val error: String, val signature: String, val duplicateOfIndex: Int)

class AutoViewModel(app: Application) : AndroidViewModel(app) {
    private val r21 get() = getApplication<R21App>()
    var draftName by mutableStateOf("")
    var draftModality by mutableStateOf("CAMPO")
    val draft = mutableStateListOf<AutoDraftVideo>()
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")

    fun addVideos(uris: List<Uri>) {
        viewModelScope.launch {
            busy = true
            for (u in uris) {
                if (draft.any { it.uri == u }) continue
                try { r21.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                val (info, name, sig) = withContext(Dispatchers.IO) {
                    val i = VideoProbe.probe(r21, u)
                    val n = try { r21.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } } catch (_: Exception) { null } ?: (u.lastPathSegment ?: "vídeo")
                    Triple(i, n, if (i != null) Duplicates.signature(r21, u, i.durationUs) else "")
                }
                val dup = if (info == null) -1 else draft.indexOfFirst { it.info != null && Duplicates.isDuplicate(it.signature, it.info.durationUs, sig, info.durationUs) }
                draft.add(AutoDraftVideo(u, name, info, if (info == null) "Arquivo corrompido, vazio ou formato não suportado neste aparelho." else "", sig, dup))
            }
            busy = false
        }
    }

    fun remove(i: Int) { if (i in draft.indices) draft.removeAt(i) }

    /** Cria o projeto com os vídeos válidos (duplicatas ficam marcadas e são ignoradas) e enfileira o processamento. */
    fun start(settings: AutoSettings, onCreated: (Long) -> Unit) {
        val ok = draft.filter { it.info != null }
        if (ok.isEmpty()) { message = "Adicione ao menos um vídeo válido."; return }
        viewModelScope.launch {
            val dao = r21.dao
            val id = withContext(Dispatchers.IO) {
                val pid = dao.insertAutoProject(AutoProjectEntity(name = draftName.ifBlank { "Projeto ${java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date())}" }, status = AutoStatus.IMPORTADO,
                    settingsJson = AutoWorker.settingsToJson(settings.copy(modality = draftModality))))
                val ids = ArrayList<Long>()
                for ((i, v) in draft.withIndex()) {
                    if (v.info == null) continue
                    val dupOf = if (v.duplicateOfIndex >= 0) ids.getOrNull(draft.take(v.duplicateOfIndex).count { it.info != null }) ?: 0L else 0L
                    val vid = dao.insertAutoVideo(AutoVideoEntity(projectId = pid, uri = v.uri.toString(), name = v.name, durationUs = v.info.durationUs, width = v.info.width, height = v.info.height, fps = v.info.fps,
                        sizeBytes = v.info.sizeBytes, hasAudio = v.info.hasAudio, signature = v.signature, duplicateOf = dupOf, status = if (dupOf != 0L) "DUPLICADO" else "IMPORTADO"))
                    ids.add(vid)
                }
                pid
            }
            AutoQueue.enqueue(r21, id, "full")
            draft.clear(); draftName = ""; message = ""
            onCreated(id)
        }
    }
}
