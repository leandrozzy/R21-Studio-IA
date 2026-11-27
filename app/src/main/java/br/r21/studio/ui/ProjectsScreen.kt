package br.r21.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.r21.studio.R21App
import br.r21.studio.cover.CoverMaker
import br.r21.studio.data.JobEntity
import br.r21.studio.data.JobStatus
import br.r21.studio.domain.Catalog
import br.r21.studio.domain.EventMark
import br.r21.studio.domain.SpeedSeg
import br.r21.studio.domain.Freeze
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.Modality
import br.r21.studio.domain.NBox
import br.r21.studio.domain.Presets
import br.r21.studio.domain.Track
import br.r21.studio.render.MediaStoreSaver
import br.r21.studio.text.PublishInput
import br.r21.studio.text.PublishText
import br.r21.studio.tracking.TrackStore
import br.r21.studio.tracking.VideoProbe
import br.r21.studio.work.Queue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

fun shareVideo(ctx: Context, uri: String) {
    val i = Intent(Intent.ACTION_SEND).apply { type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    ctx.startActivity(Intent.createChooser(i, "Compartilhar vídeo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun playVideo(ctx: Context, uri: String) {
    val i = Intent(Intent.ACTION_VIEW).apply { setDataAndType(Uri.parse(uri), "video/mp4"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK) }
    try { ctx.startActivity(i) } catch (_: Exception) {}
}

fun copyText(ctx: Context, label: String, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun ProjectsScreen(onOpen: (Long) -> Unit, onReselect: (Long) -> Unit, onOpenAuto: (Long) -> Unit = {}) {
    val app = R21App.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobs by app.dao.jobs().collectAsState(initial = emptyList())
    var confirmDelete by remember { mutableStateOf<JobEntity?>(null) }
    val autoProjects by app.dao.autoProjects().collectAsState(initial = emptyList())

    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        Text("Projetos e fila", style = MaterialTheme.typography.headlineMedium)
        if (autoProjects.isNotEmpty()) {
            Text("Edição Autônoma", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            autoProjects.forEach { ap -> Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onOpenAuto(ap.id) }) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(ap.name, style = MaterialTheme.typography.titleMedium)
                Text(br.r21.studio.auto.AutoStatus.label(ap.status) + if (ap.stage.isNotBlank() && ap.status in br.r21.studio.auto.AutoStatus.ACTIVE) " · ${ap.stage}" else "", color = MaterialTheme.colorScheme.secondary)
                if (ap.status in br.r21.studio.auto.AutoStatus.ACTIVE) LinearProgressIndicator(progress = { ap.progress }, modifier = Modifier.fillMaxWidth())
                if (ap.message.isNotBlank()) Text(ap.message, style = MaterialTheme.typography.bodySmall) } } }
            Text("Edição manual", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (jobs.isEmpty() && autoProjects.isEmpty()) Text("Nada por aqui ainda. Vá ao Estúdio, escolha um vídeo e toque em Gerar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(jobs, key = { it.id }) { j ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val th = rememberVideoThumb(Uri.parse(j.sourceUri), if (j.selTimeUs >= 0) j.selTimeUs else 1_000_000L)
                        if (th != null) Image(th.asImageBitmap(), null, Modifier.size(72.dp, 100.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(j.displayName.ifBlank { "Vídeo" }, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                            Text(JobStatus.label(j.status) + if (j.stage.isNotBlank() && j.status in JobStatus.ACTIVE) " · ${j.stage}" else "", color = if (j.status == JobStatus.ERRO) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                            if (j.status in JobStatus.ACTIVE) LinearProgressIndicator(progress = { j.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            if (j.message.isNotBlank()) Text(j.message, style = MaterialTheme.typography.bodySmall)
                            if (j.note.isNotBlank()) Text(j.note, style = MaterialTheme.typography.bodySmall)
                            if (j.coverage >= 0f) Text("Jogador rastreado em ${(j.coverage * 100).toInt()}% do vídeo", style = MaterialTheme.typography.bodySmall)
                            if (j.status == JobStatus.CONCLUIDO) Text("${j.outW}x${j.outH} · ${fmtSize(j.outSize)}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                when (j.status) {
                                    JobStatus.CONCLUIDO -> {
                                        Button(onClick = { playVideo(ctx, j.outputUri) }) { Text("Ver") }
                                        OutlinedButton(onClick = { shareVideo(ctx, j.outputUri) }) { Text("Enviar") }
                                    }
                                    JobStatus.PRONTO, JobStatus.ANALISANDO, JobStatus.RASTREANDO, JobStatus.RENDERIZANDO, JobStatus.FINALIZANDO ->
                                        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.setState(j.id, JobStatus.CANCELADO, 0f, "Cancelado", ""); Queue.cancel(ctx, j.id) } }) { Text("Cancelar") }
                                    else -> Button(onClick = { scope.launch(Dispatchers.IO) { app.dao.setState(j.id, JobStatus.PRONTO, 0f, "", ""); Queue.enqueue(ctx, j.id) } }) { Text("Repetir") }
                                }
                                OutlinedButton(onClick = { onOpen(j.id) }) { Text("Abrir") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (j.status != JobStatus.RENDERIZANDO && j.status != JobStatus.RASTREANDO) TextButton(onClick = { onReselect(j.id) }) { Text("Corrigir seleção") }
                                TextButton(onClick = { scope.launch(Dispatchers.IO) { swap(app, jobs, j, -1) } }) { Text("↑") }
                                TextButton(onClick = { scope.launch(Dispatchers.IO) { swap(app, jobs, j, 1) } }) { Text("↓") }
                                TextButton(onClick = { confirmDelete = j }) { Text("Excluir", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { j ->
        AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text("Excluir projeto?") },
            text = { Text("O projeto será removido da lista." + if (j.outputUri.isNotBlank()) " O vídeo exportado na galeria também será apagado." else " O vídeo original não é alterado.") },
            confirmButton = { TextButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    Queue.cancel(ctx, j.id)
                    if (j.outputUri.isNotBlank()) try { ctx.contentResolver.delete(Uri.parse(j.outputUri), null, null) } catch (_: Exception) {}
                    app.dao.deleteJob(j.id)
                }
                confirmDelete = null
            }) { Text("Excluir") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Voltar") } })
    }
}

private suspend fun swap(app: R21App, list: List<JobEntity>, j: JobEntity, d: Int) {
    val i = list.indexOfFirst { it.id == j.id }; val k = i + d
    if (i < 0 || k !in list.indices) return
    val a = list[i]; val b = list[k]
    val oa = if (a.orderIndex == b.orderIndex) i else a.orderIndex; val ob = if (a.orderIndex == b.orderIndex) k else b.orderIndex
    app.dao.setOrder(a.id, ob); app.dao.setOrder(b.id, oa)
}

/** Detalhe do job: prévia animada com a trilha em cache, novas versões (sem repetir IA), capas e textos. */
@Composable
fun JobDetailScreen(jobId: Long, onBack: () -> Unit) {
    val app = R21App.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val job by app.dao.jobFlow(jobId).collectAsState(initial = null)
    var track by remember { mutableStateOf<Track?>(null) }
    var cfg by remember { mutableStateOf<JobConfig?>(null) }
    val undo = remember { androidx.compose.runtime.mutableStateListOf<JobConfig>() }
    val redo = remember { androidx.compose.runtime.mutableStateListOf<JobConfig>() }
    fun commit(n: JobConfig) {
        val cur = cfg
        if (cur != null && cur != n) { undo.add(cur); if (undo.size > 50) undo.removeAt(0); redo.clear() }
        cfg = n
        job?.let { jb -> scope.launch(Dispatchers.IO) { app.dao.updateJob(jb.copy(configJson = n.toJson())) } } // autosave
    }
    var info by remember { mutableStateOf<br.r21.studio.domain.VideoInfo?>(null) }
    var msg by remember { mutableStateOf("") }
    var pub by remember { mutableStateOf<String?>(null) }
    var showPreview by remember { mutableStateOf(false) }

    LaunchedEffect(job?.id, job?.trackKey, job?.status) {
        val j = job ?: return@LaunchedEffect
        if (cfg == null) cfg = JobConfig.fromJson(j.configJson)
        withContext(Dispatchers.IO) {
            info = VideoProbe.probe(ctx, Uri.parse(j.sourceUri))
            if (j.trackKey.isNotBlank()) track = TrackStore.read(File(ctx.filesDir, "tracks/${j.trackKey}.trk"))
        }
    }
    val j = job
    val c = cfg
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← Voltar") }; Text("Projeto", style = MaterialTheme.typography.headlineSmall) }
        if (j == null || c == null) { Text("Carregando…"); return@Column }
        Text(j.displayName, style = MaterialTheme.typography.titleLarge)
        Text(JobStatus.label(j.status) + (if (j.message.isNotBlank()) " — ${j.message}" else ""))
        val inf = info
        if (inf != null && track != null) {
            Section("Prévia animada (mesmo motor da exportação)") {
                if (showPreview) ScenePreview(Uri.parse(j.sourceUri), inf, c, track, Modifier.fillMaxWidth())
                else Button(onClick = { showPreview = true }) { Text("Abrir prévia") }
                Text("Sobre a prévia: a seta e a tarja seguem o rastreamento salvo; os trechos incertos ficam sem marcador.", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (j.status == JobStatus.CONCLUIDO) {
            Section("Resultado") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { playVideo(ctx, j.outputUri) }) { Text("Reproduzir") }
                    OutlinedButton(onClick = { shareVideo(ctx, j.outputUri) }) { Text("Compartilhar") }
                }
                Text("${j.outW}x${j.outH} · ${fmtSize(j.outSize)}")
                if (j.note.isNotBlank()) Text(j.note, style = MaterialTheme.typography.bodySmall)
            }
        }
        Section("Nova versão com o mesmo rastreamento") {
            Text("Muda estilo/textos sem repetir a análise (usa o cache de rastreamento).", style = MaterialTheme.typography.bodySmall)
            val pool = Presets.ALL.filter { it.modality == c.modality || c.modality == Modality.PERSONALIZADO }
            ChipRow(pool, if (c.presetId == "auto") null else Presets.byId(c.presetId), { it.name }) { p -> commit(c.copy(presetId = p.id, arrow = null, foot = null, plate = null, intro = null, outro = null, marker = null, framing = null, paletteId = null, music = null, introSec = null, outroSec = null)) }
            Text("Texto superior"); ChipRow(Catalog.topTexts, c.texts.top, { it }) { commit(c.copy(texts = c.texts.copy(top = it))) }
            Button(onClick = {
                scope.launch(Dispatchers.IO) {
                    val nid = app.dao.insertJob(j.copy(id = 0, status = JobStatus.PRONTO, progress = 0f, stage = "", message = "", outputUri = "", note = "", configJson = c.toJson(), orderIndex = app.dao.maxOrder() + 1, createdAt = System.currentTimeMillis()))
                    Queue.enqueue(ctx, nid)
                }
                msg = "Nova versão enfileirada."
            }) { Text("Gerar nova versão") }
        }
        Section("Marcar lance confirmado") {
            Text("Só rotule lances que realmente aconteceram. O texto/efeito aparece no instante exato (usa o instante em que o vídeo está na prévia).", style = MaterialTheme.typography.bodySmall)
            ChipRow(Catalog.eventKinds, null, { it }) { kind ->
                val t = lastPreviewPos
                commit(c.copy(events = c.events + EventMark(t, kind, kind.uppercase()))); msg = "Lance \"$kind\" marcado em ${fmtTime(t)}. Gere uma nova versão para aplicar."
            }
        }
        Section("Editor: corte, câmera lenta, replay e congelar") {
            val dur = inf?.durationUs ?: j.durationUs
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = undo.isNotEmpty(), onClick = { val prev = undo.removeAt(undo.size - 1); redo.add(c); cfg = prev; scope.launch(Dispatchers.IO) { app.dao.updateJob(j.copy(configJson = prev.toJson())) } }) { Text("Desfazer") }
                OutlinedButton(enabled = redo.isNotEmpty(), onClick = { val nx = redo.removeAt(redo.size - 1); undo.add(c); cfg = nx; scope.launch(Dispatchers.IO) { app.dao.updateJob(j.copy(configJson = nx.toJson())) } }) { Text("Refazer") }
            }
            Text("Posição da prévia: ${fmtTime(lastPreviewPos)} · Corte: ${fmtTime(c.trimStartUs)} → ${fmtTime(if (c.trimEndUs > c.trimStartUs) c.trimEndUs else dur)}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { commit(c.copy(trimStartUs = lastPreviewPos.coerceIn(0, dur))) }) { Text("Início aqui") }
                OutlinedButton(onClick = { commit(c.copy(trimEndUs = lastPreviewPos.coerceIn(0, dur))) }) { Text("Fim aqui") }
                TextButton(onClick = { commit(c.copy(trimStartUs = 0, trimEndUs = 0)) }) { Text("Sem corte") }
            }
            var spd by remember { mutableStateOf(0.5f) }; var len by remember { mutableStateOf(2) }
            Text("Velocidade"); ChipRow(listOf(0.5f, 0.25f), spd, { "${it}x" }) { spd = it }
            Text("Duração do trecho"); ChipRow(listOf(1, 2, 3, 4), len, { "${it}s" }) { len = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { val t = lastPreviewPos; commit(c.copy(speedSegs = c.speedSegs + SpeedSeg(t, (t + len * 1_000_000L).coerceAtMost(dur), spd, false))) }) { Text("Câmera lenta aqui") }
                OutlinedButton(onClick = { val t = lastPreviewPos; commit(c.copy(speedSegs = c.speedSegs + SpeedSeg(t, (t + len * 1_000_000L).coerceAtMost(dur), spd, true))) }) { Text("Replay aqui") }
                OutlinedButton(onClick = { commit(c.copy(freezes = c.freezes + Freeze(lastPreviewPos, 1500))) }) { Text("Congelar") }
            }
            c.speedSegs.forEach { sg -> Row(verticalAlignment = Alignment.CenterVertically) { Text("${if (sg.replay) "Replay" else "Lenta"} ${fmtTime(sg.startUs)}–${fmtTime(sg.endUs)} ${sg.speed}x", Modifier.weight(1f)); TextButton(onClick = { commit(c.copy(speedSegs = c.speedSegs - sg)) }) { Text("Remover") } } }
            c.freezes.forEach { fz -> Row(verticalAlignment = Alignment.CenterVertically) { Text("Congelado em ${fmtTime(fz.tUs)} (${fz.holdMs} ms)", Modifier.weight(1f)); TextButton(onClick = { commit(c.copy(freezes = c.freezes - fz)) }) { Text("Remover") } } }
            c.events.forEach { ev -> Row(verticalAlignment = Alignment.CenterVertically) { Text("Lance ${ev.kind} em ${fmtTime(ev.tUs)}", Modifier.weight(1f)); TextButton(onClick = { commit(c.copy(events = c.events - ev)) }) { Text("Remover") } } }
            Text("As alterações são salvas automaticamente. Aplicam-se ao gerar uma nova versão (o rastreamento em cache é reaproveitado).", style = MaterialTheme.typography.bodySmall)
        }
        Section("Capa e textos de publicação") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = inf != null, onClick = {
                    scope.launch {
                        msg = "Gerando capas…"
                        val ok = withContext(Dispatchers.IO) { makeCovers(ctx, j, c, inf!!, track) }
                        msg = if (ok) "Capas salvas em Imagens/R21 Studio (1080×1920 e 1280×720)." else "Não foi possível gerar a capa."
                    }
                }) { Text("Gerar capas") }
                OutlinedButton(onClick = {
                    val prof = kotlinx.coroutines.runBlocking(Dispatchers.IO) { app.dao.profile(j.profileId) }
                    pub = PublishText.generate(PublishInput(c.modality, c.texts.name, c.texts.number, c.texts.club, c.texts.social.split("|").map { it.trim() }, c.texts.top.takeIf { c.texts.top in Catalog.eventKinds.map { k -> k.uppercase() } }.orEmpty(), "")).asText().also { _ -> prof?.let { } }
                }) { Text("Textos de publicação") }
            }
        }
        if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(24.dp))
    }
    pub?.let { t ->
        AlertDialog(onDismissRequest = { pub = null }, title = { Text("Textos de publicação") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(t) } },
            confirmButton = { TextButton(onClick = { copyText(ctx, "R21", t); pub = null }) { Text("Copiar tudo") } },
            dismissButton = { TextButton(onClick = { pub = null }) { Text("Fechar") } })
    }
}

