package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import br.r21.studio.domain.VideoInfo
import kotlin.math.abs
import kotlin.math.sin

/** Vídeo sintético determinístico: câmera com pan, alvos móveis texturizados, oclusões e cortes. */
class SyntheticSource(
    val w: Int = 320, val h: Int = 180, val frames: Int = 240, val fps: Int = 30,
    val cutAtFrame: Int = -1,
    val occluderRange: IntRange? = null,
    val distractor: Boolean = true,
    val panPerFrame: Float = 0.3f,
    val absent: IntRange? = null,
    val distractorJersey: IntArray = intArrayOf(30, 80, 220),
) : FrameSource {
    override val info = VideoInfo(w, h, 0, frames * 1_000_000L / fps, fps.toFloat(), false, "video/avc", 0)

    class P(val x: Float, val y: Float, val pw: Float, val ph: Float)

    fun target(f: Int): P {
        // percurso curvo com mudança de direção
        val t = f / 30f
        val x = 60f + 28f * t + 30f * sin(t * 0.9f)
        val y = 95f + 18f * sin(t * 0.7f)
        return P(x + (if (cutAtFrame in 0..f) 80f else 0f) - (if (cutAtFrame in 0..f) 0f else 0f), y + (if (cutAtFrame in 0..f) -10f else 0f), 18f, 44f)
    }

    fun distractorP(f: Int): P {
        val isAfterCut = cutAtFrame in 0..f
        return P(if (distractor) 240f - f * 0.5f + (if (isAfterCut) -40f else 0f) else -100f, 100f, 18f, 44f)
    }
    fun box(p: P) = NBox.fromCenter(p.x / w, p.y / h, p.pw / w, p.ph / h)
    /** Pessoas que um detector real veria (alvo ausente/oculto por oclusão total não é detectado). */
    fun personBoxes(f: Int): List<NBox> {
        val out = ArrayList<NBox>()
        if (distractor) out.add(box(distractorP(f)))
        val hidden = (absent != null && f in absent) || (occluderRange != null && f in occluderRange)
        if (!hidden) out.add(box(target(f)))
        return out
    }
    fun gtBox(f: Int): NBox { val p = target(f); return NBox.fromCenter(p.x / w, p.y / h, p.pw / w, p.ph / h) }

    private fun noise(x: Int, y: Int, seed: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 144665
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFF) / 255f
    }

    private fun render(f: Int): AFrame {
        val isAfterCut = cutAtFrame in 0..f
        val pan = f * panPerFrame
        val yA = ByteArray(w * h); val uA = ByteArray(w * h / 4); val vA = ByteArray(w * h / 4)
        val tg = target(f)
        val dx0 = 200f - (f * 0.8f) % 150f
        val dpl = distractorP(f)
        for (j in 0 until h) for (i in 0 until w) {
            // fundo (campo) com textura que se move com a câmera
            val bx = (i + pan).toInt()
            var lum = 90f + 25f * noise(bx / 6, j / 6, if (isAfterCut) 99 else 7) + (if ((bx / 40) % 2 == 0) 8f else 0f)
            var r = 40f; var g = 120f + 20f * noise(bx / 9, j / 9, 3); var b = 50f
            if (isAfterCut) { r = 90f; g = 90f; b = 140f; lum = 110f + 30f * noise(bx / 5, j / 5, 55) }
            var rr = r; var gg = g; var bb = b
            fun person(p: P, jersey: IntArray, seed: Int): Boolean {
                val lx = i - (p.x - p.pw / 2); val ly = j - (p.y - p.ph / 2)
                if (lx < 0 || ly < 0 || lx >= p.pw || ly >= p.ph) return false
                val fy = ly / p.ph
                val col = when { fy < 0.18f -> intArrayOf(220, 180, 150); fy < 0.55f -> jersey; fy < 0.7f -> intArrayOf(30, 30, 30); else -> intArrayOf(235, 235, 235) }
                val stripe = if (fy in 0.18f..0.55f && ((lx / 3).toInt() % 2 == 0)) 0.75f else 1f
                val tex = 0.8f + 0.4f * noise(lx.toInt() / 2, ly.toInt() / 2, seed)
                rr = col[0] * stripe * tex; gg = col[1] * stripe * tex; bb = col[2] * stripe * tex
                return true
            }
            if (distractor) person(dpl, distractorJersey, 11)
            if (absent == null || f !in absent) person(tg, intArrayOf(230, 30, 30), 5)
            if (occluderRange != null && f in occluderRange) {
                val ox = tg.x - 40f; if (i >= ox && i < ox + 80f && j > 20) { rr = 70f; gg = 70f; bb = 75f }
            }
            val yy = 0.299f * rr + 0.587f * gg + 0.114f * bb
            val bbase = if (rr == r && gg == g && bb == b) lum else yy
            yA[j * w + i] = bbase.coerceIn(0f, 255f).toInt().toByte()
            if (i % 2 == 0 && j % 2 == 0) {
                val ci = (j / 2) * (w / 2) + i / 2
                uA[ci] = (128f + (-0.169f * rr - 0.331f * gg + 0.5f * bb)).coerceIn(0f, 255f).toInt().toByte()
                vA[ci] = (128f + (0.5f * rr - 0.419f * gg - 0.081f * bb)).coerceIn(0f, 255f).toInt().toByte()
            }
        }
        return AFrame(f * 1_000_000L / fps, w, h, yA, uA, vA)
    }

    override fun frames(startUs: Long, endUs: Long, block: (AFrame) -> Boolean) {
        for (f in 0 until frames) {
            val pts = f * 1_000_000L / fps
            if (pts < startUs) continue
            if (pts > endUs) break
            if (!block(render(f))) break
        }
    }

    @Suppress("unused") fun absd(a: Float, b: Float) = abs(a - b)
}
