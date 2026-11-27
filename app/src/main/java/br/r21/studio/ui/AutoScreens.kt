package br.r21.studio.ui

import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.r21.studio.R21App
import br.r21.studio.auto.AutoQueue
import br.r21.studio.auto.AutoSettings
import br.r21.studio.auto.AutoStatus
import br.r21.studio.auto.AudioDecoder
import br.r21.studio.auto.EditPlan
import br.r21.studio.auto.EditStyle
import br.r21.studio.auto.MusicService
import br.r21.studio.auto.OutKind
import br.r21.studio.auto.ValidationReport
import br.r21.studio.auto.VideoAnalyzer
import br.r21.studio.cover.CoverMaker
import br.r21.studio.data.AthleteRefEntity
import br.r21.studio.data.AutoOutputEntity
import br.r21.studio.domain.Modality
import br.r21.studio.domain.Palette
import br.r21.studio.domain.Quality
import br.r21.studio.render.MediaStoreSaver
import br.r21.studio.text.PublishInput
import br.r21.studio.text.PublishText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun AutoHomeScreen(onNew: () -> Unit, onSetup: (Int) -> Unit, onOpen: (Long) -> Unit, onBack: () -> Unit) {
    val app = R21App.instance
    val settings by app.autoPrefs.settings.collectAsState(initial = AutoSettings())
    val refs by app.dao.refs().collectAsState(initial = emptyList())
    val music by app.dao.music().collectAsState(initial = emptyList())
    val projects by app.dao.autoProjects().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var confirmDel by remember { mutableStateOf<Long?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← Voltar") }; Text("Edição Autônoma", style = MaterialTheme.typography.headlineMedium) }
        Text("Configure uma vez, escolha vários vídeos e toque em Gerar. O app acha o atleta, escolhe os lances, edita, coloca música e gráficos e exporta — tudo no celular.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onNew, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(16.dp)) { Text("NOVO PROJETO", style = MaterialTheme.typography.titleLarge) }
        Section("Configuração (uma vez)") {
            @Composable fun row(ok: Boolean, text: String, tab: Int) = Row(Modifier.fillMaxWidth().clickable { onSetup(tab) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text((if (ok) "✔ " else "○ ") + text, Modifier.weight(1f), color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error); TextButton(onClick = { onSetup(tab) }) { Text("Abrir") } }
            row(refs.isNotEmpty(), "Atleta: ${settings.athleteName} · ${refs.size} referência(s) de uniforme", 0)
            row(music.any { it.enabled } && settings.licenseAck, "Músicas: ${music.count { it.enabled }} ativa(s)" + if (!settings.licenseAck) " (confirme a licença)" else "", 1)
            row(true, "Abertura: " + (if (settings.introUri.isNotBlank()) "arquivo seu" else "gerada pelo app") + " · Encerramento: " + (if (settings.outroUri.isNotBlank()) "arquivo seu" else "gerado pelo app"), 2)
            row(true, "Estilo: ${settings.editStyle().label} · saídas: ${settings.outputKinds().joinToString { it.label }}", 3)
        }
        Section("Projetos") {
            if (projects.isEmpty()) Text("Nenhum projeto ainda.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            projects.forEach { p ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(p.id) }) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        Text(AutoStatus.label(p.status) + if (p.stage.isNotBlank() && p.status in AutoStatus.ACTIVE) " · ${p.stage}" else "", color = if (p.status == AutoStatus.FALHOU) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                        if (p.status in AutoStatus.ACTIVE) LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth())
                        if (p.message.isNotBlank()) Text(p.message, style = MaterialTheme.typography.bodySmall)
                        Row { TextButton(onClick = { onOpen(p.id) }) { Text("Abrir") }; TextButton(onClick = { confirmDel = p.id }) { Text("Excluir", color = MaterialTheme.colorScheme.error) } }
                    }
                }
            }
        }
    }
    confirmDel?.let { pid ->
        AlertDialog(onDismissRequest = { confirmDel = null }, title = { Text("Excluir projeto?") }, text = { Text("Remove o projeto, as análises e os vídeos gerados dele na galeria. Os vídeos originais não são alterados.") },
            confirmButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { AutoQueue.cancel(app, pid); app.dao.autoOutputs(pid).forEach { o -> if (o.outputUri.isNotBlank()) try { app.contentResolver.delete(Uri.parse(o.outputUri), null, null) } catch (_: Exception) {} }
                app.dao.deleteAutoOutputs(pid); app.dao.deleteAutoVideos(pid); app.dao.deleteAutoProject(pid) }; confirmDel = null }) { Text("Excluir") } },
            dismissButton = { TextButton(onClick = { confirmDel = null }) { Text("Cancelar") } })
    }
}

