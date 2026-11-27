package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import br.r21.studio.domain.Track
import br.r21.studio.domain.TrackSample
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

class TrackingCancelled : RuntimeException()

/**
 * Executa o rastreamento do alvo escolhido em t0: passe para frente (decodificação sequencial)
 * e passe para trás em blocos limitados em memória.
 */
class TrackingPipeline(
    private val source: FrameSource,
    private val cfg: TrackerConfig = TrackerConfig(),
    private val frameStride: Int = 1,
    private val factory: () -> FrameTracker = { PlayerTracker(cfg) },
) {

    var frameObserver: ((AFrame) -> Unit)? = null
    val stats = LinkedHashMap<String, Int>()
    private fun absorb(t: FrameTracker) { if (t is TargetTracker) t.stats.forEach { (k, v) -> stats[k] = (stats[k] ?: 0) + v } }
    val balls = ArrayList<br.r21.studio.auto.BallSample>()
    val camera = ArrayList<br.r21.studio.auto.CamSample>()

    /**
     * Modo autônomo, passe único: nenhuma seleção manual. O rastreador procura pelas referências do atleta e, ao travar,
     * segue o resto do vídeo; se travou tarde, recupera o trecho anterior com um passe curto para trás.
     */
    fun runFromReferences(refs: List<Appearance>, onProgress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }, rangeStartUs: Long = 0L, rangeEndUs: Long = Long.MAX_VALUE): Track {
        val dur = minOf(source.info.durationUs, rangeEndUs)
        val tr = factory() as? TargetTracker ?: throw IllegalStateException("modo autônomo exige o rastreador guiado por detector")
        val samples = ArrayList<TrackSample>()
        var started = false
        source.frames(rangeStartUs, dur + 1_000_000L) { f ->
            if (cancelled()) throw TrackingCancelled()
            frameObserver?.invoke(f)
            if (!started) { tr.startFromReferences(f, refs); started = true } else samples.add(tr.step(f))
            onProgress((f.ptsUs.toFloat() / dur.coerceAtLeast(1)).coerceIn(0f, 1f) * 0.92f)
            true
        }
        val cuts = ArrayList<Long>(tr.cutsUs)
        balls.addAll(tr.balls); camera.addAll(tr.camera); absorb(tr)
        val first = samples.firstOrNull { it.visible }
        if (first != null && rangeStartUs == 0L && first.ptsUs > 1_200_000L) {
            // trecho anterior ao travamento: passe para trás a partir da primeira detecção confirmada
            val back = TrackingPipeline(source, cfg, 1, factory)
            val bt = back.run(first.ptsUs, first.box, {}, cancelled, 0L, first.ptsUs)
            samples.addAll(bt.samples.filter { it.ptsUs < first.ptsUs }); cuts.addAll(bt.cutsUs.toList())
            balls.addAll(back.balls.filter { it.ptsUs < first.ptsUs }); camera.addAll(back.camera.filter { it.ptsUs < first.ptsUs })
        }
        onProgress(1f)
        return TrackSmoother.smooth(samples, cuts.distinct().sorted().toLongArray(), source.effectiveFrameUs)
    }

    /**
     * Vários pontos de seleção (um por corte): cada ponto rastreia para frente e para trás até o meio do caminho até o ponto vizinho.
     * É o equivalente a "no início de cada corte eu seleciono o jogador e o app segue".
     */
    fun runSeeds(seeds: List<Pair<Long, NBox>>, onProgress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }): Track {
        val sorted = seeds.sortedBy { it.first }
        if (sorted.size == 1) return run(sorted[0].first, sorted[0].second, onProgress, cancelled)
        val samples = ArrayList<TrackSample>(); val cuts = ArrayList<Long>()
        for ((i, sd) in sorted.withIndex()) {
            val rs = if (i == 0) 0L else (sorted[i - 1].first + sd.first) / 2
            val re = if (i == sorted.size - 1) Long.MAX_VALUE else (sd.first + sorted[i + 1].first) / 2
            val sub = TrackingPipeline(source, cfg, frameStride, factory)
            val t = sub.run(sd.first, sd.second, { p -> onProgress((i + p) / sorted.size) }, cancelled, rs, re)
            samples.addAll(t.samples.filter { it.ptsUs in rs..re }); cuts.addAll(t.cutsUs.toList())
            balls.addAll(sub.balls); camera.addAll(sub.camera); sub.stats.forEach { (k, v) -> stats[k] = (stats[k] ?: 0) + v }
        }
        onProgress(1f)
        return TrackSmoother.smooth(samples.distinctBy { it.ptsUs }, cuts.distinct().sorted().toLongArray(), source.effectiveFrameUs)
    }

    fun run(t0Us: Long, box: NBox, onProgress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false }, rangeStartUs: Long = 0L, rangeEndUs: Long = Long.MAX_VALUE): Track {
        val dur = minOf(source.info.durationUs, rangeEndUs)
        val samples = ArrayList<TrackSample>()
        val cuts = ArrayList<Long>()
        var initFrame: AFrame? = null

        // --- frente ---
        val fwd = factory()
        var started = false
        val fwdShare = if (t0Us > 0) 0.6f else 0.98f
        var idx = 0
        source.frames(t0Us, dur + 1_000_000L) { f ->
            if (cancelled()) throw TrackingCancelled()
            if (!started) {
                samples.add(fwd.init(f, box)); initFrame = f; started = true
            } else {
                if (idx++ % frameStride == 0) samples.add(fwd.step(f))
                // sem "stride" para cortes: assinatura é avaliada apenas nos quadros processados
            }
            val span = (dur - t0Us).coerceAtLeast(1L)
            onProgress(fwdShare * ((f.ptsUs - t0Us).toFloat() / span).coerceIn(0f, 1f))
            true
        }
        cuts.addAll(fwd.cutsUs); balls.addAll(fwd.balls); camera.addAll(fwd.camera); absorb(fwd)

        // --- trás (blocos de 4 s) ---
        val first = initFrame
        if (first != null && t0Us > rangeStartUs) {
            val bwd = factory()
            bwd.init(first, box)
            val block = 4_000_000L
            var blockEnd = t0Us
            while (blockEnd > rangeStartUs) {
                if (cancelled()) throw TrackingCancelled()
                val blockStart = (blockEnd - block).coerceAtLeast(rangeStartUs)
                val frames = ArrayList<AFrame>()
                source.frames(blockStart, blockEnd) { f -> if (f.ptsUs < blockEnd && f.ptsUs != t0Us) frames.add(f); true }
                var k = 0
                for (f in frames.asReversed()) {
                    if (k++ % frameStride != 0) continue
                    samples.add(bwd.step(f))
                }
                cuts.addAll(bwd.cutsUs.also { })
                bwd.cutsUs.clear()
                blockEnd = blockStart
                onProgress((0.6f + 0.4f * (1f - blockEnd.toFloat() / t0Us)).coerceIn(0f, 1f))
            }
            balls.addAll(bwd.balls); camera.addAll(bwd.camera); absorb(bwd)
        }
        onProgress(1f)
        return TrackSmoother.smooth(samples, cuts.distinct().sorted().toLongArray(), source.effectiveFrameUs)
    }
}

