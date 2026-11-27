package br.r21.studio.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.r21.studio.R21App
import br.r21.studio.auto.AutoQueue
import br.r21.studio.auto.AutoSettings
import br.r21.studio.auto.AutoStatus
import br.r21.studio.auto.AutoWorker
import br.r21.studio.auto.EditPlan
import br.r21.studio.auto.EditStyle
import br.r21.studio.auto.OutKind
import br.r21.studio.auto.ValidationReport
import br.r21.studio.cover.CoverMaker
import br.r21.studio.data.AutoOutputEntity
import br.r21.studio.domain.Modality
import br.r21.studio.render.MediaStoreSaver
import br.r21.studio.text.PublishInput
import br.r21.studio.text.PublishText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Novo projeto: seleção múltipla, resumo, requisitos e o botão Gerar automaticamente. */
@Composable
fun AutoNewProjectScreen(vm: AutoViewModel, onCreated: (Long) -> Unit, onSetup: (Int) -> Unit, onBack: () -> Unit) {
    val app = R21App.instance; val ctx = LocalContext.current
    val settings by app.autoPrefs.settings.collectAsState(initial = AutoSettings())
    val refs by app.dao.refs().collectAsState(initial = emptyList())
    val music by app.dao.music().collectAsState(initial = emptyList())
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addVideos(it) }
    val modelOk = remember { try { ctx.assets.list("models")?.contains("yolox_tiny.onnx") == true } catch (_: Exception) { false } }
    val valid = vm.draft.filter { it.info != null }
    val totalSec = valid.sumOf { it.info!!.durationUs } / 1_000_000
    val needRef = refs.isEmpty()
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← Voltar") }; Text("Novo projeto", style = MaterialTheme.typography.headlineSmall) }
        OutlinedTextField(vm.draftName, { vm.draftName = it }, label = { Text("Nome do projeto") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Modalidade destes vídeos (define a escola/clube e o @ que aparecem)")
        val mods = listOf("CAMPO" to "Campo", "FUTSAL" to "Futsal", "TREINO" to "Treino específico", "NEUTRO" to "Neutro (sem escola)")
        ChipRow(mods, mods.first { it.first == vm.draftModality }, { it.second }) { vm.draftModality = it.first }
        Button(onClick = { pick.launch(arrayOf("video/*")) }) { Text("Selecionar vídeos (vários)") }
        if (vm.busy) Text("Lendo vídeos…")
        vm.draft.forEachIndexed { i, v ->
            Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(v.name, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                    val inf = v.info
                    if (inf != null) Text("${inf.width}x${inf.height} · ${fmtTime(inf.durationUs)} · ${"%.0f".format(inf.fps)} fps · ${inf.mime.removePrefix("video/")} · ${if (inf.hasAudio) "com áudio" else "sem áudio"} · ${fmtSize(inf.sizeBytes)}" + if (inf.width < inf.height) " · vertical" else " · horizontal", style = MaterialTheme.typography.bodySmall)
                    if (v.error.isNotBlank()) Text(v.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (v.duplicateOfIndex >= 0) Text("Possível duplicata de “${vm.draft[v.duplicateOfIndex].name}” — será ignorada.", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { vm.remove(i) }) { Text("Remover") }
            } }
        }
        if (valid.isNotEmpty()) Section("Resumo") {
            Text("${valid.size} vídeo(s) válido(s) · ${totalSec / 60} min ${totalSec % 60} s no total")
            Text("Originais nunca são alterados. Saídas: ${settings.outputKinds().joinToString { it.label }} · estilo ${settings.editStyle().label}")
            Text("Tempo de processamento: depende do aparelho; o progresso mostrado é por etapa real (não há estimativa inventada).", style = MaterialTheme.typography.bodySmall)
        }
        if (!modelOk) Text("O modelo de detecção não está neste APK. Instale a versão completa.", color = MaterialTheme.colorScheme.error)
        if (needRef) Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
            Text("Falta a referência do atleta", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
            Text("Sem ela, o app não sabe quem é o Rodrigo e não irá marcar ninguém por conta própria. Cadastre uma vez (um toque no atleta em um vídeo).")
            Button(onClick = { onSetup(0) }) { Text("Cadastrar referência") }
        } }
        if (settings.musicEnabled && music.any { it.enabled } && !settings.licenseAck) Text("Músicas só serão usadas depois de você confirmar a licença (Configuração → Músicas).", color = MaterialTheme.colorScheme.secondary)
        if (settings.musicEnabled && music.none { it.enabled }) Text("Sem músicas cadastradas: os vídeos saem só com o som original e efeitos sonoros gerados.", style = MaterialTheme.typography.bodySmall)
        if (vm.message.isNotBlank()) Text(vm.message, color = MaterialTheme.colorScheme.error)
        Button(enabled = valid.isNotEmpty() && !needRef && modelOk, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(16.dp),
            onClick = { vm.start(settings, onCreated) }) { Text("GERAR AUTOMATICAMENTE", style = MaterialTheme.typography.titleLarge) }
    }
}