@Composable
fun AutoSetupScreen(startTab: Int, onAddRef: () -> Unit, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(startTab) }
    val tabs = listOf("Atleta", "Músicas", "Abertura/Fim", "Estilo")
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← Voltar") }; Text("Configuração", style = MaterialTheme.typography.headlineSmall) }
        TabRow(selectedTabIndex = tab) { tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) } }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            when (tab) { 0 -> AthleteTab(onAddRef); 1 -> MusicTab(); 2 -> IntroOutroTab(); else -> StyleTab() }
        }
    }
}

/** Campo de texto que NÃO grava a cada letra (isso fazia o texto "pular"): mantém estado local e salva após uma pausa ou ao sair. */
@Composable
fun PersistedField(label: String, value: String, modifier: Modifier = Modifier, singleLine: Boolean = true, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    var dirty by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(value) { if (!dirty) text = value }
    androidx.compose.runtime.LaunchedEffect(text, dirty) { if (dirty) { kotlinx.coroutines.delay(600); onSave(text); dirty = false } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (dirty) onSave(text) } }
    OutlinedTextField(text, { text = it; dirty = true }, label = { Text(label) }, singleLine = singleLine, modifier = modifier.fillMaxWidth())
}

@Composable
private fun AthleteTab(onAddRef: () -> Unit) {
    val app = R21App.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val s by app.autoPrefs.settings.collectAsState(initial = AutoSettings())
    val refs by app.dao.refs().collectAsState(initial = emptyList())
    var confirm by remember { mutableStateOf("") }
    fun upd(f: (AutoSettings) -> AutoSettings) { scope.launch { app.autoPrefs.update(f) } }
    Section("Perfil do atleta") {
        PersistedField("Nome", s.athleteName) { v -> upd { c -> c.copy(athleteName = v) } }
        PersistedField("Camisa", s.number) { v -> upd { c -> c.copy(number = v) } }
        PersistedField("Pé dominante", s.foot) { v -> upd { c -> c.copy(foot = v) } }
        Text("Cor principal"); ChipRow(listOf(0xFFE10B1F.toInt(), 0xFFFFC53D.toInt(), 0xFF00F0A8.toInt(), 0xFF2F80FF.toInt(), 0xFFFFFFFF.toInt()), s.primaryColor, { "●" }) { col -> upd { c -> c.copy(primaryColor = col) } }
        Text("A modalidade (campo, futsal, específico) NÃO é fixa aqui: você escolhe em cada projeto. A camisa 21 e o pé esquerdo não são usados como prova de identidade — só a aparência do uniforme/corpo em movimento + continuidade no tempo. Sem reconhecimento facial.", style = MaterialTheme.typography.bodySmall)
    }
    Section("Redes do próprio atleta (aparecem em qualquer modalidade)") {
        PersistedField("Canal/perfil dele (ex.: YouTube @... | Instagram @...)", s.ownSocial) { v -> upd { c -> c.copy(ownSocial = v) } }
    }
    Section("Campo — escola/clube e o @ DA ESCOLA") {
        PersistedField("Escola/clube", s.clubCampo) { v -> upd { c -> c.copy(clubCampo = v) } }
        PersistedField("@ da escola/clube", s.socialCampo) { v -> upd { c -> c.copy(socialCampo = v) } }
    }
    Section("Futsal — escola/clube e o @ DO CLUBE") {
        PersistedField("Escola/clube", s.clubFutsal) { v -> upd { c -> c.copy(clubFutsal = v) } }
        PersistedField("@ do clube", s.socialFutsal) { v -> upd { c -> c.copy(socialFutsal = v) } }
    }
    Section("Treino específico — opcional") {
        PersistedField("Escola/treinador", s.clubTreino) { v -> upd { c -> c.copy(clubTreino = v) } }
        PersistedField("@ (se houver)", s.socialTreino) { v -> upd { c -> c.copy(socialTreino = v) } }
    }
    Section("Referências do atleta (uniformes)") {
        Text("Aponte o atleta em um vídeo (você escolhe a pessoa na tela). Cadastre um uniforme diferente por referência. Ficam só neste aparelho e você pode apagar.", style = MaterialTheme.typography.bodySmall)
        refs.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val bmp = remember(r.thumbPath) { try { BitmapFactory.decodeFile(r.thumbPath)?.asImageBitmap() } catch (_: Exception) { null } }
                if (bmp != null) Image(bmp, null, Modifier.size(56.dp, 84.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                Text(r.label, Modifier.weight(1f))
                TextButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.deleteRef(r.id); try { File(r.thumbPath).delete() } catch (_: Exception) {} } }) { Text("Apagar") }
            }
        }
        Button(onClick = onAddRef) { Text("Adicionar referência") }
        OutlinedButton(onClick = { confirm = "refs" }, enabled = refs.isNotEmpty()) { Text("Apagar todas as referências") }
        OutlinedButton(onClick = { confirm = "cache" }) { Text("Apagar análises (dados derivados)") }
    }
    if (confirm.isNotEmpty()) AlertDialog(onDismissRequest = { confirm = "" }, title = { Text("Confirmar exclusão") },
        text = { Text(if (confirm == "refs") "Apaga todas as referências de uniforme e suas miniaturas." else "Apaga rastreamentos e análises em cache dos projetos; poderão ser refeitos.") },
        confirmButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { if (confirm == "refs") { app.dao.refsOnce().forEach { try { File(it.thumbPath).delete() } catch (_: Exception) {} }; app.dao.deleteAllRefs() } else File(ctx.filesDir, "auto").deleteRecursively(); confirm = "" } }) { Text("Apagar") } },
        dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Cancelar") } })
}

