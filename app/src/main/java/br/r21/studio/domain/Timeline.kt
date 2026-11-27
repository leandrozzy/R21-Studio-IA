package br.r21.studio.domain

import org.json.JSONArray
import org.json.JSONObject

/** Câmera lenta no próprio trecho (replay=false) ou repetição do trecho em câmera lenta após ele (replay=true). */
data class SpeedSeg(val startUs: Long, val endUs: Long, val speed: Float, val replay: Boolean)
/** Congelamento: segura o quadro em tUs por holdMs. */
data class Freeze(val tUs: Long, val holdMs: Int)

object PieceKind { const val NORMAL = 0; const val SLOW = 1; const val REPLAY = 2; const val FREEZE = 3 }

/** Trecho contíguo do vídeo de saída: [srcStart, srcEnd] da origem, reproduzido em `speed`. */
data class Piece(val srcStart: Long, val srcEnd: Long, val speed: Float, val kind: Int, val outDurUs: Long)

/** Mapa de tempo saída<->origem usado por prévia/exportação/cena (única fonte de verdade). */
object Timeline {
    const val FREEZE_CLIP_US = 100_000L

    fun build(clipStart: Long, clipEnd: Long, segs: List<SpeedSeg>, freezes: List<Freeze>): List<Piece> {
        val slows = segs.filter { !it.replay && it.endUs > it.startUs }.map { SpeedSeg(it.startUs.coerceAtLeast(clipStart), it.endUs.coerceAtMost(clipEnd), it.speed.coerceIn(0.1f, 1f), false) }.filter { it.endUs > it.startUs }
        val replays = segs.filter { it.replay && it.endUs > it.startUs }.map { SpeedSeg(it.startUs.coerceAtLeast(clipStart), it.endUs.coerceAtMost(clipEnd), it.speed.coerceIn(0.1f, 1f), true) }.filter { it.endUs > it.startUs }
        val fr = freezes.filter { it.tUs in clipStart..clipEnd }
        val pts = sortedSetOf(clipStart, clipEnd)
        slows.forEach { pts.add(it.startUs); pts.add(it.endUs) }
        replays.forEach { pts.add(it.endUs) }
        fr.forEach { pts.add(it.tUs) }
        val list = pts.toList()
        val out = ArrayList<Piece>()
        fun add(a: Long, b: Long, speed: Float, kind: Int) { if (b > a) out.add(Piece(a, b, speed, kind, (((b - a) / speed).toLong()))) }
        for (i in 0 until list.size - 1) {
            val a = list[i]; val b = list[i + 1]
            val slow = slows.firstOrNull { a >= it.startUs && b <= it.endUs }
            if (slow != null) add(a, b, slow.speed, PieceKind.SLOW) else add(a, b, 1f, PieceKind.NORMAL)
            for (r in replays) if (r.endUs == b) add(r.startUs, r.endUs, r.speed, PieceKind.REPLAY)
            for (f in fr) if (f.tUs == b && b < clipEnd + 1) out.add(Piece(b, b + FREEZE_CLIP_US, FREEZE_CLIP_US.toFloat() / (f.holdMs * 1000f), PieceKind.FREEZE, f.holdMs * 1000L))
        }
        if (out.isEmpty()) out.add(Piece(clipStart, clipEnd, 1f, PieceKind.NORMAL, clipEnd - clipStart))
        return out
    }

    fun outDuration(p: List<Piece>) = p.sumOf { it.outDurUs }

    /** (peça, deslocamento em µs de saída dentro dela) para um instante de saída. */
    fun locate(p: List<Piece>, outUs: Long): Pair<Piece, Long> {
        var acc = 0L
        for (x in p) { if (outUs < acc + x.outDurUs) return Pair(x, (outUs - acc).coerceAtLeast(0)); acc += x.outDurUs }
        val last = p.last(); return Pair(last, last.outDurUs)
    }

    fun srcAt(p: List<Piece>, outUs: Long): Long {
        val (x, off) = locate(p, outUs)
        return if (x.kind == PieceKind.FREEZE) x.srcStart else (x.srcStart + off * x.speed).toLong().coerceAtMost(x.srcEnd)
    }

    /** Primeiro instante de saída em que a origem srcUs é exibida em velocidade normal ou lenta (ignora replay/congelar). */
    fun outTimeOf(p: List<Piece>, srcUs: Long): Long {
        var acc = 0L
        for (x in p) {
            if ((x.kind == PieceKind.NORMAL || x.kind == PieceKind.SLOW) && srcUs in x.srcStart..x.srcEnd) return acc + ((srcUs - x.srcStart) / x.speed).toLong()
            acc += x.outDurUs
        }
        return 0L
    }

    fun segsToJson(s: List<SpeedSeg>, f: List<Freeze>): JSONObject = JSONObject()
        .put("segs", JSONArray().apply { s.forEach { put(JSONObject().put("s", it.startUs).put("e", it.endUs).put("v", it.speed.toDouble()).put("r", it.replay)) } })
        .put("freezes", JSONArray().apply { f.forEach { put(JSONObject().put("t", it.tUs).put("h", it.holdMs)) } })

    fun segsFromJson(o: JSONObject?): Pair<List<SpeedSeg>, List<Freeze>> {
        if (o == null) return Pair(emptyList(), emptyList())
        val a = o.optJSONArray("segs"); val b = o.optJSONArray("freezes")
        return Pair((0 until (a?.length() ?: 0)).map { val e = a!!.getJSONObject(it); SpeedSeg(e.getLong("s"), e.getLong("e"), e.getDouble("v").toFloat(), e.getBoolean("r")) },
            (0 until (b?.length() ?: 0)).map { val e = b!!.getJSONObject(it); Freeze(e.getLong("t"), e.getInt("h")) })
    }
}
