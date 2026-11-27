package br.r21.studio.ui

import android.content.Context
import android.media.MediaPlayer
import android.os.StatFs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.r21.studio.BuildConfig
import br.r21.studio.R21App
import br.r21.studio.audio.Sfx
import br.r21.studio.audio.SfxEvent
import br.r21.studio.audio.Synth
import br.r21.studio.backup.Backup
import br.r21.studio.data.JobStatus
import br.r21.studio.data.ProfileEntity
import br.r21.studio.data.SavedStyleEntity
import br.r21.studio.domain.Catalog
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.Modality
import br.r21.studio.domain.MusicStyle
import br.r21.studio.domain.Perf
import br.r21.studio.domain.Presets
import br.r21.studio.domain.Quality
import br.r21.studio.text.PublishInput
import br.r21.studio.text.PublishText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.File

@Composable
fun HomeScreen(vm: StudioViewModel, onNew: () -> Unit, onBatch: () -> Unit, onProjects: () -> Unit, onOpen: (Long) -> Unit, onAuto: () -> Unit = {}) {
    val ctx = LocalContext.current
    val jobs by R21App.instance.dao.jobs().collectAsState(initial = emptyList())
    val active = jobs.count { it.status in JobStatus.ACTIVE || it.status == JobStatus.PRONTO }
    val done = jobs.filter { it.status == JobStatus.CONCLUIDO }
    val free = remember { StatFs(ctx.filesDir.path).availableBytes }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { u -> if (u.isNotEmpty()) { vm.addUris(u); onNew() } }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { vm.addUris(listOf(u)); onNew() } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("R21 STUDIO IA", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text("Seu vídeo bruto vira um vídeo profissional. Tudo é gerado no próprio celular, sem internet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onAuto, modifier = Modifier.fillMaxWidth().height(72.dp), shape = RoundedCornerShape(16.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC53D), contentColor = Color.Black)) { Text("EDIÇÃO AUTÔNOMA", style = MaterialTheme.typography.titleLarge) }
        Button(onClick = { pickOne.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth().height(72.dp), shape = RoundedCornerShape(16.dp)) { Text("NOVO VÍDEO", style = MaterialTheme.typography.titleLarge) }
        OutlinedButton(onClick = { pick.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(16.dp)) { Text("EDITAR EM LOTE", style = MaterialTheme.typography.titleMedium) }
        Section("Status") {
            Text("Fila: $active em andamento/aguardando · Concluídos: ${done.size}")
            Text("Espaço livre: ${fmtSize(free)}")
            TextButton(onClick = onProjects) { Text("Ver fila e projetos") }
        }
        if (done.isNotEmpty()) Section("Recentes") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(done.take(10), key = { it.id }) { j ->
                    Column(Modifier.width(100.dp).clickable { onOpen(j.id) }) {
                        val th = rememberVideoThumb(android.net.Uri.parse(j.outputUri), 1_000_000L, key = j.outputUri)
                        Box(Modifier.size(100.dp, 140.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)) { if (th != null) Image(th.asImageBitmap(), null, Modifier.size(100.dp, 140.dp), contentScale = ContentScale.Crop) }
                        Text(j.displayName, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
fun AthletesScreen(onBack: () -> Unit) {
    val dao = R21App.instance.dao
    val scope = rememberCoroutineScope()
    val list by dao.profiles().collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<ProfileEntity?>(null) }
    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = onBack) { Text("← Voltar") }; Text("Atletas", style = MaterialTheme.typography.headlineSmall) }
        Text("Perfis são só dados de texto que você digita (não são modelos biométricos). Idade e outros dados ficam ocultos por padrão.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { editing = ProfileEntity() }) { Text("Novo atleta") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { p ->
                Card(Modifier.fillMaxWidth().clickable { editing = p }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(p.sportName.ifBlank { p.fullName }, style = MaterialTheme.typography.titleMedium)
                        Text("${p.modality} · #${p.number} · ${p.club}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    editing?.let { p0 ->
        var p by remember(p0) { mutableStateOf(p0) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Atleta") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    @Composable fun f(l: String, v: String, s: (String) -> Unit, single: Boolean = true) = OutlinedTextField(v, s, label = { Text(l) }, singleLine = single, modifier = Modifier.fillMaxWidth())
                    f("Nome completo", p.fullName, { p = p.copy(fullName = it) }); f("Nome esportivo", p.sportName, { p = p.copy(sportName = it) })
                    f("Número", p.number, { p = p.copy(number = it) }); f("Posição", p.position, { p = p.copy(position = it) }); f("Pé dominante", p.foot, { p = p.copy(foot = it) })
                    f("Idade (opcional, oculta por padrão)", p.age, { p = p.copy(age = it) }); f("Clube / escola", p.club, { p = p.copy(club = it) })
                    Text("Modalidade"); ChipRow(Modality.values().toList(), runCatching { Modality.valueOf(p.modality) }.getOrNull(), { it.label }) { p = p.copy(modality = it.name) }
                    f("Redes sociais (uma por linha)", p.socials, { p = p.copy(socials = it) }, false)
                    Text("Cor da identidade"); ChipRow(listOf(0xFFE10B1F.toInt(), 0xFFFFC53D.toInt(), 0xFF00F0A8.toInt(), 0xFF2F80FF.toInt(), 0xFFFFFFFF.toInt()), p.primaryColor, { "●" }) { p = p.copy(primaryColor = it) }
                    Text("Monograma gerado: " + (p.number.ifBlank { p.sportName.take(2).uppercase().ifBlank { "R" } }), color = Color(p.primaryColor))
                }
            },
            confirmButton = { TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.upsertProfile(p) }; editing = null }) { Text("Salvar") } },
            dismissButton = { Row { if (p.id != 0L) TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.deleteProfile(p.id) }; editing = null }) { Text("Excluir") }; TextButton(onClick = { editing = null }) { Text("Cancelar") } } })
    }
}

