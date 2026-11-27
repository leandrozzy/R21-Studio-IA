package br.r21.studio.auto

import android.content.Context
import android.net.Uri
import br.r21.studio.data.JobEntity
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.NBox
import br.r21.studio.tracking.Appearance
import br.r21.studio.tracking.Detectors
import br.r21.studio.tracking.Embedders
import br.r21.studio.tracking.MediaFrameSource
import br.r21.studio.tracking.TargetTracker
import br.r21.studio.tracking.TrackConfig
import br.r21.studio.tracking.TrackerConfig
import br.r21.studio.tracking.TrackingPipeline
import br.r21.studio.tracking.VideoProbe

/**
 * Avaliação no próprio aparelho (nada sai dele): para cada vídeo cujo atleta VOCÊ marcou, o app esconde essa marcação, monta as
 * referências só com os OUTROS vídeos e tenta achar o atleta sozinho perto do instante marcado. Compara cor do uniforme × cor + IA de corpo.
 */
object Evaluator {
    class Seed(val job: JobEntity, val box: NBox, val tUs: Long)
    class Result(val acertou: Int, val errou: Int, val naoAchou: Int) { val total get() = acertou + errou + naoAchou }

    private fun feature(ctx: Context, uri: Uri, tUs: Long, box: NBox): Pair<Appearance, FloatArray?>? {
        val info = VideoProbe.probe(ctx, uri) ?: return null
        var app: Appearance? = null; var emb: FloatArray? = null
        val e = Embedders.get(ctx)
        MediaFrameSource(ctx, uri, info, 640, 1).frames(tUs, tUs + 600_000L) { f ->
            val p = floatArrayOf(box.l * f.w, box.t * f.h, box.r * f.w, box.b * f.h)
            app = Appearance.from(f, p[0], p[1], p[2], p[3]); emb = e?.embed(f, p); false
        }
        return app?.let { Pair(it, emb) }
    }

    fun seeds(jobs: List<JobEntity>): List<Seed> = jobs.filter { it.selTimeUs >= 0 && it.selR > it.selL }.map { Seed(it, NBox(it.selL, it.selT, it.selR, it.selB), it.selTimeUs) }

    fun run(ctx: Context, jobs: List<JobEntity>, onLine: (String) -> Unit, cancelled: () -> Boolean): Pair<Result, Result>? {
        val all = seeds(jobs)
        if (all.size < 2) { onLine("São necessários pelo menos 2 vídeos com atleta marcado (Estúdio). Marque o atleta em mais vídeos e gere-os."); return null }
        val det = Detectors.get(ctx) ?: run { onLine("Detector indisponível."); return null }
        val emb = Embedders.get(ctx)
        onLine("Preparando características de ${all.size} marcações…")
        val feats = all.map { feature(ctx, Uri.parse(it.job.sourceUri), it.tUs, it.box) }
        var a = intArrayOf(0, 0, 0); var b = intArrayOf(0, 0, 0)
        for ((i, s) in all.withIndex()) {
            if (cancelled()) break
            val others = feats.filterIndexed { j, f -> j != i && f != null }.map { it!! }
            if (others.isEmpty()) continue
            val refs = others.map { it.first }
            val gallery = others.mapNotNull { it.second }
            val uri = Uri.parse(s.job.sourceUri)
            val info = VideoProbe.probe(ctx, uri) ?: continue
            for (variant in 0..1) {
                val useEmb = variant == 1 && emb != null && gallery.isNotEmpty()
                if (variant == 1 && !useEmb) { b[0] += 0; continue }
                val pipe = TrackingPipeline(MediaFrameSource(ctx, uri, info, 640, 3), TrackerConfig(), 1) { TargetTracker(det, TrackConfig(), if (useEmb) emb else null, if (useEmb) gallery else emptyList()) }
                val tr = pipe.runFromReferences(refs, {}, { cancelled() }, (s.tUs - 5_000_000L).coerceAtLeast(0L), s.tUs + 3_000_000L)
                val st = tr.stateAt(s.tUs)
                val res = if (st == null) 2 else if (st.box.iou(s.box) >= 0.3f) 0 else 1
                (if (variant == 0) a else b)[res]++
                onLine("• ${s.job.displayName.take(28)} — ${if (variant == 0) "só cor" else "cor + IA de corpo"}: " + listOf("achou o atleta certo", "marcou OUTRA pessoa", "não achou")[res])
            }
        }
        return Pair(Result(a[0], a[1], a[2]), Result(b[0], b[1], b[2]))
    }
}
