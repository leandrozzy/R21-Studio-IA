package br.r21.studio.auto

import android.content.Context
import br.r21.studio.domain.SeedMark
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Pontos de seleção do atleta marcados pelo usuário em um vídeo do modo autônomo (um por corte). Ficam só no aparelho. */
object AutoSeeds {
    private fun file(ctx: Context, videoId: Long) = File(ctx.filesDir, "auto/seeds/$videoId.json")
    fun load(ctx: Context, videoId: Long): List<SeedMark> = try {
        val a = JSONArray(file(ctx, videoId).readText())
        (0 until a.length()).map { val e = a.getJSONObject(it); SeedMark(e.getLong("t"), e.getDouble("l").toFloat(), e.getDouble("tp").toFloat(), e.getDouble("r").toFloat(), e.getDouble("b").toFloat()) }
    } catch (_: Exception) { emptyList() }
    fun save(ctx: Context, videoId: Long, seeds: List<SeedMark>) {
        val f = file(ctx, videoId); f.parentFile?.mkdirs()
        if (seeds.isEmpty()) { f.delete(); return }
        f.writeText(JSONArray().apply { seeds.sortedBy { it.tUs }.forEach { put(JSONObject().put("t", it.tUs).put("l", it.l.toDouble()).put("tp", it.t.toDouble()).put("r", it.r.toDouble()).put("b", it.b.toDouble())) } }.toString())
    }
    fun hash(seeds: List<SeedMark>): String = if (seeds.isEmpty()) "" else "s" + seeds.joinToString("|") { "${it.tUs}:${it.l}:${it.t}" }.hashCode()
}
