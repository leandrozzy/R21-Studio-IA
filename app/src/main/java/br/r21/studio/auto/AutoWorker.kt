package br.r21.studio.auto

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
import br.r21.studio.data.AutoOutputEntity
import br.r21.studio.data.AutoVideoEntity
import br.r21.studio.render.MediaStoreSaver
import br.r21.studio.tracking.Appearance
import br.r21.studio.tracking.Detectors
import br.r21.studio.tracking.VideoProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object AutoStatus {
    const val IMPORTADO = "IMPORTADO"; const val ANALISANDO = "ANALISANDO"; const val RASTREANDO = "RASTREANDO"; const val PLANEJANDO = "PLANEJANDO"
    const val GRAFICOS = "GRAFICOS"; const val RENDERIZANDO = "RENDERIZANDO"; const val VALIDANDO = "VALIDANDO"; const val CONCLUIDO = "CONCLUIDO"
    const val PAUSADO = "PAUSADO"; const val FALHOU = "FALHOU"; const val CANCELADO = "CANCELADO"
    val ACTIVE = setOf(ANALISANDO, RASTREANDO, PLANEJANDO, GRAFICOS, RENDERIZANDO, VALIDANDO)
    fun label(s: String) = when (s) { IMPORTADO -> "Importado"; ANALISANDO -> "Analisando"; RASTREANDO -> "Rastreando"; PLANEJANDO -> "Planejando"; GRAFICOS -> "Gráficos"; RENDERIZANDO -> "Renderizando"
        VALIDANDO -> "Validando"; CONCLUIDO -> "Concluído"; PAUSADO -> "Pausado"; FALHOU -> "Falhou"; CANCELADO -> "Cancelado"; else -> s }
}

object AutoQueue {
    fun enqueue(ctx: Context, projectId: Long, mode: String = "full", overrides: String = "") {
        val req = OneTimeWorkRequestBuilder<AutoWorker>().setInputData(workDataOf("projectId" to projectId, "mode" to mode, "overrides" to overrides)).addTag("auto_$projectId").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("r21-auto-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }
    fun cancel(ctx: Context, projectId: Long) { WorkManager.getInstance(ctx).cancelAllWorkByTag("auto_$projectId") }
}

/** Execução do Editor Autônomo em segundo plano: importar → analisar → rastrear → planejar → gráficos → renderizar → validar. */
class AutoWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app get() = applicationContext as R21App
    private val dao get() = app.dao

    override suspend fun getForegroundInfo(): ForegroundInfo = fg("Edição autônoma", 0f)

    private fun fg(text: String, p: Float): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, R21App.CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("R21 Studio — Edição Autônoma")
            .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setProgress(100, (p * 100).toInt(), p <= 0f).build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(1022, n, type)
    }

    private suspend fun state(id: Long, status: String, stage: String, p: Float, msg: String = "") {
        dao.setAutoState(id, status, stage, p.coerceIn(0f, 1f), msg)
        try { setForeground(fg("$stage", p)) } catch (_: Exception) {}
    }

    override suspend fun doWork(): Result {
        val id = inputData.getLong("projectId", -1); val mode = inputData.getString("mode") ?: "full"
        val proj = dao.autoProject(id) ?: return Result.success()
        if (proj.status == AutoStatus.CANCELADO) return Result.success()
        try { setForeground(fg("Preparando…", 0f)) } catch (_: Exception) {}
        try {
            run(id, mode, inputData.getString("overrides") ?: "")
        } catch (e: CancellationException) {
            withContext(NonCancellable) { val cur = dao.autoProject(id); if (cur != null && cur.status !in setOf(AutoStatus.CANCELADO, AutoStatus.PAUSADO)) dao.setAutoState(id, AutoStatus.PAUSADO, "Interrompido", cur.progress, "Retome para continuar: análises já feitas ficam em cache.") }
            throw e
        } catch (e: VideoAnalyzer.CancelledException) {
            withContext(NonCancellable) { val cur = dao.autoProject(id); if (cur != null && cur.status !in setOf(AutoStatus.CANCELADO, AutoStatus.PAUSADO)) dao.setAutoState(id, AutoStatus.PAUSADO, "Interrompido", cur.progress, "") }
        } catch (e: Throwable) {
            dao.setAutoState(id, AutoStatus.FALHOU, "Falhou", 0f, e.message ?: e.javaClass.simpleName)
        }
        return Result.success()
    }

