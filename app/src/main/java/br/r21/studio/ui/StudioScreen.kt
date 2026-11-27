package br.r21.studio.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import br.r21.studio.R21App
import br.r21.studio.domain.AspectOpt
import br.r21.studio.domain.AudioMode
import br.r21.studio.domain.Catalog
import br.r21.studio.domain.Framing
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.MarkerMode
import br.r21.studio.domain.Modality
import br.r21.studio.domain.MusicStyle
import br.r21.studio.domain.Palettes
import br.r21.studio.domain.Perf
import br.r21.studio.domain.PlateMode
import br.r21.studio.domain.Presets
import br.r21.studio.domain.Quality

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun StudioScreen(vm: StudioViewModel, onSelect: (Int) -> Unit, onGenerated: () -> Unit, onAthletes: () -> Unit) {
    val ctx = LocalContext.current
    val cfg = vm.config
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.addUris(uris) }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.generate(onGenerated) }
    val profiles by R21App.instance.dao.profiles().collectAsState(initial = emptyList())
    var advanced by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text("Estúdio", style = MaterialTheme.typography.headlineMedium)
        Text("Escolha o(s) vídeo(s), toque no jogador e pressione Gerar. O resto é automático.", color = MaterialTheme.colorScheme.onSurfaceVariant)

        Section("1 · Vídeos") {
            if (vm.items.isEmpty()) Text("Nenhum vídeo selecionado.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            vm.items.forEachIndexed { i, it ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val th = rememberVideoThumb(it.uri, if (it.selTimeUs >= 0) it.selTimeUs else 1_000_000L)
                        if (th != null) Image(th.asImageBitmap(), null, Modifier.size(64.dp, 88.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f)) {
                            Text(it.name, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                            val inf = it.info
                            if (inf != null) Text("${inf.width}x${inf.height} · ${fmtTime(inf.durationUs)} · ${"%.0f".format(inf.fps)} fps" + if (inf.hasAudio) " · áudio" else " · sem áudio", style = MaterialTheme.typography.bodySmall)
                            else Text(it.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            Text(if (it.box != null) "✔ Jogador selecionado em ${fmtTime(it.selTimeUs)}" else "Jogador não selecionado", color = if (it.box != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Column {
                            Row {
                                IconButton(onClick = { vm.move(i, -1) }) { Icon(Icons.Default.ArrowUpward, "Subir") }
                                IconButton(onClick = { vm.move(i, 1) }) { Icon(Icons.Default.ArrowDownward, "Descer") }
                                IconButton(onClick = { vm.remove(i) }) { Icon(Icons.Default.Delete, "Remover") }
                            }
                            if (it.info != null) OutlinedButton(onClick = { onSelect(i) }) { Icon(Icons.Default.PlayCircle, null); Text(" Selecionar") }
                        }
                    }
                }
            }
            Button(onClick = { pick.launch(arrayOf("video/*")) }) { Icon(Icons.Default.Add, null); Text(" Adicionar vídeos") }
            if (vm.loading) Text("Lendo vídeos…")
        }

        Section("2 · Modalidade e atleta") {
            ChipRow(Modality.values().toList(), cfg.modality, { it.label }) { m -> vm.config = cfg.copy(modality = m) }
            Text("Perfil (preenche os campos; nada aparece na arte sem você escolher):", style = MaterialTheme.typography.bodySmall)
            ChipRow(profiles, vm.profile, { p -> p.sportName.ifBlank { p.fullName } + " · " + (runCatching { Modality.valueOf(p.modality).label }.getOrDefault(p.modality)) }) { vm.applyProfile(it) }
            OutlinedButton(onClick = onAthletes) { Text("Gerenciar atletas") }
        }

        Section("3 · Textos (todos editáveis, podem ficar vazios)") {
            @Composable fun t(label: String, v: String, set: (String) -> Unit) = OutlinedTextField(v, set, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            t("Texto superior", cfg.texts.top) { vm.config = cfg.copy(texts = cfg.texts.copy(top = it)) }
            ChipRow(Catalog.topTexts, cfg.texts.top, { it }) { vm.config = cfg.copy(texts = cfg.texts.copy(top = it)) }
            t("Nome", cfg.texts.name) { vm.config = cfg.copy(texts = cfg.texts.copy(name = it)) }
            t("Subtítulo", cfg.texts.subtitle) { vm.config = cfg.copy(texts = cfg.texts.copy(subtitle = it)) }
            t("Número", cfg.texts.number) { vm.config = cfg.copy(texts = cfg.texts.copy(number = it)) }
            t("Posição", cfg.texts.position) { vm.config = cfg.copy(texts = cfg.texts.copy(position = it)) }
            t("Pé dominante", cfg.texts.foot) { vm.config = cfg.copy(texts = cfg.texts.copy(foot = it)) }
            t("Clube / escola", cfg.texts.club) { vm.config = cfg.copy(texts = cfg.texts.copy(club = it)) }
            t("Nacionalidade", cfg.texts.nationality) { vm.config = cfg.copy(texts = cfg.texts.copy(nationality = it)) }
            t("Redes sociais", cfg.texts.social) { vm.config = cfg.copy(texts = cfg.texts.copy(social = it)) }
            Text("Campos exibidos na tarja:", style = MaterialTheme.typography.bodySmall)
            val allFields = listOf("name" to "Nome", "number" to "Número", "position" to "Posição", "foot" to "Pé", "club" to "Clube", "subtitle" to "Subtítulo", "nationality" to "Nacionalidade", "social" to "Redes")
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                allFields.forEach { (k, l) ->
                    androidx.compose.material3.FilterChip(selected = k in cfg.plateFields, onClick = { vm.config = cfg.copy(plateFields = if (k in cfg.plateFields) cfg.plateFields - k else cfg.plateFields + k) }, label = { Text(l) })
                }
            }
            Text("Textos entram em ${"%.0f".format(cfg.textStartSec)} s"); Slider(cfg.textStartSec, { vm.config = cfg.copy(textStartSec = Math.round(it).toFloat()) }, valueRange = 0f..10f)
            Text("Textos começam a sair ${"%.0f".format(cfg.textExitBeforeEndSec)} s antes do fim"); Slider(cfg.textExitBeforeEndSec, { vm.config = cfg.copy(textExitBeforeEndSec = Math.round(it).toFloat()) }, valueRange = 1f..10f)
            Text("Lance (rótulo de abertura; nenhum evento é inventado):", style = MaterialTheme.typography.bodySmall)
            ChipRow(Catalog.eventKinds.filter { it != "Personalizado" }, null, { it }) { vm.config = cfg.copy(texts = cfg.texts.copy(top = it.uppercase())) }
        }

        Section("4 · Estilo") {
            val pool = Presets.ALL.filter { cfg.modality == Modality.PERSONALIZADO || it.modality == cfg.modality }
            ChipRow(listOf<br.r21.studio.domain.Preset?>(null) + pool, if (cfg.presetId == "auto") null else Presets.byId(cfg.presetId), { it?.name ?: "Automático" }) { vm.applyPreset(it) }
            StylePreview(cfg, Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(12.dp)))
            Text(if (cfg.presetId == "auto") "Automático: escolhe o preset pela modalidade, orientação e duração." else Presets.byId(cfg.presetId).description, style = MaterialTheme.typography.bodySmall)
            SwitchRow("Personalizar indicador, tarja, abertura…", advanced) { advanced = it }
            if (advanced) {
                Text("Indicador"); ChipRow((0 until Catalog.arrows.size).toList(), cfg.arrow, { Catalog.arrows[it] }) { vm.config = cfg.copy(arrow = it) }
                Text("Marcador de pés"); ChipRow(listOf(-1) + (0 until Catalog.feet.size).toList(), cfg.foot, { if (it < 0) "Desligado" else Catalog.feet[it] }) { vm.config = cfg.copy(foot = it) }
                Text("Tarja"); ChipRow((0 until Catalog.plates.size).toList(), cfg.plate, { Catalog.plates[it] }) { vm.config = cfg.copy(plate = it) }
                ChipRow(PlateMode.values().toList(), cfg.plateMode, { it.label }) { vm.config = cfg.copy(plateMode = it) }
                Text("Abertura"); ChipRow(listOf(-1) + (0 until Catalog.intros.size).toList(), cfg.intro, { if (it < 0) "Sem abertura" else Catalog.intros[it] }) { vm.config = cfg.copy(intro = it) }
                Text("Encerramento"); ChipRow(listOf(-1) + (0 until Catalog.outros.size).toList(), cfg.outro, { if (it < 0) "Sem encerramento" else Catalog.outros[it] }) { vm.config = cfg.copy(outro = it, outroSec = if (it >= 0) (cfg.outroSec ?: 1.5f) else 0f) }
                Text("Paleta"); ChipRow(Palettes.ALL, Palettes.ALL.firstOrNull { it.id == cfg.paletteId }, { it.name }) { vm.config = cfg.copy(paletteId = it.id) }
                Text("Exibição do indicador"); ChipRow(MarkerMode.values().toList(), cfg.marker, { it.label }) { vm.config = cfg.copy(marker = it) }
            }
        }

        Section("5 · Enquadramento") {
            ChipRow(AspectOpt.values().toList(), cfg.aspect, { it.label }) { vm.config = cfg.copy(aspect = it) }
            ChipRow(Framing.values().toList(), cfg.framing, { it.label }) { vm.config = cfg.copy(framing = it) }
            if ((cfg.framing ?: cfg.preset(null).framing) == Framing.FOLLOW) { Text("Zoom ao seguir: ${"%.2f".format(cfg.followZoom)}x"); Slider(cfg.followZoom, { vm.config = cfg.copy(followZoom = it) }, valueRange = 1f..2f) }
            SwitchRow("Respeitar zonas seguras de redes sociais", cfg.safeZones) { vm.config = cfg.copy(safeZones = it) }
        }

        Section("6 · Áudio") {
            ChipRow(AudioMode.values().toList(), cfg.audio, { it.label }) { vm.config = cfg.copy(audio = it) }
            if (cfg.audio == AudioMode.MUSIC || cfg.audio == AudioMode.MIX) {
                ChipRow(MusicStyle.values().toList(), cfg.music, { it.label }) { vm.config = cfg.copy(music = it) }
                Text("Volume da trilha: ${(cfg.musicVolume * 100).toInt()}%"); Slider(cfg.musicVolume, { vm.config = cfg.copy(musicVolume = it) })
            }
            if (cfg.audio == AudioMode.MIX || cfg.audio == AudioMode.ORIGINAL) { Text("Volume do áudio original: ${(cfg.originalVolume * 100).toInt()}%"); Slider(cfg.originalVolume, { vm.config = cfg.copy(originalVolume = it) }, valueRange = 0f..1.5f) }
            SwitchRow("Efeitos sonoros gerados (whoosh, impacto…)", cfg.sfx) { vm.config = cfg.copy(sfx = it) }
        }

        Section("7 · Qualidade e desempenho") {
            ChipRow(Quality.values().toList(), cfg.quality, { it.label }) { vm.config = cfg.copy(quality = it) }
            val resOpts = listOf(1280 to "720p", 1920 to "1080p", 2560 to "1440p", 3840 to "4K")
            ChipRow(resOpts, resOpts.firstOrNull { it.first == cfg.resolutionH }, { it.second }) { vm.config = cfg.copy(resolutionH = it.first) }
            ChipRow(listOf(0, 24, 25, 30, 60), cfg.fpsCap, { if (it == 0) "FPS original" else "$it fps" }) { vm.config = cfg.copy(fpsCap = it) }
            SwitchRow("H.265 (se o aparelho suportar)", cfg.h265) { vm.config = cfg.copy(h265 = it) }
            ChipRow(Perf.values().toList(), cfg.perf, { it.label }) { vm.config = cfg.copy(perf = it) }
        }

        if (vm.lastMessage.isNotEmpty()) Text(vm.lastMessage, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(8.dp))
        Button(modifier = Modifier.fillMaxWidth().height(56.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary), onClick = {
            if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.generate(onGenerated)
        }) { Text("GERAR", style = MaterialTheme.typography.titleLarge) }
        Spacer(Modifier.height(24.dp))
    }
    @Suppress("UNUSED_EXPRESSION") ctx
}