@Composable
fun LibraryScreen(vm: StudioViewModel, onUse: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    val tabs = listOf("Estilos", "Elementos", "Sons", "Textos", "Fontes")
    Column(Modifier.fillMaxWidth()) {
        Text("Biblioteca", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(12.dp))
        TabRow(selectedTabIndex = tab) { tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) } }
        when (tab) {
            0 -> StylesTab(vm, onUse)
            1 -> ElementsTab()
            2 -> SoundsTab()
            3 -> TextsTab()
            else -> FontsTab()
        }
    }
}

@Composable
private fun StylesTab(vm: StudioViewModel, onUse: () -> Unit) {
    val dao = R21App.instance.dao; val scope = rememberCoroutineScope()
    val saved by dao.styles().collectAsState(initial = emptyList())
    LazyColumn(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("18 modelos distintos, pré-visualizados pelo mesmo motor da exportação (cena sintética, sem vídeos pessoais).", style = MaterialTheme.typography.bodySmall) }
        items(Presets.ALL, key = { it.id }) { p ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StylePreview(JobConfig(presetId = p.id, modality = p.modality, texts = br.r21.studio.domain.Texts(top = p.topText)), Modifier.size(120.dp, 213.dp).clip(RoundedCornerShape(10.dp)))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium); Text(p.description, style = MaterialTheme.typography.bodySmall)
                        Text("Indicador: ${Catalog.arrows[p.arrow]}\nTarja: ${Catalog.plates[p.plate]}\nAbertura: ${Catalog.intros[p.intro]}\nTrilha: ${p.music.label}", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { vm.config = vm.config.copy(modality = p.modality); vm.applyPreset(p); onUse() }) { Text("Usar") }
                        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { dao.upsertStyle(SavedStyleEntity(name = p.name + " (cópia)", configJson = JobConfig(presetId = p.id, modality = p.modality).toJson())) } }) { Text("Duplicar / favoritar") }
                    }
                }
            }
        }
        if (saved.isNotEmpty()) item { Text("Meus estilos favoritos", style = MaterialTheme.typography.titleMedium) }
        items(saved, key = { it.id }) { s ->
            Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(s.name, Modifier.weight(1f))
                TextButton(onClick = { vm.config = JobConfig.fromJson(s.configJson).copy(texts = vm.config.texts, plateFields = vm.config.plateFields); onUse() }) { Text("Usar") }
                TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.deleteStyle(s.id) } }) { Text("Excluir") }
            } }
        }
    }
}