    private fun lowBattery(): Boolean {
        val bm = applicationContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return cap in 1..12 && !bm.isCharging
    }

    private suspend fun guard(id: Long, what: String) {
        val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        var waited = 0
        while (Build.VERSION.SDK_INT >= 29 && pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && waited < 18) { state(id, AutoStatus.ANALISANDO, "Aparelho aquecido — aguardando resfriar", dao.autoProject(id)?.progress ?: 0f); delay(10_000); waited++ }
        if (lowBattery()) { dao.setAutoState(id, AutoStatus.PAUSADO, "Bateria baixa", dao.autoProject(id)?.progress ?: 0f, "Pausado por bateria baixa antes de: $what. Conecte o carregador e retome."); throw CancellationException("bateria") }
        val free = StatFs(applicationContext.cacheDir.path).availableBytes
        if (free < 400L * 1024 * 1024) throw IllegalStateException("Espaço insuficiente (${free / 1048576} MB livres). Libere armazenamento e retome.")
    }

    /** Referências no formato atual; as antigas (histograma YUV) são recalculadas do recorte salvo, sem o usuário refazer nada. */
    private suspend fun refsOf(list: List<br.r21.studio.data.AthleteRefEntity>): List<Appearance> = list.mapNotNull { r ->
        val t = VideoAnalyzer.bytesToFloats(r.torso); val l = VideoAnalyzer.bytesToFloats(r.legs)
        if (t.size == Appearance.SIZE && l.size == Appearance.SIZE) Appearance(t, l)
        else try {
            val bmp = android.graphics.BitmapFactory.decodeFile(r.thumbPath) ?: return@mapNotNull null
            val a = VideoAnalyzer.appearanceFrom(bmp, br.r21.studio.domain.NBox(0f, 0f, 1f, 1f))
            dao.deleteRef(r.id); dao.insertRef(br.r21.studio.data.AthleteRefEntity(profileId = r.profileId, label = r.label, torso = VideoAnalyzer.floatsToBytes(a.torso), legs = VideoAnalyzer.floatsToBytes(a.legs), thumbPath = r.thumbPath, createdAt = r.createdAt))
            a
        } catch (_: Exception) { null }
    }

