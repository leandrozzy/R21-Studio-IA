package br.r21.studio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import android.graphics.Paint
import android.graphics.RectF
import br.r21.studio.domain.Framing
import br.r21.studio.domain.FramingPlan
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.NBox
import br.r21.studio.domain.Origin
import br.r21.studio.domain.Track
import br.r21.studio.domain.TrackSample
import br.r21.studio.domain.VideoInfo
import br.r21.studio.graphics.SceneRenderer
import kotlin.math.sin

/** Cena sintética (sem vídeo pessoal) para pré-visualizar estilos com o MESMO motor de exportação. */
object SynthDemo {
    val info = VideoInfo(1080, 1920, 0, 8_000_000L, 30f, false, "demo", 0)
    private fun box(tUs: Long): NBox {
        val t = tUs / 1e6f
        val cx = 0.5f + 0.22f * sin(t * 0.9f); val cy = 0.52f + 0.05f * sin(t * 1.3f)
        return NBox.fromCenter(cx, cy, 0.13f, 0.26f)
    }
    val track: Track by lazy {
        Track((0..240).map { i -> val t = i * 33_333L; TrackSample(t, box(t), true, 0.9f, Origin.TRACKED, 1f) }, LongArray(0), 1, 33_333L)
    }
    fun athlete(tUs: Long) = box(tUs)
}

fun demoConfig(base: JobConfig): JobConfig = base.copy(
    texts = base.texts.copy(name = base.texts.name.ifBlank { "ATLETA" }, number = base.texts.number.ifBlank { "21" }, social = if ("social" in base.plateFields) base.texts.social else ""),
    plateMode = base.plateMode, framing = Framing.ORIGINAL, events = emptyList(), introSec = base.introSec, trimStartUs = 0, trimEndUs = 0,
)

@Composable
fun StylePreview(cfg: JobConfig, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val c2 = remember(cfg) { demoConfig(cfg) }
    val info = SynthDemo.info
    val plan = remember { FramingPlan(info, Framing.ORIGINAL, info.aspect, null) }
    val renderer = remember(c2) { SceneRenderer(c2, info, SynthDemo.track, plan, 0L, info.durationUs) }
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var start = 0L
        while (true) { withFrameNanos { n -> if (start == 0L) start = n; t = ((n - start) / 1000L) % info.durationUs } }
    }
    val p = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawIntoCanvas { cv ->
            val c = cv.nativeCanvas
            // "campo" sintético + atleta estilizado (apenas ilustração)
            p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, 0xFF1F5A2B.toInt(), 0xFF123A1C.toInt(), android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p); p.shader = null
            p.style = Paint.Style.STROKE; p.color = 0x33FFFFFF; p.strokeWidth = w * 0.006f
            c.drawLine(0f, h * 0.55f, w, h * 0.55f, p); c.drawCircle(w / 2, h * 0.55f, w * 0.2f, p)
            p.style = Paint.Style.FILL
            val b = SynthDemo.athlete(t)
            val l = b.l * w; val r = b.r * w; val tp = b.t * h; val bt = b.b * h
            p.color = 0xFFE6B48A.toInt(); c.drawCircle((l + r) / 2, tp + (bt - tp) * 0.08f, (r - l) * 0.22f, p)
            p.color = 0xFF1B4FD6.toInt(); c.drawRoundRect(RectF(l + (r - l) * 0.1f, tp + (bt - tp) * 0.17f, r - (r - l) * 0.1f, tp + (bt - tp) * 0.56f), 10f, 10f, p)
            p.color = 0xFF222222.toInt(); c.drawRect(l + (r - l) * 0.15f, tp + (bt - tp) * 0.56f, r - (r - l) * 0.15f, tp + (bt - tp) * 0.7f, p)
            p.color = 0xFFEDEDED.toInt(); c.drawRect(l + (r - l) * 0.22f, tp + (bt - tp) * 0.7f, r - (r - l) * 0.22f, bt, p)
            renderer.draw(c, w.toInt(), h.toInt(), t)
        }
    }
}