@Volatile var lastPreviewPos: Long = 0L

private fun makeCovers(ctx: Context, j: JobEntity, cfg: JobConfig, info: br.r21.studio.domain.VideoInfo, track: Track?): Boolean {
    val uri = Uri.parse(j.sourceUri)
    val best = CoverMaker.rank(ctx, uri, info, track).firstOrNull() ?: return false
    val frame = CoverMaker.frameAt(ctx, uri, best.tUs) ?: return false
    val pal = cfg.palette(info)
    val title = cfg.texts.top.ifBlank { cfg.texts.name }
    val mono = cfg.texts.number.ifBlank { cfg.texts.name.take(2).uppercase().ifBlank { "R" } }
    var ok = true
    for ((w, h, n) in listOf(Triple(1080, 1920, "9x16"), Triple(1280, 720, "16x9"))) {
        val bmp = CoverMaker.compose(frame, w, h, title, cfg.texts.name.takeIf { cfg.texts.top.isNotBlank() }.orEmpty(), mono, pal)
        val f = File(ctx.cacheDir, "cover_${j.id}_$n.jpg")
        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        ok = ok && MediaStoreSaver.saveImage(ctx, f, "R21_capa_${j.id}_$n.jpg", "image/jpeg") != null
        f.delete(); bmp.recycle()
    }
    return ok
}

@Suppress("unused") private val nb = NBox(0f, 0f, 1f, 1f)
