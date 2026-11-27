package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

data class Detection(val box: NBox, val score: Float)

/** Detector de pessoas. Implementação real: YOLOX-tiny (ONNX Runtime). Testes usam um detector "oráculo". */
interface PersonDetector {
    val name: String
    /** Procura pessoas no quadro inteiro (com mosaicos para pessoas pequenas). */
    fun detectFull(f: AFrame): List<Detection>
    /** Procura pessoas apenas dentro de uma região (caixa normalizada), com resolução efetiva maior. */
    fun detectRoi(f: AFrame, roi: NBox): List<Detection>
    /** Bolas ('sports ball', COCO 32) vistas na última chamada de detecção (evidência auxiliar de baixa confiança). */
    fun lastBalls(): List<Detection> = emptyList()
}

/**
 * Pré/pós-processamento do YOLOX (puro Kotlin, testável em JVM).
 * Entrada: BGR 0..255, CHW, letterbox preenchido com 114 alinhado ao canto superior esquerdo.
 * Saída bruta (N x 85): [cx, cy, w, h] relativos à grade, obj, 80 classes. Pessoa = classe 0.
 */
object YoloxCodec {
    class Letterbox(val scale: Float, val x0: Float, val y0: Float, val rw: Float, val rh: Float)

    /** Preenche out (3*size*size) com a região [rx0,ry0,rx1,ry1] (px do AFrame) redimensionada. */
    fun preprocess(f: AFrame, rx0: Float, ry0: Float, rx1: Float, ry1: Float, size: Int, out: FloatArray): Letterbox {
        val rw = rx1 - rx0; val rh = ry1 - ry0
        val scale = min(size / rw, size / rh)
        val nw = (rw * scale).toInt().coerceIn(1, size); val nh = (rh * scale).toInt().coerceIn(1, size)
        java.util.Arrays.fill(out, 114f)
        val plane = size * size
        val fw = f.w; val fh = f.h
        for (y in 0 until nh) {
            val sy = (ry0 + (y + 0.5f) / scale).toInt().coerceIn(0, fh - 1)
            for (x in 0 until nw) {
                val sx = (rx0 + (x + 0.5f) / scale).toInt().coerceIn(0, fw - 1)
                val yy = (f.y[sy * fw + sx].toInt() and 0xFF)
                val ci = (sy shr 1).coerceAtMost(f.ch - 1) * f.cw + (sx shr 1).coerceAtMost(f.cw - 1)
                val u = (f.u[ci].toInt() and 0xFF) - 128; val v = (f.v[ci].toInt() and 0xFF) - 128
                val r: Float; val g: Float; val b: Float
                if (f.limited709) { val yp = (yy - 16) * 1.164f; r = (yp + 1.793f * v).coerceIn(0f, 255f); g = (yp - 0.213f * u - 0.533f * v).coerceIn(0f, 255f); b = (yp + 2.112f * u).coerceIn(0f, 255f) }
                else { r = (yy + 1.402f * v).coerceIn(0f, 255f); g = (yy - 0.344f * u - 0.714f * v).coerceIn(0f, 255f); b = (yy + 1.772f * u).coerceIn(0f, 255f) }
                val o = y * size + x
                out[o] = b; out[plane + o] = g; out[2 * plane + o] = r // BGR
            }
        }
        return Letterbox(scale, rx0, ry0, rw, rh)
    }

    /** Decodifica uma classe qualquer (ex.: 32 = bola) com limiar próprio. */
    fun decodeClass(raw: FloatArray, size: Int, lb: Letterbox, cls: Int, minScore: Float): List<FloatArray> {
        val strides = intArrayOf(8, 16, 32)
        val cands = ArrayList<FloatArray>()
        var off = 0
        for (st in strides) {
            val n = size / st
            for (gy in 0 until n) for (gx in 0 until n) {
                val b = off * 85
                val sc = raw[b + 4] * raw[b + 5 + cls]
                if (sc >= minScore) {
                    val cx = (raw[b] + gx) * st; val cy = (raw[b + 1] + gy) * st
                    val w = exp(raw[b + 2]) * st; val h = exp(raw[b + 3]) * st
                    cands.add(floatArrayOf(lb.x0 + (cx - w / 2) / lb.scale, lb.y0 + (cy - h / 2) / lb.scale, lb.x0 + (cx + w / 2) / lb.scale, lb.y0 + (cy + h / 2) / lb.scale, sc))
                }
                off++
            }
        }
        return nms(cands, 0.45f)
    }

