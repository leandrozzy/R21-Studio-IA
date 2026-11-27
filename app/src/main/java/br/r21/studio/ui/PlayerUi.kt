@file:OptIn(UnstableApi::class)

package br.r21.studio.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.NavigateBefore
import androidx.compose.material.icons.filled.NavigateNext
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.TextButton
import br.r21.studio.domain.EventMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import br.r21.studio.domain.FramingPlan
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.NBox
import br.r21.studio.domain.Track
import br.r21.studio.domain.VideoInfo
import br.r21.studio.graphics.SceneRenderer
import br.r21.studio.render.FramingMatrix
import androidx.media3.effect.Presentation
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Composable
fun rememberPlayer(uri: Uri, exact: Boolean = true, volume: Float = 0f): ExoPlayer {
    val ctx = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply {
            if (exact) setSeekParameters(SeekParameters.EXACT)
            setMediaItem(MediaItem.fromUri(uri)); this.volume = volume; prepare(); playWhenReady = false
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

@Composable
fun VideoSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(modifier = modifier, factory = { c ->
        PlayerView(c).apply { useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; this.player = player; setKeepContentOnPlayerReset(true) }
    }, update = { it.player = player })
}

/**
 * Seleção do jogador: o app detecta as pessoas do quadro (YOLOX no aparelho) e você toca na caixa certa.
 * Sem detecção, toque (caixa pequena) ou arraste para desenhar. Também marca lances (ex.: chutes) no instante exato.
 */
@Composable
fun SelectPlayerScreen(
    uri: Uri, info: VideoInfo, initialTimeUs: Long, initialBox: NBox?, title: String,
    initialEvents: List<EventMark> = emptyList(), initialSeeds: List<br.r21.studio.domain.SeedMark> = emptyList(),
    onConfirm: (Long, NBox, List<EventMark>, List<br.r21.studio.domain.SeedMark>) -> Unit, onBack: () -> Unit, allowMarks: Boolean = true,
) {
    val ctx = LocalContext.current
    val player = rememberPlayer(uri)
    var posUs by remember { mutableLongStateOf(initialTimeUs.coerceAtLeast(0)) }
    var playing by remember { mutableStateOf(false) }
    var box by remember { mutableStateOf(initialBox) }
    var size by remember { mutableFloatStateOf(initialBox?.h ?: 0.12f) }
    var dets by remember { mutableStateOf<List<br.r21.studio.tracking.Detection>>(emptyList()) }
    var detStatus by remember { mutableStateOf("") }
    var detTrigger by remember { mutableIntStateOf(0) }
    var events by remember { mutableStateOf(initialEvents) }
    var marks by remember { mutableStateOf(initialSeeds) }
    val aspect = info.aspect
    val frameMs = max(1L, info.frameUs / 1000)

    LaunchedEffect(player) { if (initialTimeUs > 0) player.seekTo(initialTimeUs / 1000) }
    LaunchedEffect(player) { while (true) { posUs = player.currentPosition * 1000; kotlinx.coroutines.delay(80) } }
    // detecta pessoas quando o vídeo está parado num instante (após 500 ms sem mudar)
    LaunchedEffect(posUs / 400_000L, playing, detTrigger) {
        if (playing) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        detStatus = "Detectando pessoas…"
        val t = player.currentPosition * 1000
        val res = withContext(Dispatchers.Default) {
            try {
                val det = br.r21.studio.tracking.Detectors.get(ctx) ?: return@withContext null
                val mmr = android.media.MediaMetadataRetriever()
                try {
                    mmr.setDataSource(ctx, uri)
                    val bmp = mmr.getFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: return@withContext emptyList()
                    val fr = br.r21.studio.tracking.FrameConvert.fromBitmap(bmp, t, 640)
                    bmp.recycle()
                    det.detectFull(fr).filter { it.score >= 0.4f }
                } finally { try { mmr.release() } catch (_: Exception) {} }
            } catch (_: Throwable) { null }
        }
        if (res == null) { detStatus = "Detector indisponível — selecione desenhando a caixa."; dets = emptyList() }
        else { dets = res; detStatus = if (res.isEmpty()) "Nenhuma pessoa detectada neste instante. Escolha outro momento ou desenhe a caixa." else "${res.size} pessoa(s) detectada(s) — toque na caixa do atleta." }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp).verticalScroll(rememberScrollState())) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(detStatus.ifBlank { "Pause em um momento em que o atleta esteja bem visível." }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val maxH = 520.dp
            val w = min(maxWidth.value, maxH.value * aspect).dp
            Box(Modifier.width(w).aspectRatio(aspect).background(Color.Black)) {
                VideoSurface(player, Modifier.fillMaxSize())
                var dragStart by remember { mutableStateOf<Offset?>(null) }
                Canvas(Modifier.fillMaxSize().pointerInput(aspect, size, dets) {
                    detectTapGestures { o ->
                        val nx = o.x / this.size.width; val ny = o.y / this.size.height
                        val hit = dets.filter { nx in it.box.l..it.box.r && ny in it.box.t..it.box.b }.minByOrNull { it.box.w * it.box.h }
                            ?: dets.minByOrNull { (it.box.cx - nx) * (it.box.cx - nx) + (it.box.cy - ny) * (it.box.cy - ny) }?.takeIf { (it.box.cx - nx) * (it.box.cx - nx) + (it.box.cy - ny) * (it.box.cy - ny) < 0.01f }
                        box = if (hit != null) hit.box else NBox.fromCenter(nx, ny, size * 0.42f / aspect, size).clamp()
                    }
                }.pointerInput(aspect) {
                    detectDragGestures(onDragStart = { dragStart = it }, onDragEnd = { dragStart = null }, onDragCancel = { dragStart = null }) { change, _ ->
                        val s0 = dragStart ?: return@detectDragGestures
                        val a = Offset(s0.x / this.size.width, s0.y / this.size.height); val b = Offset(change.position.x / this.size.width, change.position.y / this.size.height)
                        box = NBox(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)).clamp()
                        size = (box!!.h).coerceIn(0.05f, 0.8f)
                    }
                }) {
                    for (d in dets) drawRect(Color(0xCCFFFFFF), Offset(d.box.l * this.size.width, d.box.t * this.size.height), Size(d.box.w * this.size.width, d.box.h * this.size.height), style = Stroke(width = 1.5.dp.toPx()))
                    box?.let { b ->
                        drawRect(Color(0xFFE10B1F), Offset(b.l * this.size.width, b.t * this.size.height), Size(b.w * this.size.width, b.h * this.size.height), style = Stroke(width = 4.dp.toPx()))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { player.pause(); playing = false; player.seekTo(max(0, player.currentPosition - frameMs)) }) { Icon(Icons.Default.NavigateBefore, "Quadro anterior") }
            IconButton(onClick = { playing = !playing; player.playWhenReady = playing }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproduzir/pausar") }
            IconButton(onClick = { player.pause(); playing = false; player.seekTo(player.currentPosition + frameMs) }) { Icon(Icons.Default.NavigateNext, "Próximo quadro") }
            Text("${fmtTime(posUs)} / ${fmtTime(info.durationUs)}")
        }
        Slider(value = (posUs.toFloat() / info.durationUs.coerceAtLeast(1)).coerceIn(0f, 1f), onValueChange = { player.pause(); playing = false; player.seekTo((it * info.durationUs / 1000).toLong()) })
        OutlinedButton(onClick = { detTrigger++ }) { Text("Detectar pessoas de novo") }
        Text("Tamanho da caixa manual (só sem detecção)")
        Slider(value = size, onValueChange = { size = it; box?.let { b -> box = NBox.fromCenter(b.cx, b.cy, it * 0.42f / aspect, it).clamp() } }, valueRange = 0.05f..0.5f)

        if (allowMarks) {
            Text("Vários cortes? Marque o jogador no INÍCIO de cada corte: o app segue cada trecho a partir do seu ponto.", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(enabled = box != null, onClick = { val b = box!!; marks = (marks.filter { kotlin.math.abs(it.tUs - player.currentPosition * 1000) > 150_000 } + br.r21.studio.domain.SeedMark(player.currentPosition * 1000, b.l, b.t, b.r, b.b)).sortedBy { it.tUs } }) { Text("＋ Adicionar este ponto (novo corte)") }
            marks.forEach { m -> Row(verticalAlignment = Alignment.CenterVertically) { Text("Ponto em ${fmtTime(m.tUs)}", Modifier.weight(1f)); TextButton(onClick = { player.seekTo(m.tUs / 1000) }) { Text("Ir") }; TextButton(onClick = { marks = marks - m }) { Text("Remover") } } }
        }
        Text("Marcar lance confirmado neste instante (aparece no vídeo e ativa o marcador de pés)", style = MaterialTheme.typography.titleMedium)
        ChipRow(br.r21.studio.domain.Catalog.eventKinds, null, { it }) { kind ->
            val t = player.currentPosition * 1000
            events = (events + EventMark(t, kind, if (kind == "Personalizado") "" else kind.uppercase())).sortedBy { it.tUs }
        }
        events.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${fmtTime(e.tUs)} · ${e.kind}", Modifier.weight(1f))
                TextButton(onClick = { player.seekTo(e.tUs / 1000) }) { Text("Ir") }
                TextButton(onClick = { events = events - e }) { Text("Remover") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onBack) { Text("Cancelar") }
            Button(enabled = box != null || marks.isNotEmpty(), onClick = { player.pause()
                val now = player.currentPosition * 1000
                val cur = box?.let { br.r21.studio.domain.SeedMark(now, it.l, it.t, it.r, it.b) }
                val all = (marks.filter { cur == null || kotlin.math.abs(it.tUs - now) > 150_000 } + listOfNotNull(cur)).sortedBy { it.tUs }
                val primary = cur ?: all.first()
                onConfirm(primary.tUs, primary.box, events, all.filter { it !== primary && it.tUs != primary.tUs }) }) { Icon(Icons.Default.Check, null); Text(" Confirmar jogador") }
        }
        Text("O rastreamento segue o atleta que você escolheu pelo uniforme e posição (sem reconhecimento facial). Se ele sair do quadro, o marcador some e volta quando ele reaparecer.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun androidx.compose.ui.unit.Dp.coerce() = this

/** Prévia animada: vídeo original + mesma cena do exportador, calculada pelo timestamp de mídia. */
@Composable
fun ScenePreview(uri: Uri, info: VideoInfo, cfg: JobConfig, track: Track?, modifier: Modifier = Modifier) {
    val player = rememberPlayer(uri, exact = false, volume = 1f)
    val framing = cfg.framing ?: cfg.preset(info).framing
    val (outW, outH) = br.r21.studio.domain.OutputSize.compute(info, cfg.aspect, 1920)
    val outAspect = outW.toFloat() / outH
    val effectiveFraming = if (framing == br.r21.studio.domain.Framing.FIT_BLUR) br.r21.studio.domain.Framing.FIT_GRAPHIC else framing
    val plan = remember(info, effectiveFraming, track, cfg.aspect) { FramingPlan(info, effectiveFraming, outAspect, track, cfg.followZoom) }
    val clipStart = cfg.trimStartUs
    val clipEnd = if (cfg.trimEndUs > clipStart) cfg.trimEndUs else info.durationUs
    val renderer = remember(cfg, info, track, plan) { SceneRenderer(cfg, info, track, plan, clipStart, clipEnd) }
    var posUs by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(player, plan) {
        player.setVideoEffects(listOf(FramingMatrix(plan, 0L), Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_STRETCH_TO_FIT)))
    }
    LaunchedEffect(player) { while (true) { androidx.compose.runtime.withFrameNanos { }; posUs = player.currentPosition * 1000; lastPreviewPos = posUs } }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(outAspect).background(Color.Black)) {
            VideoSurface(player, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width.toInt(); val h = size.height.toInt()
                drawIntoCanvas { c -> renderer.draw(c.nativeCanvas, w, h, posUs) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { playing = !playing; player.playWhenReady = playing }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "play") }
            Slider(modifier = Modifier.weight(1f), value = (posUs.toFloat() / info.durationUs.coerceAtLeast(1)).coerceIn(0f, 1f), onValueChange = { player.seekTo((it * info.durationUs / 1000).toLong()) })
        }
        if (track != null) UncertainBar(track, info.durationUs)
    }
}

/** Barra de confiança: trechos em que o marcador fica oculto/incerto aparecem em vermelho. */
@Composable
fun UncertainBar(track: Track, durationUs: Long) {
    val iv = remember(track) { track.uncertainIntervals() }
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        drawRect(Color(0xFF2E7D32), Offset.Zero, Size(size.width, size.height))
        for (a in iv) {
            val x0 = a[0].toFloat() / durationUs * size.width; val x1 = a[1].toFloat() / durationUs * size.width
            drawRect(Color(0xFFE10B1F), Offset(x0, 0f), Size(max(2f, x1 - x0), size.height))
        }
    }
    Text("Verde: jogador rastreado · Vermelho: oculto/incerto (sem marcador)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    @Suppress("UNUSED_EXPRESSION") abs(0)
}