@Composable
private fun ElementsTab() {
    var kind by remember { mutableStateOf(0) }
    val kinds = listOf("Indicadores (12)", "Pés (8)", "Tarjas (10)", "Aberturas (8)", "Encerramentos (6)")
    Column(Modifier.padding(12.dp)) {
        ChipRow(kinds.indices.toList(), kind, { kinds[it] }) { kind = it }
        val count = listOf(Catalog.arrows, Catalog.feet, Catalog.plates, Catalog.intros, Catalog.outros)[kind]
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(count.indices.toList()) { i ->
                val base = JobConfig(texts = br.r21.studio.domain.Texts(name = "ATLETA", number = "21", top = "DE OLHO NO R21"), introSec = 3f, outroSec = 3f, intro = 0, outro = 0, plate = 0, arrow = 0, foot = -1, plateFields = setOf("name", "number"))
                val cfg = when (kind) { 0 -> base.copy(arrow = i, plate = -1, intro = -1, outro = -1); 1 -> base.copy(arrow = -1, foot = i, intro = -1, outro = -1); 2 -> base.copy(plate = i, arrow = -1, intro = -1, outro = -1)
                    3 -> base.copy(intro = i, outro = -1, arrow = -1, introSec = 3f); else -> base.copy(outro = i, intro = -1, arrow = -1, outroSec = 3f) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StylePreview(cfg.copy(plateMode = br.r21.studio.domain.PlateMode.FIXED), Modifier.size(110.dp, 195.dp).clip(RoundedCornerShape(10.dp)))
                    Text(count[i], style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun SoundsTab() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf("") }
    Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Trilhas e efeitos sintetizados pelo app (osciladores, ruído e envelopes). Nada de arquivos de áudio no APK.", style = MaterialTheme.typography.bodySmall)
        MusicStyle.values().forEach { s ->
            OutlinedButton(onClick = { scope.launch { playing = s.label; playWav(ctx, withContext(Dispatchers.Default) { Synth.renderWav(File(ctx.cacheDir, "demo_${s.name}.wav"), 12f, s, 0.9f, listOf(SfxEvent(0.2f, Sfx.WHOOSH))) }) } }, modifier = Modifier.fillMaxWidth()) { Text("Ouvir trilha: ${s.label}") }
        }
        Sfx.values().forEach { k ->
            OutlinedButton(onClick = { scope.launch { playWav(ctx, withContext(Dispatchers.Default) { Synth.renderWav(File(ctx.cacheDir, "demo_${k.name}.wav"), 1.4f, null, 0f, listOf(SfxEvent(0.05f, k))) }) } }, modifier = Modifier.fillMaxWidth()) { Text("Efeito: ${k.name.lowercase()}") }
        }
        if (playing.isNotEmpty()) Text("Tocando: $playing")
    }
}

private var mp: MediaPlayer? = null
private fun playWav(ctx: Context, f: File) {
    try { mp?.release(); mp = MediaPlayer().apply { setDataSource(f.absolutePath); prepare(); start() } } catch (_: Exception) {}
}

@Composable
private fun TextsTab() {
    val ctx = LocalContext.current
    val profiles by R21App.instance.dao.profiles().collectAsState(initial = emptyList())
    var sel by remember { mutableStateOf<ProfileEntity?>(null) }
    var event by remember { mutableStateOf("") }
    Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Gerador local por regras: usa só o que você informa. Informe o lance somente se ele foi confirmado.", style = MaterialTheme.typography.bodySmall)
        ChipRow(profiles, sel, { it.sportName.ifBlank { it.fullName } + " · " + it.modality }) { sel = it }
        ChipRow(listOf("") + Catalog.eventKinds, event, { it.ifBlank { "Sem lance" } }) { event = it }
        val p = sel
        if (p != null) {
            val pack = PublishText.generate(PublishInput(runCatching { Modality.valueOf(p.modality) }.getOrDefault(Modality.CAMPO), p.sportName.ifBlank { p.fullName }, p.number, p.club, p.socials.lines().filter { it.isNotBlank() }, event))
            Text(pack.asText())
            Button(onClick = { copyText(ctx, "R21", pack.asText()) }) { Text("Copiar tudo") }
        }
    }
}

@Composable
private fun FontsTab() {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Barlow Condensed (SIL Open Font License 1.1) — incorporada ao app; não baixa nada.", style = MaterialTheme.typography.bodySmall)
        Text("RODRIGO R21 ⚽ 0123456789", fontSize = 34.sp, fontFamily = FontFamily.Default)
        Text("Acentuação PT-BR: AÇÃO • CORAÇÃO • VOCÊ • É GOL!", fontSize = 22.sp)
    }
}