    private suspend fun run(id: Long, mode: String, overrides: String) {
        val proj = dao.autoProject(id)!!
        val settings = effectiveSettings(proj.settingsJson, overrides)
        val analysisDir = File(applicationContext.filesDir, "auto/analysis")
        val refs = refsOf(dao.refsOnce()); val refEntities = dao.refsOnce()
        val refsHash = MessageDigest.getInstance("SHA-1").digest(refEntities.flatMap { (it.torso + it.legs).toList() }.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)
        val perf = when (app.prefs.settings.first().perf) { "RAPIDO" -> 0; "PRECISAO" -> 2; else -> 1 }

        // ---------- análise ----------
        val videos = dao.autoVideos(id)
        val usable = videos.filter { it.duplicateOf == 0L }
        val detector = Detectors.get(applicationContext)
        val totalDur = usable.sumOf { it.durationUs.coerceAtLeast(1) }.toFloat().coerceAtLeast(1f)
        var doneDur = 0f
        val analyses = HashMap<Long, VideoAnalysis>()
        if (mode == "full" || mode == "replan" || mode.startsWith("render")) {
            for (v in usable) {
                val share = v.durationUs.coerceAtLeast(1) / totalDur
                if (detector == null) throw IllegalStateException("Detector de pessoas indisponível (modelo não encontrado no APK).")
                guard(id, "analisar ${v.name}")
                try {
                    val uri = Uri.parse(v.uri)
                    val info = VideoProbe.probe(applicationContext, uri) ?: throw IllegalStateException("Vídeo ilegível ou formato não suportado.")
                    val an = VideoAnalyzer(applicationContext, detector)
                    val seeds = AutoSeeds.load(applicationContext, v.id)
                    val key = an.cacheKey(v.uri, info.sizeBytes, info.durationUs, refsHash, "p$perf", AutoSeeds.hash(seeds))  // inclui a versão do motor: análises antigas não são reaproveitadas
                    var a = AnalysisStore.load(analysisDir, key, v.id)
                    if (a == null) {
                        state(id, AutoStatus.ANALISANDO, "Analisando ${v.name}", 0.55f * doneDur / totalDur)
                        a = an.analyze(v.id, uri, refs, perf, { p, st ->
                            val pr = 0.55f * (doneDur + share * totalDur * p) / totalDur
                            kotlinx.coroutines.runBlocking { dao.setAutoState(id, if (st.startsWith("Rastr")) AutoStatus.RASTREANDO else AutoStatus.ANALISANDO, "$st — ${v.name}", pr, "") }
                        }, { isStopped }, seeds, app.prefs.settings.first().embeddings)
                        AnalysisStore.save(analysisDir, key, a)
                    }
                    analyses[v.id] = a
                    dao.updateAutoVideo(v.copy(status = "ANALISADO", analysisKey = key, width = info.width, height = info.height, fps = info.fps, durationUs = info.durationUs, sizeBytes = info.sizeBytes, hasAudio = info.hasAudio,
                        momentCount = a.moments.size, athleteCoverage = a.coverage, error = a.warnings.joinToString(" • ")))
                } catch (e: CancellationException) { throw e } catch (e: VideoAnalyzer.CancelledException) { throw e } catch (e: Throwable) {
                    dao.updateAutoVideo(v.copy(status = "FALHOU", error = "${e.javaClass.simpleName}: ${e.message ?: "sem mensagem"} @ ${e.stackTrace.firstOrNull() ?: ""}")) // lote segue
                }
                doneDur += share * totalDur
            }
        }
        if (analyses.isEmpty()) { state(id, AutoStatus.FALHOU, "Falhou", 0f, "Nenhum vídeo pôde ser analisado. Veja os avisos por vídeo."); return }

        // ---------- plano ----------
        if (mode == "full" || mode == "replan") {
            state(id, AutoStatus.PLANEJANDO, "Planejando a edição", 0.57f)
            val metas = analyses.mapValues { (k, a) -> VideoMeta(k, a.info.durationUs, a.info.fps, a.info.width, a.info.height) }
            val musics = dao.musicEnabled().mapNotNull { m -> MusicService.load(m)?.let { MusicEntry(m.id, m.title, it) } }
            val ds = DirectorSettings(style = settings.editStyle(), outputs = settings.outputKinds(), targetMinSec = settings.targetMinSec, targetMaxSec = settings.targetMaxSec, musicEnabled = settings.musicEnabled && settings.licenseAck,
                slowmoReplay = settings.slowmo, intro = if (settings.introUri.isNotBlank()) "file" else "generated", outro = if (settings.outroUri.isNotBlank()) "file" else "generated")
            val moments = analyses.values.flatMap { it.moments }
            val plans = Director.plan(moments, metas, ds, musics, proj.name)
            val musicDur = musics.associate { it.id to it.analysis.durationSec }
            var created = 0
            val notes = ArrayList<String>()
            for (p in plans) {
                val issues = PlanValidator.validate(p, metas, musicDur)
                if (issues.any { it.error }) { notes.add("Plano '${p.title}' descartado: ${issues.filter { it.error }.joinToString("; ") { it.message }}"); continue }
                dao.insertAutoOutput(AutoOutputEntity(projectId = id, kind = p.kind.name, title = p.title, aspect = p.aspect, durationMs = p.durationUs / 1000, planJson = p.toJson(), status = "PLANEJADO",
                    message = (p.warnings + issues.map { it.message }).joinToString(" • ")))
                created++
            }
            if (created == 0) {
                dao.updateAutoProject(dao.autoProject(id)!!.copy(status = AutoStatus.CONCLUIDO, stage = "Sem lances suficientes", progress = 1f, message = ("Nenhum vídeo foi criado. " + dao.autoVideos(id).joinToString(" ") { v -> "[${v.name}: " + (if (v.status == "FALHOU") "falhou — ${v.error}" else "atleta em ${(v.athleteCoverage * 100).toInt().coerceAtLeast(0)}% do vídeo, ${v.momentCount} lance(s)") + "]" } + " Se o atleta aparece em 0%, cadastre uma referência com esse uniforme; nada foi inventado. ${notes.joinToString(" ")}").trim(), updatedAt = System.currentTimeMillis()))
                return
            }
        }

        // ---------- renderização + validação ----------
        val outputs = dao.autoOutputs(id).filter { if (mode.startsWith("render:")) it.id == mode.removePrefix("render:").toLongOrNull() else it.status == "PLANEJADO" }
        if (analyses.size < usable.size) { /* vídeos sem análise válida ficam fora dos planos */ }
        var oi = 0
        for (o in outputs) {
            val base = 0.6f + 0.4f * oi / outputs.size; val span = 0.4f / outputs.size
            guard(id, "renderizar ${o.title}")
            state(id, AutoStatus.GRAFICOS, "Preparando gráficos — ${o.title}", base)
            val plan = EditPlan.fromJson(o.planJson)
            // cada plano referencia vídeos pelo id; reanálise a partir do cache se necessário
            val needed = plan.segments.map { it.videoId }.toSet()
            val srcs = HashMap<Long, ClipSource>()
            for (vid in needed) {
                val v = videos.firstOrNull { it.id == vid } ?: continue
                val a = analyses[vid] ?: AnalysisStore.load(analysisDir, v.analysisKey, vid) ?: continue
                srcs[vid] = ClipSource(Uri.parse(v.uri), a.info, a.signals.track)
            }
            if (srcs.isEmpty()) { dao.updateAutoOutput(o.copy(status = "FALHOU", message = "Fontes indisponíveis.")); oi++; continue }
            val musicUri = plan.music?.let { dao.musicById(it.trackId)?.uri?.let(Uri::parse) }
            val introUri = settings.introUri.takeIf { it.isNotBlank() && settings.introMode != "omit" }?.let(Uri::parse)
            val outroUri = settings.outroUri.takeIf { it.isNotBlank() && settings.outroMode != "omit" }?.let(Uri::parse)
            val outFile = File(applicationContext.cacheDir, "auto/out_${o.id}.mp4")
            val work = File(applicationContext.cacheDir, "auto/work").apply { mkdirs() }
            var outcome: RenderOutcome? = null; var err: String? = null
            for (attempt in 0..1) {
                try {
                    val st = if (attempt == 0) settings else settings.copy(resolutionH = 1280)
                    state(id, AutoStatus.RENDERIZANDO, "Renderizando — ${o.title}" + if (attempt > 0) " (720p)" else "", base)
                    var last = 0L
                    outcome = PlanRenderer.render(RenderSpec(applicationContext, plan, srcs, st, musicUri, introUri, outroUri, outFile, work)) { p, stg ->
                        val now = System.currentTimeMillis()
                        if (now - last > 900) { last = now; kotlinx.coroutines.runBlocking(Dispatchers.IO) { dao.setAutoState(id, AutoStatus.RENDERIZANDO, "$stg — ${o.title}", base + span * 0.85f * p, "") } }
                    }
                    err = null; break
                } catch (e: CancellationException) { throw e } catch (e: Throwable) { err = e.message ?: e.javaClass.simpleName }
            }
            val oc = outcome
            if (oc == null) { dao.updateAutoOutput(o.copy(status = "FALHOU", message = "Falha na exportação: $err (tentado também em 720p).")); oi++; continue }
            state(id, AutoStatus.VALIDANDO, "Validando — ${o.title}", base + span * 0.9f)
            val report = withContext(Dispatchers.Default) { OutputValidator.validate(applicationContext, outFile, null, oc.plannedDurUs, oc.width, oc.height, true, oc.peak) }
            if (!report.ok) {
                dao.updateAutoOutput(o.copy(status = "FALHOU", validationJson = report.toJson(), message = "Arquivo reprovado na revisão: " + report.issues.filter { it.error }.joinToString("; ") { it.message }))
                outFile.delete(); oi++; continue
            }
            val name = "R21_auto_${o.kind.lowercase()}_${System.currentTimeMillis() / 1000}.mp4"
            val saved = MediaStoreSaver.saveVideo(applicationContext, outFile, name)
            outFile.delete()
            if (saved == null) { dao.updateAutoOutput(o.copy(status = "FALHOU", validationJson = report.toJson(), message = "Não foi possível salvar na galeria.")); oi++; continue }
            dao.updateAutoOutput(dao.autoOutput(o.id)!!.copy(status = "CONCLUIDO", outputUri = saved.toString(), width = oc.width, height = oc.height, sizeBytes = oc.sizeBytes, validationJson = report.toJson(),
                message = (o.message + " " + oc.note + " " + report.issues.joinToString(" • ") { it.message }).trim(), durationMs = oc.plannedDurUs / 1000))
            oi++
        }
        val done = dao.autoOutputs(id)
        val okN = done.count { it.status == "CONCLUIDO" }
        val finalStatus = if (okN > 0) AutoStatus.CONCLUIDO else AutoStatus.FALHOU
        dao.updateAutoProject(dao.autoProject(id)!!.copy(status = finalStatus, stage = AutoStatus.label(finalStatus), progress = 1f, updatedAt = System.currentTimeMillis(),
            message = "$okN de ${done.size} vídeos concluídos." + if (okN == 0) " Todos falharam; veja os detalhes de cada vídeo." else ""))
    }