private var musicPlayer: MediaPlayer? = null

@Composable
private fun MusicTab() {
    val app = R21App.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val s by app.autoPrefs.settings.collectAsState(initial = AutoSettings())
    val music by app.dao.music().collectAsState(initial = emptyList())
    var busy by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch { for (u in uris) { busy = "Analisando ${u.lastPathSegment}…"; withContext(Dispatchers.IO) {
            val name = try { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } } catch (_: Exception) { null } ?: "faixa"
            MusicService.import(ctx, u, name) }; busy = "" } }
    }
    Section("Biblioteca musical") {
        Text(MusicService.LICENSE_WARNING, color = MaterialTheme.colorScheme.secondary)
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(s.licenseAck, { v -> scope.launch { app.autoPrefs.update { it.copy(licenseAck = v) } } }); Text("Declaro que tenho licença para usar estas músicas.", Modifier.weight(1f)) }
        SwitchRow("Usar música nos vídeos", s.musicEnabled) { v -> scope.launch { app.autoPrefs.update { it.copy(musicEnabled = v) } } }
        Button(onClick = { pick.launch(arrayOf("audio/*")) }) { Text("Adicionar músicas") }
        if (busy.isNotEmpty()) Text(busy)
        Text("O app mede BPM, batidas e energia localmente (sem internet) e escolhe a faixa e o trecho que combinam com os lances.", style = MaterialTheme.typography.bodySmall)
        music.forEach { m ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(m.title, style = MaterialTheme.typography.titleMedium)
                    Text(if (m.error.isNotBlank()) m.error else "${m.durationMs / 60000}:${"%02d".format(m.durationMs / 1000 % 60)} · ${"%.0f".format(m.bpm)} BPM (confiança ${"%.0f".format(m.bpmConf * 100)}%)", style = MaterialTheme.typography.bodySmall,
                        color = if (m.error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.Switch(m.enabled && m.error.isBlank(), { v -> scope.launch(Dispatchers.IO) { app.dao.updateMusic(m.copy(enabled = v)) } }, enabled = m.error.isBlank())
                        OutlinedButton(onClick = { try { musicPlayer?.release(); musicPlayer = MediaPlayer().apply { setDataSource(ctx, Uri.parse(m.uri)); prepare(); seekTo((m.durationMs / 3).toInt()); start() } } catch (_: Exception) {} }) { Text("Ouvir") }
                        OutlinedButton(onClick = { try { musicPlayer?.stop(); musicPlayer?.release(); musicPlayer = null } catch (_: Exception) {} }) { Text("Parar") }
                        TextButton(onClick = { scope.launch(Dispatchers.IO) { app.dao.deleteMusic(m.id); try { File(m.analysisPath).delete() } catch (_: Exception) {} } }) { Text("Remover") }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntroOutroTab() {
    val app = R21App.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val s by app.autoPrefs.settings.collectAsState(initial = AutoSettings())
    var preview by remember { mutableStateOf<Uri?>(null) }
    fun persist(u: Uri) { try { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {} }
    val pickIntro = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { persist(u); scope.launch { app.autoPrefs.update { it.copy(introUri = u.toString()) } } } }
    val pickOutro = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { persist(u); scope.launch { app.autoPrefs.update { it.copy(outroUri = u.toString()) } } } }
    val modes = listOf("auto" to "Automático", "short" to "Curta", "full" to "Completa", "omit" to "Omitir")
    Section("Abertura") {
        Text(if (s.introUri.isBlank()) "Nenhum arquivo: o app gera a abertura (monograma/nome/modalidade)." else "Arquivo cadastrado.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickIntro.launch(arrayOf("video/*")) }) { Text(if (s.introUri.isBlank()) "Escolher vídeo" else "Substituir") }
            if (s.introUri.isNotBlank()) { OutlinedButton(onClick = { preview = Uri.parse(s.introUri) }) { Text("Prévia") }; TextButton(onClick = { scope.launch { app.autoPrefs.update { it.copy(introUri = "") } } }) { Text("Remover") } }
        }
        ChipRow(modes, modes.first { it.first == s.introMode }, { it.second }) { m -> scope.launch { app.autoPrefs.update { it.copy(introMode = m.first) } } }
    }
    Section("Encerramento") {
        Text(if (s.outroUri.isBlank()) "Nenhum arquivo: o app gera o encerramento com a identidade do canal." else "Arquivo cadastrado.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickOutro.launch(arrayOf("video/*")) }) { Text(if (s.outroUri.isBlank()) "Escolher vídeo" else "Substituir") }
            if (s.outroUri.isNotBlank()) { OutlinedButton(onClick = { preview = Uri.parse(s.outroUri) }) { Text("Prévia") }; TextButton(onClick = { scope.launch { app.autoPrefs.update { it.copy(outroUri = "") } } }) { Text("Remover") } }
        }
        ChipRow(modes, modes.first { it.first == s.outroMode }, { it.second }) { m -> scope.launch { app.autoPrefs.update { it.copy(outroMode = m.first) } } }
        Text("Ajustes automáticos: escala/recorte sem distorção para a orientação e resolução da saída; áudio entra na mixagem com volume controlado; duração limitada (curta 3 s / completa 8 s).", style = MaterialTheme.typography.bodySmall)
    }
    preview?.let { u ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("Prévia") }, text = { val pl = rememberPlayer(u, exact = false, volume = 1f); LaunchedEffect(pl) { pl.playWhenReady = true }; VideoSurface(pl, Modifier.fillMaxWidth().height(320.dp)) },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Fechar") } })
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StyleTab() {
    val app = R21App.instance; val scope = rememberCoroutineScope()
    val s by app.autoPrefs.settings.collectAsState(initial = AutoSettings())
    fun upd(f: (AutoSettings) -> AutoSettings) { scope.launch { app.autoPrefs.update(f) } }
    Section("Estilo de edição") {
        ChipRow(EditStyle.values().toList(), s.editStyle(), { it.label }) { e -> upd { c -> c.copy(style = e.name) } }
        Text("Vídeos a gerar")
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutKind.values().forEach { k -> androidx.compose.material3.FilterChip(selected = k in s.outputKinds(), onClick = { upd { c -> val cur = c.outputKinds().toMutableSet(); if (k in cur) cur.remove(k) else cur.add(k); c.copy(outputs = (if (cur.isEmpty()) setOf(OutKind.SHORT) else cur).joinToString(",") { it.name }) } }, label = { Text(k.label) }) }
        }
        Text("Duração alvo: ${s.targetMinSec.toInt()}–${s.targetMaxSec.toInt()} s (nunca é preenchida com conteúdo inventado)")
        Slider(s.targetMinSec, { v -> upd { c -> c.copy(targetMinSec = v.coerceAtMost(c.targetMaxSec)) } }, valueRange = 8f..60f)
        Slider(s.targetMaxSec, { v -> upd { c -> c.copy(targetMaxSec = v.coerceAtLeast(c.targetMinSec)) } }, valueRange = 15f..180f)
        SwitchRow("Replay em câmera lenta (só se a fonte tiver ≥ 50 fps)", s.slowmo) { v -> upd { c -> c.copy(slowmo = v) } }
        SwitchRow("Preservar som ambiente/torcida/bola (com música em ducking)", s.preserveAmbient) { v -> upd { c -> c.copy(preserveAmbient = v) } }
    }
    Section("Qualidade") {
        ChipRow(Quality.values().toList(), runCatching { Quality.valueOf(s.quality) }.getOrNull(), { it.label }) { q -> upd { c -> c.copy(quality = q.name) } }
        val res = listOf(1280 to "720p econômico", 1920 to "1080p (padrão)", 3840 to "4K (se a fonte e o aparelho suportarem)")
        ChipRow(res, res.firstOrNull { it.first == s.resolutionH }, { it.second }) { r -> upd { c -> c.copy(resolutionH = r.first) } }
    }
}

/** Fluxo de cadastro de referência: escolher um vídeo, tocar no atleta (caixa detectada) e salvar a aparência do uniforme. */
@Composable
fun AutoReferenceScreen(onDone: () -> Unit) {
    val app = R21App.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var info by remember { mutableStateOf<br.r21.studio.domain.VideoInfo?>(null) }
    var label by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { try { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        scope.launch { info = withContext(Dispatchers.IO) { br.r21.studio.tracking.VideoProbe.probe(ctx, u) }; uri = u.takeIf { info != null }; if (info == null) msg = "Vídeo não suportado." } } }
    val u = uri; val inf = info
    if (u == null || inf == null) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Nova referência do atleta", style = MaterialTheme.typography.headlineSmall)
            Text("Escolha um vídeo em que o atleta apareça com o uniforme que você quer reconhecer. Depois pause num momento bem visível e toque nele.")
            OutlinedTextField(label, { label = it }, label = { Text("Nome da referência (ex.: Uniforme amarelo)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { pick.launch(arrayOf("video/*")) }) { Text("Escolher vídeo") }
            if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onDone) { Text("Cancelar") }
        }
    } else {
        SelectPlayerScreen(u, inf, 0, null, "Toque no atleta (referência)", emptyList(), emptyList(), allowMarks = false, onConfirm = { t, box, _, _ ->
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    val bmp = VideoAnalyzer.grab(ctx, u, t) ?: return@withContext false
                    val a = VideoAnalyzer.appearanceAt(ctx, u, t, box) ?: VideoAnalyzer.appearanceFrom(bmp, box)
                    val dir = File(ctx.filesDir, "refs").apply { mkdirs() }
                    val f = File(dir, "ref_${System.currentTimeMillis()}.jpg")
                    val x0 = (box.l * bmp.width).toInt().coerceIn(0, bmp.width - 2); val y0 = (box.t * bmp.height).toInt().coerceIn(0, bmp.height - 2)
                    val crop = android.graphics.Bitmap.createBitmap(bmp, x0, y0, ((box.w * bmp.width).toInt()).coerceIn(2, bmp.width - x0), ((box.h * bmp.height).toInt()).coerceIn(2, bmp.height - y0))
                    f.outputStream().use { crop.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                    app.dao.insertRef(AthleteRefEntity(label = label.ifBlank { "Referência ${System.currentTimeMillis() / 1000 % 10000}" }, torso = VideoAnalyzer.floatsToBytes(a.torso), legs = VideoAnalyzer.floatsToBytes(a.legs), thumbPath = f.absolutePath))
                    true
                }
                if (ok) onDone() else msg = "Não foi possível ler o quadro."
            }
        }, onBack = onDone)
    }
}
