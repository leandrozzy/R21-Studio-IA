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

/** Seleção do jogador: toque (caixa assistida) ou desenhe a caixa; qualquer instante do vídeo. */
@Composable
fun SelectPlayerScreen(uri: Uri, info: VideoInfo, initialTimeUs: Long, initialBox: NBox?, title: String, onConfirm: (Long, NBox) -> Unit, onBack: () -> Unit) {
    val player = rememberPlayer(uri)
    var posUs by remember { mutableLongStateOf(initialTimeUs.coerceAtLeast(0)) }
    var playing by remember { mutableStateOf(false) }
    var box by remember { mutableStateOf(initialBox) }
    var size by remember { mutableFloatStateOf(initialBox?.h ?: 0.24f) }
    val aspect = info.aspect
    val frameMs = max(1L, info.frameUs / 1000)

    LaunchedEffect(player) { if (initialTimeUs > 0) player.seekTo(initialTimeUs / 1000) }
    LaunchedEffect(player) {
        while (true) { posUs = player.currentPosition * 1000; kotlinx.coroutines.delay(80) }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(12.dp).verticalScroll(rememberScrollState())) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text("Toque no atleta (ou arraste para desenhar a caixa). Escolha um instante em que ele esteja bem visível.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val maxH = 520.dp
            val w = min(maxWidth.value, maxH.value * aspect).dp
            Box(Modifier.then(androidx.compose.ui.Modifier.width(w)).aspectRatio(aspect).background(Color.Black)) {
                VideoSurface(player, Modifier.fillMaxSize())
                var dragStart by remember { mutableStateOf<Offset?>(null) }
                Canvas(Modifier.fillMaxSize().pointerInput(aspect, size) {
                    detectTapGestures { o ->
                        val nx = o.x / this.size.width; val ny = o.y / this.size.height
                        val h = size; val ww = h * 0.42f / aspect
                        box = NBox.fromCenter(nx, ny, ww, h).clamp()
                    }
                }.pointerInput(aspect) {
                    detectDragGestures(onDragStart = { dragStart = it }, onDragEnd = { dragStart = null }, onDragCancel = { dragStart = null }) { change, _ ->
                        val s = dragStart ?: return@detectDragGestures
                        val a = Offset(s.x / this.size.width, s.y / this.size.height); val b = Offset(change.position.x / this.size.width, change.position.y / this.size.height)
                        box = NBox(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)).clamp()
                        size = (box!!.h).coerceIn(0.08f, 0.8f)
                    }
                }) {
                    box?.let { b ->
                        drawRect(Color(0xFFE10B1F), Offset(b.l * this.size.width, b.t * this.size.height), Size(b.w * this.size.width, b.h * this.size.height), style = Stroke(width = 4.dp.toPx()))
                        drawRect(Color.White, Offset(b.l * this.size.width, b.t * this.size.height), Size(b.w * this.size.width, b.h * this.size.height), style = Stroke(width = 1.dp.toPx()))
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
        Text("Tamanho da caixa (para o toque)")
        Slider(value = size, onValueChange = { size = it; box?.let { b -> val h = it; box = NBox.fromCenter(b.cx, b.cy, h * 0.42f / aspect, h).clamp() } }, valueRange = 0.08f..0.8f)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onBack) { Text("Cancelar") }
            Button(enabled = box != null, onClick = { player.pause(); onConfirm(player.currentPosition * 1000, box!!) }) { Icon(Icons.Default.Check, null); Text(" Confirmar jogador") }
        }
        Text("O rastreamento segue o objeto que você escolheu (nada de reconhecimento facial). Se ele sumir do quadro, o marcador some.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