    /** Decodifica a saída bruta; retorna caixas em px do AFrame (x0,y0,x1,y1,score) já após NMS. */
    fun decode(raw: FloatArray, size: Int, lb: Letterbox, minScore: Float = 0.30f, nmsIou: Float = 0.45f): List<FloatArray> {
        val strides = intArrayOf(8, 16, 32)
        val cands = ArrayList<FloatArray>()
        var off = 0
        for (st in strides) {
            val n = size / st
            for (gy in 0 until n) for (gx in 0 until n) {
                val b = off * 85
                val obj = raw[b + 4]; val cls = raw[b + 5]
                val sc = obj * cls
                if (sc >= minScore) {
                    val cx = (raw[b] + gx) * st; val cy = (raw[b + 1] + gy) * st
                    val w = exp(raw[b + 2]) * st; val h = exp(raw[b + 3]) * st
                    // letterbox -> px do quadro
                    val x0 = lb.x0 + (cx - w / 2) / lb.scale; val y0 = lb.y0 + (cy - h / 2) / lb.scale
                    val x1 = lb.x0 + (cx + w / 2) / lb.scale; val y1 = lb.y0 + (cy + h / 2) / lb.scale
                    cands.add(floatArrayOf(x0, y0, x1, y1, sc))
                }
                off++
            }
        }
        return nms(cands, nmsIou)
    }

    fun nms(c: List<FloatArray>, thr: Float): List<FloatArray> {
        val s = c.sortedByDescending { it[4] }
        val out = ArrayList<FloatArray>()
        for (a in s) {
            var keep = true
            for (b in out) if (iou(a, b) > thr) { keep = false; break }
            if (keep) out.add(a)
        }
        return out
    }

    fun iou(a: FloatArray, b: FloatArray): Float {
        val iw = max(0f, min(a[2], b[2]) - max(a[0], b[0])); val ih = max(0f, min(a[3], b[3]) - max(a[1], b[1]))
        val inter = iw * ih
        val u = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
        return if (u <= 0f) 0f else inter / u
    }

    /** Mosaicos quadrados (lado = menor dimensão) com sobreposição para cobrir o quadro todo. */
    fun tiles(w: Int, h: Int): List<FloatArray> {
        val side = min(w, h).toFloat()
        val long = max(w, h).toFloat()
        val n = max(1, Math.ceil(((long - side) / (side * 0.9f)).toDouble()).toInt() + 1)
        val out = ArrayList<FloatArray>()
        for (i in 0 until n) {
            val pos = if (n == 1) 0f else (long - side) * i / (n - 1)
            out.add(if (w >= h) floatArrayOf(pos, 0f, pos + side, side) else floatArrayOf(0f, pos, side, pos + side))
        }
        return out
    }

    /** Região quadrada em torno de uma caixa normalizada (para busca local), limitada ao quadro. */
    fun roiSquare(f: AFrame, roi: NBox): FloatArray {
        val cx = roi.cx * f.w; val cy = roi.cy * f.h
        var side = max(roi.w * f.w, roi.h * f.h)
        side = side.coerceIn(min(f.w, f.h) * 0.35f, min(f.w, f.h).toFloat())
        var x0 = cx - side / 2; var y0 = cy - side / 2
        x0 = x0.coerceIn(0f, f.w - side); y0 = y0.coerceIn(0f, f.h - side)
        return floatArrayOf(x0, y0, x0 + side, y0 + side)
    }

    fun toDetections(boxes: List<FloatArray>, f: AFrame): List<Detection> = boxes.map {
        Detection(NBox((it[0] / f.w).coerceIn(0f, 1f), (it[1] / f.h).coerceIn(0f, 1f), (it[2] / f.w).coerceIn(0f, 1f), (it[3] / f.h).coerceIn(0f, 1f)), it[4])
    }.filter { it.box.w > 0.01f && it.box.h > 0.02f }
}