/** Persistência binária do cache de rastreamento. */
object TrackStore {
    private const val MAGIC = 0x52323154 // "R21T"
    fun write(track: Track, f: File) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(MAGIC); o.writeInt(track.engineVersion); o.writeLong(track.frameUs)
            o.writeInt(track.cutsUs.size); track.cutsUs.forEach { o.writeLong(it) }
            o.writeInt(track.samples.size)
            for (s in track.samples) {
                o.writeLong(s.ptsUs); o.writeFloat(s.box.l); o.writeFloat(s.box.t); o.writeFloat(s.box.r); o.writeFloat(s.box.b)
                o.writeBoolean(s.visible); o.writeFloat(s.conf); o.writeByte(s.origin.toInt()); o.writeFloat(s.alpha)
            }
        }
        tmp.renameTo(f)
    }

    fun read(f: File): Track? = try {
        DataInputStream(f.inputStream().buffered()).use { i ->
            if (i.readInt() != MAGIC) return null
            val ver = i.readInt(); val fu = i.readLong()
            val nc = i.readInt(); val cuts = LongArray(nc) { i.readLong() }
            val n = i.readInt()
            if (n < 0 || n > 5_000_000) return null
            val list = ArrayList<TrackSample>(n)
            repeat(n) {
                val p = i.readLong(); val b = NBox(i.readFloat(), i.readFloat(), i.readFloat(), i.readFloat())
                val vis = i.readBoolean(); val c = i.readFloat(); val o = i.readByte(); val a = i.readFloat()
                list.add(TrackSample(p, b, vis, c, o, a))
            }
            if (ver != TRACKER_ENGINE_VERSION) null else Track(list, cuts, ver, fu)
        }
    } catch (e: Exception) { null }
}
