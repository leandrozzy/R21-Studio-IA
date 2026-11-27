package br.r21.studio.auto

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri

/** Assinatura visual compacta (6 quadros, hash 8x8 de luminância) para achar vídeos repetidos sem comparar o arquivo inteiro. */
object Duplicates {
    fun signature(ctx: Context, uri: Uri, durationUs: Long): String {
        val mmr = MediaMetadataRetriever()
        val sb = StringBuilder()
        try {
            mmr.setDataSource(ctx, uri)
            for (i in 1..6) {
                val bmp = mmr.getScaledFrameAtTime(durationUs * i / 7, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 8, 8) ?: continue
                sb.append(hash(bmp)); bmp.recycle()
            }
        } catch (_: Exception) {} finally { try { mmr.release() } catch (_: Exception) {} }
        return sb.toString()
    }

    fun hash(b: Bitmap): String {
        val s = Bitmap.createScaledBitmap(b, 8, 8, true)
        val px = IntArray(64); s.getPixels(px, 0, 8, 0, 0, 8, 8)
        val l = px.map { ((it shr 16 and 0xFF) * 3 + (it shr 8 and 0xFF) * 6 + (it and 0xFF)) / 10 }
        val mean = l.average()
        val bits = l.map { if (it >= mean) 1 else 0 }
        val out = StringBuilder()
        for (i in 0 until 64 step 4) out.append(Integer.toHexString(bits[i] * 8 + bits[i + 1] * 4 + bits[i + 2] * 2 + bits[i + 3]))
        if (s !== b) s.recycle()
        return out.toString()
    }

    /** Fração de bits diferentes entre duas assinaturas (0 = idênticas). */
    fun distance(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty() || a.length != b.length) return 1f
        var d = 0
        for (i in a.indices) d += Integer.bitCount(a[i].digitToInt(16) xor b[i].digitToInt(16))
        return d.toFloat() / (a.length * 4)
    }

    fun isDuplicate(a: String, durA: Long, b: String, durB: Long): Boolean = kotlin.math.abs(durA - durB) < 1_500_000L && distance(a, b) < 0.12f
}
