package br.r21.studio.work

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import br.r21.studio.R21App
import br.r21.studio.data.JobEntity
import br.r21.studio.data.JobStatus
import br.r21.studio.domain.JobConfig
import br.r21.studio.domain.NBox
import br.r21.studio.domain.Perf
import br.r21.studio.domain.Track
import br.r21.studio.render.ExportParams
import br.r21.studio.render.Exporter
import br.r21.studio.render.MediaStoreSaver
import br.r21.studio.tracking.MediaFrameSource
import br.r21.studio.tracking.TRACKER_ENGINE_VERSION
import br.r21.studio.tracking.TrackStore
import br.r21.studio.tracking.TrackingCancelled
import br.r21.studio.tracking.TrackingPipeline
import br.r21.studio.tracking.TrackerConfig
import br.r21.studio.tracking.TrackConfig
import br.r21.studio.tracking.TargetTracker
import br.r21.studio.tracking.PlayerTracker
import br.r21.studio.tracking.Detectors
import br.r21.studio.tracking.VideoProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

object Queue {
    private const val NAME = "r21-queue"
    fun enqueue(ctx: Context, jobId: Long) {
        val req = OneTimeWorkRequestBuilder<ProcessWorker>().setInputData(workDataOf("jobId" to jobId)).addTag("job_$jobId").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }
    fun cancel(ctx: Context, jobId: Long) { WorkManager.getInstance(ctx).cancelAllWorkByTag("job_$jobId") }
}

class ProcessWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app get() = applicationContext as R21App
    private val dao get() = app.dao

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("Preparando…", 0f)

    private fun foreground(text: String, p: Float): ForegroundInfo {
        val n: Notification = NotificationCompat.Builder(applicationContext, R21App.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("R21 Studio IA").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setProgress(100, (p * 100).toInt(), p <= 0f).build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(1021, n, type)
    }

    private suspend fun progress(id: Long, status: String, p: Float, stage: String) {
        dao.setState(id, status, p, stage, "")
        try { setForeground(foreground(stage, p)) } catch (_: Exception) {}
    }

    override suspend fun doWork(): Result {
        val id = inputData.getLong("jobId", -1)
        val job = dao.job(id) ?: return Result.success()
        if (job.status == JobStatus.CANCELADO || job.status == JobStatus.CONCLUIDO || job.status == JobStatus.PAUSADO) return Result.success()
        try {
            setForeground(foreground("Preparando…", 0f))
        } catch (_: Exception) { /* sem permissão de notificação: segue sem foreground visível */ }
        try {
            run(job)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val cur = dao.job(id)
                if (cur != null && cur.status !in setOf(JobStatus.CANCELADO, JobStatus.PAUSADO)) dao.setState(id, JobStatus.PAUSADO, cur.progress, "Interrompido", "Retome para continuar (o cache de rastreamento é reaproveitado).")
            }
            throw e
        } catch (e: TrackingCancelled) {
            withContext(NonCancellable) { dao.setState(id, JobStatus.PAUSADO, 0f, "Interrompido", "") }
        } catch (e: Throwable) {
            dao.setState(id, JobStatus.ERRO, 0f, "Erro", friendly(e))
        }
        return Result.success() // falha individual não interrompe a fila
    }

    private fun friendly(e: Throwable): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            m.contains("No space", true) || m.contains("ENOSPC") -> "Sem espaço de armazenamento."
            e is androidx.media3.transformer.ExportException -> "Falha na exportação (${e.errorCodeName}). Tente a qualidade Econômica, outra resolução ou o modo Rápido."
            else -> m
        }
    }

    private fun analysisParams(job: JobEntity, cfg: JobConfig, durationUs: Long): Pair<Int, Int> {
        val lowBat = (applicationContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..15
        return when (if (cfg.perf == Perf.AUTOMATICO) (if (lowBat) Perf.RAPIDO else if (durationUs > 120_000_000L) Perf.RAPIDO else Perf.EQUILIBRADO) else cfg.perf) {
            Perf.RAPIDO -> Pair(480, 4)
            Perf.PRECISAO -> Pair(800, 2)
            else -> Pair(640, 3)
        }
    }

    private suspend fun waitCool(id: Long) {
        val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        var waited = 0
        while (Build.VERSION.SDK_INT >= 29 && pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && waited < 12) {
            dao.setProgress(id, 0f, "Aparelho aquecido — aguardando resfriar"); delay(10_000); waited++
        }
    }

    private var pipeStatsHolder: Map<String, Int> = emptyMap()

    private suspend fun run(job0: JobEntity) {
        val id = job0.id
        val uri = Uri.parse(job0.sourceUri)
        val cfg0 = JobConfig.fromJson(job0.configJson)
        progress(id, JobStatus.ANALISANDO, 0f, "Lendo vídeo")
        val info = VideoProbe.probe(applicationContext, uri) ?: throw IllegalStateException("Não foi possível ler este vídeo (formato/codec não suportado ou arquivo inacessível).")
        if (job0.selTimeUs < 0) throw IllegalStateException("Selecione o jogador antes de gerar.")
        val free = StatFs(applicationContext.cacheDir.path).availableBytes
        if (free < 300L * 1024 * 1024 + info.sizeBytes * 2) throw IllegalStateException("Espaço insuficiente para renderizar. Libere armazenamento e tente novamente.")
        waitCool(id)

        // --- rastreamento (com cache versionado: texto/cor não repetem a IA) ---
        val (analysisLong, stride) = analysisParams(job0, cfg0, info.durationUs)
        val box = NBox(job0.selL, job0.selT, job0.selR, job0.selB)
        val seedList = listOf(Pair(job0.selTimeUs, box)) + cfg0.extraSeeds.map { Pair(it.tUs, it.box) }
        val key = cacheKey(job0, info.sizeBytes, info.durationUs, analysisLong, stride) + (if (cfg0.extraSeeds.isEmpty()) "" else "_s" + cfg0.extraSeeds.joinToString("|") { "${it.tUs}${it.l}${it.t}" }.hashCode())
        val cacheFile = File(applicationContext.filesDir, "tracks/$key.trk")
        var track: Track? = if (cacheFile.exists()) TrackStore.read(cacheFile) else null
        if (track == null) {
            progress(id, JobStatus.RASTREANDO, 0f, "Rastreando jogador")
            val src = MediaFrameSource(applicationContext, uri, info, analysisLong, stride)
            var last = 0L
            val detector = withContext(Dispatchers.Default) { Detectors.get(applicationContext) }
            val useEmb = app.prefs.settings.first().embeddings
            val emb = if (useEmb) withContext(Dispatchers.Default) { br.r21.studio.tracking.Embedders.get(applicationContext) } else null
            val gal = if (emb != null) br.r21.studio.tracking.AthleteGallery.load(applicationContext) else emptyList()
            val created = ArrayList<TargetTracker>()
            val tcfg = when (cfg0.perf) { Perf.RAPIDO -> TrackConfig(detEvery = 2); else -> TrackConfig(detEvery = 1) }
            track = withContext(Dispatchers.Default) {
                val pipe = TrackingPipeline(src, TrackerConfig(), 1, if (detector != null) ({ TargetTracker(detector, tcfg, emb, gal).also { created.add(it) } }) else ({ PlayerTracker(TrackerConfig()) }))
                val t = pipe.runSeeds(seedList, { p ->
                    val now = System.currentTimeMillis()
                    if (now - last > 700) { last = now; kotlinx.coroutines.runBlocking { dao.setProgress(id, p * 0.4f, "Rastreando jogador") } }
                }, { !isActive() })
                pipeStatsHolder = pipe.stats
                if (emb != null) br.r21.studio.tracking.AthleteGallery.addAll(applicationContext, created.flatMap { it.learnedGallery })   // aprende do corte confirmado pelo usuário
                t
            }
            kotlin.coroutines.coroutineContext.ensureActive()
            TrackStore.write(track, cacheFile)
        }
        val cov = track.visibleFraction
        val diag = "Rastreio: atleta em ${(cov * 100).toInt()}% do vídeo" + if (pipeStatsHolder.isNotEmpty()) " · " + pipeStatsHolder.entries.joinToString(", ") { "${it.key}=${it.value}" } else ""
        dao.updateJob(dao.job(id)!!.copy(coverage = cov, trackKey = key, note = diag))
        if (cov < 0.10f) {
            dao.setState(id, JobStatus.REVISAO, 0.4f, "Revisão necessária", "O jogador foi localizado em menos de 10% do vídeo. Escolha outro momento/caixa e reprocesse.")
            return
        }

        // --- renderização ---
        progress(id, JobStatus.RENDERIZANDO, 0.4f, "Renderizando vídeo")
        val outFile = File(applicationContext.cacheDir, "exports/job_$id.mp4")
        var lastP = 0L
        val cfg = cfg0
        val outcome = Exporter.export(ExportParams(applicationContext, uri, info, cfg, track, outFile)) { p ->
            val now = System.currentTimeMillis()
            if (now - lastP > 900) { lastP = now; app.scope.let { kotlinx.coroutines.runBlocking(Dispatchers.IO) { dao.setProgress(id, 0.4f + 0.55f * p, "Renderizando vídeo") } } }
        }
        kotlin.coroutines.coroutineContext.ensureActive()

        progress(id, JobStatus.FINALIZANDO, 0.97f, "Salvando na galeria")
        val name = "R21_${(cfg.texts.name.ifBlank { "video" }).replace(Regex("[^A-Za-z0-9]+"), "_")}_${System.currentTimeMillis() / 1000}.mp4"
        val saved = MediaStoreSaver.saveVideo(applicationContext, outFile, name) ?: throw IllegalStateException("Não foi possível salvar na galeria.")
        outFile.delete()
        val fin = dao.job(id)!!
        dao.updateJob(fin.copy(status = JobStatus.CONCLUIDO, progress = 1f, stage = "Concluído", outputUri = saved.toString(), outW = outcome.width, outH = outcome.height,
            outSize = outcome.sizeBytes, note = outcome.note, message = "", updatedAt = System.currentTimeMillis()))
    }

    private fun isActive() = !isStopped

    private fun cacheKey(j: JobEntity, size: Long, dur: Long, aLong: Int, stride: Int): String {
        val s = "${j.sourceUri}|$size|$dur|${j.selTimeUs}|${j.selL}|${j.selT}|${j.selR}|${j.selB}|$aLong|$stride|$TRACKER_ENGINE_VERSION"
        return MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
