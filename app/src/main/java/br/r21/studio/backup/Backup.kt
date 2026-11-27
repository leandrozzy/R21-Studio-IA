package br.r21.studio.backup

import android.content.Context
import android.net.Uri
import br.r21.studio.R21App
import br.r21.studio.data.JobEntity
import br.r21.studio.data.JobStatus
import br.r21.studio.data.ProfileEntity
import br.r21.studio.data.SavedStyleEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Backup local versionado (perfis, estilos e projetos — sem vídeos originais). Exporta/importa pelo SAF. */
object Backup {
    private const val VERSION = 1
    private const val MAX_ENTRY = 20L * 1024 * 1024
    private val ALLOWED = setOf("manifest.json", "profiles.json", "styles.json", "jobs.json")

    suspend fun export(ctx: Context, dest: Uri) {
        val dao = R21App.instance.dao
        ctx.contentResolver.openOutputStream(dest, "wt")!!.use { os ->
            ZipOutputStream(os).use { z ->
                put(z, "manifest.json", JSONObject().put("version", VERSION).put("app", "R21 Studio IA").put("created", System.currentTimeMillis()).toString())
                put(z, "profiles.json", JSONArray().apply { dao.profilesOnce().forEach { p -> put(JSONObject().put("fullName", p.fullName).put("sportName", p.sportName).put("number", p.number).put("position", p.position).put("foot", p.foot).put("age", p.age).put("club", p.club).put("modality", p.modality).put("socials", p.socials).put("color", p.primaryColor).put("notes", p.notes)) } }.toString())
                put(z, "styles.json", JSONArray().apply { dao.stylesOnce().forEach { s -> put(JSONObject().put("name", s.name).put("config", s.configJson).put("fav", s.favorite)) } }.toString())
                val jobs = dao.pendingJobs() // jobs em andamento/fila
                put(z, "jobs.json", JSONArray().apply { jobs.forEach { j -> put(JSONObject().put("uri", j.sourceUri).put("name", j.displayName).put("config", j.configJson).put("selT", j.selTimeUs).put("l", j.selL.toDouble()).put("t", j.selT.toDouble()).put("r", j.selR.toDouble()).put("b", j.selB.toDouble())) } }.toString())
            }
        }
    }

    private fun put(z: ZipOutputStream, name: String, content: String) { z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray()); z.closeEntry() }

    /** Valida nomes (sem path traversal) e tamanhos antes de importar. Retorna resumo. */
    suspend fun import(ctx: Context, src: Uri): String {
        val dao = R21App.instance.dao
        val data = HashMap<String, String>()
        ctx.contentResolver.openInputStream(src)!!.use { ins ->
            ZipInputStream(ins).use { z ->
                var e = z.nextEntry
                var count = 0
                while (e != null) {
                    if (++count > 16) throw IllegalArgumentException("Backup inválido (entradas demais).")
                    val n = e.name
                    if (n !in ALLOWED || n.contains("..") || n.startsWith("/")) throw IllegalArgumentException("Backup inválido (entrada inesperada: $n).")
                    val bos = ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0L
                    while (true) { val r = z.read(buf); if (r < 0) break; total += r; if (total > MAX_ENTRY) throw IllegalArgumentException("Backup inválido (entrada muito grande)."); bos.write(buf, 0, r) }
                    data[n] = bos.toString("UTF-8"); e = z.nextEntry
                }
            }
        }
        val man = JSONObject(data["manifest.json"] ?: throw IllegalArgumentException("Backup sem manifesto."))
        if (man.optInt("version", 0) > VERSION) throw IllegalArgumentException("Backup de versão mais nova.")
        var np = 0; var ns = 0; var nj = 0
        data["profiles.json"]?.let { s -> val a = JSONArray(s); for (i in 0 until a.length()) { val o = a.getJSONObject(i)
            dao.upsertProfile(ProfileEntity(fullName = o.optString("fullName"), sportName = o.optString("sportName"), number = o.optString("number"), position = o.optString("position"), foot = o.optString("foot"), age = o.optString("age"), club = o.optString("club"), modality = o.optString("modality", "CAMPO"), socials = o.optString("socials"), primaryColor = o.optInt("color", 0xFFE10B1F.toInt()), notes = o.optString("notes"))); np++ } }
        data["styles.json"]?.let { s -> val a = JSONArray(s); for (i in 0 until a.length()) { val o = a.getJSONObject(i); dao.upsertStyle(SavedStyleEntity(name = o.optString("name"), configJson = o.optString("config"), favorite = o.optBoolean("fav", true))); ns++ } }
        data["jobs.json"]?.let { s -> val a = JSONArray(s); for (i in 0 until a.length()) { val o = a.getJSONObject(i)
            dao.insertJob(JobEntity(sourceUri = o.optString("uri"), displayName = o.optString("name"), configJson = o.optString("config"), selTimeUs = o.optLong("selT", -1), selL = o.optDouble("l").toFloat(), selT = o.optDouble("t").toFloat(), selR = o.optDouble("r").toFloat(), selB = o.optDouble("b").toFloat(), status = JobStatus.PAUSADO)); nj++ } }
        return "Importado: $np perfis, $ns estilos, $nj projetos."
    }
}