@Composable
fun AutoProjectScreen(projectId: Long, onBack: () -> Unit, onHome: () -> Unit, onSeed: (Long) -> Unit = {}) {
    val app = R21App.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val proj by app.dao.autoProjectFlow(projectId).collectAsState(initial = null)
    val videos by app.dao.autoVideosFlow(projectId).collectAsState(initial = emptyList())
    val outputs by app.dao.autoOutputsFlow(projectId).collectAsState(initial = emptyList())
    var planDlg by remember { mutableStateOf<AutoOutputEntity?>(null) }
    var regenDlg by remember { mutableStateOf(false) }
    var pubText by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf("") }
    var confirmDel by remember { mutableStateOf<AutoOutputEntity?>(null) }
    val p = proj ?: run { Text("Carregando…", Modifier.padding(16.dp)); return }
    val active = p.status in AutoStatus.ACTIVE
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← Voltar") }; Text(p.name, style = MaterialTheme.typography.headlineSmall) }
        Section("Andamento") {
            Text(AutoStatus.label(p.status) + if (p.stage.isNotBlank()) " — ${p.stage}" else "", color = if (p.status == AutoStatus.FALHOU) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
            if (active || p.status == AutoStatus.PAUSADO) LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth())
            if (p.message.isNotBlank()) Text(p.message, style = MaterialTheme.typography.bodySmall)
            Text("Etapas: importado → analisando → rastreando → planejando → gráficos → renderizando → validando → concluído", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!active && videos.isNotEmpty()) Button(onClick = { scope.launch(Dispatchers.IO) { app.dao.setAutoState(p.id, AutoStatus.IMPORTADO, "Na fila", 0f, ""); AutoQueue.enqueue(ctx, p.id, "full") } }) { Text("Analisar de novo (usa as marcações)") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) { OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.setAutoState(p.id, AutoStatus.PAUSADO, "Pausado", p.progress, "Pausado pelo usuário. Retome quando quiser."); AutoQueue.cancel(ctx, p.id) } }) { Text("Pausar") }
                    OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.setAutoState(p.id, AutoStatus.CANCELADO, "Cancelado", 0f, ""); AutoQueue.cancel(ctx, p.id) } }) { Text("Cancelar") } }
                if (p.status == AutoStatus.PAUSADO || p.status == AutoStatus.FALHOU || p.status == AutoStatus.CANCELADO) Button(onClick = { scope.launch(Dispatchers.IO) { app.dao.setAutoState(p.id, AutoStatus.IMPORTADO, "Na fila", 0f, ""); AutoQueue.enqueue(ctx, p.id, "full") } }) { Text(if (p.status == AutoStatus.PAUSADO) "Retomar" else "Tentar de novo") }
            }
        }
        Section("Vídeos (${videos.size})") {
            videos.forEach { v ->
                val nSeeds = remember(v.id, p.updatedAt) { br.r21.studio.auto.AutoSeeds.load(ctx, v.id).size }
                Column { Text(v.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) { OutlinedButton(enabled = !active, onClick = { onSeed(v.id) }) { Text(if (nSeeds > 0) "Marcar atleta ($nSeeds ponto(s))" else "Marcar atleta") }
                        if (nSeeds > 0) TextButton(enabled = !active, onClick = { br.r21.studio.auto.AutoSeeds.save(ctx, v.id, emptyList()); msg = "Marcações removidas. Analise de novo." }) { Text("Limpar") } }
                    Text("${v.status}" + (if (v.momentCount > 0 || v.status == "ANALISADO") " · ${v.momentCount} lance(s) candidato(s)" else "") + (if (v.athleteCoverage >= 0) " · atleta em ${(v.athleteCoverage * 100).toInt()}% do vídeo" else ""), style = MaterialTheme.typography.bodySmall)
                    if (v.error.isNotBlank()) Text(v.error, style = MaterialTheme.typography.bodySmall, color = if (v.status == "FALHOU") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary) }
            }
        }
        Section("Resultados (${outputs.size})") {
            if (outputs.isEmpty()) Text("Ainda não há vídeos. Eles aparecem aqui assim que o planejamento terminar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutKind.values().forEach { kind ->
                val list = outputs.filter { it.kind == kind.name }
                if (list.isNotEmpty()) { Text(kind.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    list.forEach { o ->
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(o.title, style = MaterialTheme.typography.titleMedium)
                            Text("${o.aspect} · ${o.durationMs / 1000} s · ${o.status}" + if (o.width > 0) " · ${o.width}x${o.height} · ${fmtSize(o.sizeBytes)}" else "", style = MaterialTheme.typography.bodySmall)
                            if (o.message.isNotBlank()) Text(o.message, style = MaterialTheme.typography.bodySmall, color = if (o.status == "FALHOU") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (o.approved != 0) Text(if (o.approved > 0) "✔ Aprovado por você" else "✖ Rejeitado por você", color = MaterialTheme.colorScheme.secondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (o.status == "CONCLUIDO") { Button(onClick = { playVideo(ctx, o.outputUri) }) { Text("Ver") }; OutlinedButton(onClick = { shareVideo(ctx, o.outputUri) }) { Text("Enviar") } }
                                if (o.status == "FALHOU") Button(onClick = { scope.launch(Dispatchers.IO) { app.dao.updateAutoOutput(o.copy(status = "PLANEJADO", message = "")); AutoQueue.enqueue(ctx, p.id, "render:${o.id}") } }) { Text("Tentar de novo") }
                                OutlinedButton(onClick = { planDlg = o }) { Text("Plano") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (o.status == "CONCLUIDO") { TextButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.updateAutoOutput(o.copy(approved = 1)) } }) { Text("Aprovar") }; TextButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.updateAutoOutput(o.copy(approved = -1)) } }) { Text("Rejeitar") }
                                    TextButton(onClick = { scope.launch { msg = if (withContext(Dispatchers.IO) { makeAutoCover(ctx, o) }) "Capa salva em Imagens/R21 Studio." else "Não foi possível gerar a capa." } }) { Text("Capa") }
                                    TextButton(onClick = { scope.launch { pubText = withContext(Dispatchers.IO) { publishFor(app, p.settingsJson, o) } } }) { Text("Textos") } }
                                TextButton(onClick = { confirmDel = o }) { Text("Excluir", color = MaterialTheme.colorScheme.error) }
                            }
                        } }
                    } }
            }
            if (outputs.isNotEmpty() && !active) OutlinedButton(onClick = { regenDlg = true }) { Text("Regenerar com outro estilo/música (sem repetir a análise)") }
            if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.height(20.dp))
    }
    planDlg?.let { o ->
        val plan = remember(o.planJson) { try { EditPlan.fromJson(o.planJson) } catch (_: Exception) { null } }
        val rep = remember(o.validationJson) { ValidationReport.fromJson(o.validationJson) }
        AlertDialog(onDismissRequest = { planDlg = null }, title = { Text("Plano editorial") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (plan == null) Text("Plano ilegível.") else {
                    Text(plan.summary); plan.music?.let { Text("Música: ${it.title} (início ${"%.1f".format(it.startSec)} s). ${it.reason}", style = MaterialTheme.typography.bodySmall) }
                    plan.segments.forEachIndexed { i, sg -> Text("${i + 1}. vídeo ${sg.videoId} ${fmtTime(sg.startUs)}–${fmtTime(sg.endUs)} ${if (sg.speed != 1f) "(${sg.speed}x) " else ""}· ${sg.type} (conf. ${"%.2f".format(sg.typeConf)}, atleta ${"%.2f".format(sg.athleteConf)})\n   ${sg.reason}" + if (sg.label.isNotBlank()) "\n   Rótulo na tela: ${sg.label}" else "\n   Sem rótulo (neutro)", style = MaterialTheme.typography.bodySmall) }
                    plan.warnings.forEach { Text("⚠ $it", style = MaterialTheme.typography.bodySmall) }
                }
                rep?.let { Text("Revisão do arquivo: " + (if (it.ok) "aprovado" else "reprovado") + "\n" + it.metrics.entries.joinToString("\n") { e -> "• ${e.key}: ${e.value}" } + it.issues.joinToString("") { i -> "\n${if (i.error) "✖" else "⚠"} ${i.message}" }, style = MaterialTheme.typography.bodySmall) }
            } }, confirmButton = { TextButton(onClick = { planDlg = null }) { Text("Fechar") } })
    }
    if (regenDlg) {
        var style by remember { mutableStateOf(EditStyle.DINAMICO) }; var music by remember { mutableStateOf(true) }
        AlertDialog(onDismissRequest = { regenDlg = false }, title = { Text("Regenerar") }, text = { Column {
            ChipRow(EditStyle.values().toList(), style, { it.label }) { style = it }; SwitchRow("Usar música", music) { music = it }
            Text("Reaproveita rastreamento e análise em cache; só planeja e renderiza de novo.", style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { regenDlg = false; scope.launch(Dispatchers.IO) { app.dao.setAutoState(p.id, AutoStatus.IMPORTADO, "Na fila", 0f, ""); AutoQueue.enqueue(ctx, p.id, "replan", org.json.JSONObject().put("style", style.name).put("music", music).toString()) } }) { Text("Regenerar") } },
            dismissButton = { TextButton(onClick = { regenDlg = false }) { Text("Cancelar") } })
    }
    pubText?.let { t -> AlertDialog(onDismissRequest = { pubText = null }, title = { Text("Título, descrição e tags") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(t) } },
        confirmButton = { TextButton(onClick = { copyText(ctx, "R21", t); pubText = null }) { Text("Copiar tudo") } }, dismissButton = { TextButton(onClick = { pubText = null }) { Text("Fechar") } }) }
    confirmDel?.let { o -> AlertDialog(onDismissRequest = { confirmDel = null }, title = { Text("Excluir este vídeo?") }, text = { Text("Remove o resultado da lista e da galeria.") },
        confirmButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { if (o.outputUri.isNotBlank()) try { ctx.contentResolver.delete(Uri.parse(o.outputUri), null, null) } catch (_: Exception) {}; app.dao.deleteAutoOutput(o.id) }; confirmDel = null }) { Text("Excluir") } },
        dismissButton = { TextButton(onClick = { confirmDel = null }) { Text("Cancelar") } }) }
}