@Composable
fun SettingsScreen() {
    val app = R21App.instance; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val s by app.prefs.settings.collectAsState(initial = br.r21.studio.data.Settings())
    var msg by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> if (u != null) scope.launch(Dispatchers.IO) { msg = try { Backup.export(ctx, u); "Backup exportado." } catch (e: Exception) { "Falha no backup: ${e.message}" } } }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) scope.launch(Dispatchers.IO) { msg = try { Backup.import(ctx, u) } catch (e: Exception) { "Backup inválido: ${e.message}" } } }
    val cacheSize = remember(msg, confirmClear) { dirSize(File(ctx.filesDir, "tracks")) + dirSize(File(ctx.cacheDir, "exports")) + dirSize(File(ctx.filesDir, "imports")) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text("Ajustes", style = MaterialTheme.typography.headlineMedium)
        Section("Aparência") { ChipRow(listOf("system" to "Sistema", "dark" to "Escuro", "light" to "Claro"), listOf("system" to "Sistema", "dark" to "Escuro", "light" to "Claro").first { it.first == s.theme }, { it.second }) { t -> scope.launch { app.prefs.update { it.copy(theme = t.first) } } }
            SwitchRow("Feedback tátil", s.haptics) { v -> scope.launch { app.prefs.update { it.copy(haptics = v) } } } }
        Section("Qualidade e desempenho (padrões)") {
            ChipRow(Quality.values().toList(), runCatching { Quality.valueOf(s.quality) }.getOrNull(), { it.label }) { q -> scope.launch { app.prefs.update { it.copy(quality = q.name) } } }
            ChipRow(Perf.values().toList(), runCatching { Perf.valueOf(s.perf) }.getOrNull(), { it.label }) { q -> scope.launch { app.prefs.update { it.copy(perf = q.name) } } }
            SwitchRow("Zonas seguras de redes sociais", s.safeZones) { v -> scope.launch { app.prefs.update { it.copy(safeZones = v) } } }
            SwitchRow("H.265 quando suportado", s.h265) { v -> scope.launch { app.prefs.update { it.copy(h265 = v) } } }
            Text("Aplicam-se a novos projetos. O modo Automático reduz a carga com bateria baixa ou aparelho aquecido.", style = MaterialTheme.typography.bodySmall)
        }
        Section("Identificação do atleta (experimental)") {
            SwitchRow("IA de aparência do corpo (OSNet, MIT) — aprende o atleta com os cortes que você confirma", s.embeddings) { v -> scope.launch { app.prefs.update { it.copy(embeddings = v) } } }
            Text("Galeria aprendida: ${br.r21.studio.tracking.AthleteGallery.size(ctx)} vetores (só neste aparelho; não é rosto). Use a avaliação abaixo para ver se melhora nos SEUS vídeos antes de depender dela.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { br.r21.studio.tracking.AthleteGallery.clear(ctx); msg = "Galeria apagada." }) { Text("Apagar galeria aprendida") }
        }
        Section("Avaliar a identificação nos SEUS vídeos") {
            var running by remember { mutableStateOf(false) }
            val lines = remember { androidx.compose.runtime.mutableStateListOf<String>() }
            Text("Esconde a sua marcação de cada vídeo e vê se o app acha o atleta sozinho usando só os outros vídeos. Mostra acertos × erros para cor e cor + IA de corpo. Roda no aparelho (pode levar alguns minutos).", style = MaterialTheme.typography.bodySmall)
            Button(enabled = !running, onClick = { running = true; lines.clear()
                scope.launch(Dispatchers.Default) {
                    val jobs = app.dao.jobs().first()
                    val r = try { br.r21.studio.auto.Evaluator.run(ctx, jobs, { l -> lines.add(l) }, { false }) } catch (e: Throwable) { lines.add("Erro: ${e.message}"); null }
                    if (r != null) { val fmt = { n: String, x: br.r21.studio.auto.Evaluator.Result -> "$n: ${x.acertou}/${x.total} certos, ${x.errou} pessoa errada, ${x.naoAchou} não achou" }; lines.add(fmt("RESULTADO só cor", r.first)); lines.add(fmt("RESULTADO cor + IA de corpo", r.second)) }
                    running = false
                } }) { Text(if (running) "Avaliando…" else "Avaliar agora") }
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Section("Armazenamento e cache") {
            Text("Cache de rastreamento e temporários: ${fmtSize(cacheSize)} · Livre: ${fmtSize(StatFs(ctx.filesDir.path).availableBytes)}")
            OutlinedButton(onClick = { confirmClear = true }) { Text("Limpar cache…") }
        }
        Section("Backup (perfis, estilos e projetos — sem vídeos)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { export.launch("r21-backup.zip") }) { Text("Exportar") }
                OutlinedButton(onClick = { import.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Importar") }
            }
        }
        Section("Privacidade") { Text("Os vídeos nunca saem do aparelho. Não há telemetria, contas, servidores nem anúncios. O rastreamento segue o objeto escolhido e não identifica rostos. Permissões: notificações (fila) e acesso aos vídeos que você escolher.") }
        Section("Diagnóstico") { Text("R21 Studio IA ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}") }
        if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.secondary)
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Limpar cache?") },
        text = { Text("Remove rastreamentos salvos e temporários. Projetos e vídeos exportados são mantidos; novos renders precisarão rastrear de novo.") },
        confirmButton = { TextButton(onClick = { File(ctx.filesDir, "tracks").deleteRecursively(); File(ctx.cacheDir, "exports").deleteRecursively(); confirmClear = false; msg = "Cache limpo." }) { Text("Limpar") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } })
}

private fun dirSize(f: File): Long = if (!f.exists()) 0 else if (f.isFile) f.length() else (f.listFiles()?.sumOf { dirSize(it) } ?: 0)