    private fun effectiveSettings(json: String, overrides: String): AutoSettings {
        var s = settingsFromJson(json)
        if (overrides.isNotBlank()) try {
            val o = JSONObject(overrides)
            if (o.has("style")) s = s.copy(style = o.getString("style")); if (o.has("outputs")) s = s.copy(outputs = o.getString("outputs"))
            if (o.has("music")) s = s.copy(musicEnabled = o.getBoolean("music"))
        } catch (_: Exception) {}
        return s
    }

    companion object {
        fun settingsToJson(s: AutoSettings): String = JSONObject().put("style", s.style).put("outputs", s.outputs).put("tmin", s.targetMinSec.toDouble()).put("tmax", s.targetMaxSec.toDouble()).put("music", s.musicEnabled)
            .put("ambient", s.preserveAmbient).put("slowmo", s.slowmo).put("intro", s.introUri).put("outro", s.outroUri).put("imode", s.introMode).put("omode", s.outroMode).put("quality", s.quality).put("res", s.resolutionH)
            .put("name", s.athleteName).put("num", s.number).put("foot", s.foot).put("mod", s.modality).put("club", s.club).put("social", s.social).put("color", s.primaryColor).put("labels", s.showLabels).put("lic", s.licenseAck).put("cc", s.clubCampo).put("sc", s.socialCampo).put("cf", s.clubFutsal).put("sf", s.socialFutsal).put("ct", s.clubTreino).put("st", s.socialTreino).put("own", s.ownSocial).toString()
        fun settingsFromJson(j: String): AutoSettings = try {
            val o = JSONObject(j); val d = AutoSettings()
            AutoSettings(o.optString("style", d.style), o.optString("outputs", d.outputs), o.optDouble("tmin", d.targetMinSec.toDouble()).toFloat(), o.optDouble("tmax", d.targetMaxSec.toDouble()).toFloat(), o.optBoolean("music", d.musicEnabled),
                o.optBoolean("ambient", true), o.optBoolean("slowmo", true), o.optString("intro"), o.optString("outro"), o.optString("imode", "auto"), o.optString("omode", "auto"), o.optString("quality", d.quality), o.optInt("res", 1920),
                o.optString("name", d.athleteName), o.optString("num", d.number), o.optString("foot", d.foot), o.optString("mod", d.modality), o.optString("club"), o.optString("social"), o.optInt("color", d.primaryColor), o.optBoolean("labels", true), o.optBoolean("lic", false),
                o.optString("cc", d.clubCampo), o.optString("sc", d.socialCampo), o.optString("cf", d.clubFutsal), o.optString("sf", d.socialFutsal), o.optString("ct", d.clubTreino), o.optString("st", d.socialTreino), o.optString("own", d.ownSocial))
        } catch (_: Exception) { AutoSettings() }
    }
}