private fun makeAutoCover(ctx: android.content.Context, o: AutoOutputEntity): Boolean {
    val uri = Uri.parse(o.outputUri); val dur = o.durationMs * 1000
    val frame = CoverMaker.frameAt(ctx, uri, (dur * 0.3).toLong()) ?: return false
    val st = AutoWorker.settingsFromJson("{}")
    val pal = br.r21.studio.domain.Palettes.RED
    val mono = "R21"
    var ok = true
    for ((w, h, n) in listOf(Triple(1080, 1920, "9x16"), Triple(1280, 720, "16x9"))) {
        val bmp = CoverMaker.compose(frame, w, h, o.title.substringBefore(" · "), "", mono, pal)
        val f = File(ctx.cacheDir, "cover_${o.id}_$n.jpg"); f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        ok = ok && MediaStoreSaver.saveImage(ctx, f, "R21_capa_${o.id}_$n.jpg", "image/jpeg") != null; f.delete(); bmp.recycle()
    }
    return ok
}

private fun publishFor(app: R21App, settingsJson: String, o: AutoOutputEntity): String {
    val s = AutoWorker.settingsFromJson(settingsJson)
    val plan = try { EditPlan.fromJson(o.planJson) } catch (_: Exception) { null }
    // só usa um lance como rótulo se houve rótulo confiável no plano; senão, texto neutro
    val label = plan?.segments?.map { it.label }?.filter { it.isNotBlank() }?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key?.lowercase()?.replaceFirstChar { it.uppercase() } ?: ""
    return PublishText.generate(PublishInput(runCatching { Modality.valueOf(s.modality) }.getOrDefault(Modality.CAMPO), s.athleteName, s.number, s.club, s.social.split("|", "\n").map { it.trim() }.filter { it.isNotEmpty() }, label)).asText()
}
