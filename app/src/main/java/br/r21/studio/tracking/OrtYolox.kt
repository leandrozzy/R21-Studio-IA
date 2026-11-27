package br.r21.studio.tracking

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import br.r21.studio.domain.NBox
import java.nio.FloatBuffer

/** YOLOX-tiny (COCO, Apache-2.0) via ONNX Runtime Mobile — roda 100% no aparelho. Classe 0 = pessoa. */
class OrtYolox private constructor(private val env: OrtEnvironment, private val session: OrtSession) : PersonDetector {
    override val name = "YOLOX-tiny (ONNX Runtime)"
    private val size = 416
    private val input = FloatArray(3 * size * size)
    private val inputName = session.inputNames.first()
    private val balls = ArrayList<FloatArray>()
    private var frameRef: AFrame? = null
    override fun lastBalls(): List<Detection> = frameRef?.let { f -> YoloxCodec.toDetections(balls, f).filter { it.box.w < 0.12f } } ?: emptyList()

    private fun infer(f: AFrame, r: FloatArray): List<FloatArray> {
        val lb = YoloxCodec.preprocess(f, r[0], r[1], r[2], r[3], size, input)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong())).use { t ->
            session.run(mapOf(inputName to t)).use { res ->
                val fb = (res[0] as OnnxTensor).floatBuffer
                val raw = FloatArray(fb.remaining()); fb.get(raw)
                balls.addAll(YoloxCodec.decodeClass(raw, size, lb, 32, 0.25f))
                return YoloxCodec.decode(raw, size, lb)
            }
        }
    }

    @Synchronized override fun detectFull(f: AFrame): List<Detection> {
        balls.clear(); frameRef = f
        val all = ArrayList<FloatArray>()
        all.addAll(infer(f, floatArrayOf(0f, 0f, f.w.toFloat(), f.h.toFloat())))
        for (t in YoloxCodec.tiles(f.w, f.h)) all.addAll(infer(f, t))
        return YoloxCodec.toDetections(YoloxCodec.nms(all, 0.5f), f)
    }

    @Synchronized override fun detectRoi(f: AFrame, roi: NBox): List<Detection> {
        balls.clear(); frameRef = f
        return YoloxCodec.toDetections(infer(f, YoloxCodec.roiSquare(f, roi)), f)
    }

    companion object {
        fun create(ctx: Context): OrtYolox? = try {
            val bytes = ctx.assets.open("models/yolox_tiny.onnx").use { it.readBytes() }
            val env = OrtEnvironment.getEnvironment()
            fun opts(xnn: Boolean) = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                if (xnn) addXnnpack(mapOf("intra_op_num_threads" to "4"))   // aceleração CPU (ARM NEON); cai para CPU padrão se indisponível
            }
            val session = try { env.createSession(bytes, opts(true)) } catch (e: Throwable) { env.createSession(bytes, opts(false)) }
            OrtYolox(env, session)
        } catch (e: Throwable) { null }
    }
}

object Detectors {
    @Volatile private var inst: PersonDetector? = null
    @Volatile private var tried = false
    @Synchronized fun get(ctx: Context): PersonDetector? {
        if (!tried) { inst = OrtYolox.create(ctx.applicationContext); tried = true }
        return inst
    }
}

object FrameConvert {
    /** Bitmap (já em pé) -> AFrame YUV 4:2:0 reduzido a longSide px. */
    fun fromBitmap(src: Bitmap, ptsUs: Long, longSide: Int = 640): AFrame {
        val sc = minOf(1f, longSide.toFloat() / maxOf(src.width, src.height))
        val w = maxOf(16, (src.width * sc).toInt() / 2 * 2); val h = maxOf(16, (src.height * sc).toInt() / 2 * 2)
        val b = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val y = ByteArray(w * h); val cw = w / 2; val ch = h / 2
        val u = ByteArray(cw * ch); val v = ByteArray(cw * ch)
        for (j in 0 until h) for (i in 0 until w) {
            val c = px[j * w + i]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
            y[j * w + i] = (0.299f * r + 0.587f * g + 0.114f * bl).toInt().coerceIn(0, 255).toByte()
            if (i % 2 == 0 && j % 2 == 0) {
                val ci = (j / 2) * cw + i / 2
                u[ci] = (128f - 0.169f * r - 0.331f * g + 0.5f * bl).toInt().coerceIn(0, 255).toByte()
                v[ci] = (128f + 0.5f * r - 0.419f * g - 0.081f * bl).toInt().coerceIn(0, 255).toByte()
            }
        }
        if (b !== src) b.recycle()
        return AFrame(ptsUs, w, h, y, u, v)
    }
}

/** OSNet (MIT) via ONNX Runtime: embedding de 512 dimensões da aparência do CORPO (não do rosto), normalizado. */
class OrtOsnet private constructor(private val env: OrtEnvironment, private val session: OrtSession) : Embedder {
    private val buf = FloatArray(3 * 256 * 128)
    @Synchronized override fun embed(f: AFrame, boxPx: FloatArray): FloatArray? = try {
        val l = boxPx[0]; val t = boxPx[1]; val w = boxPx[2] - boxPx[0]; val h = boxPx[3] - boxPx[1]
        if (w < 4f || h < 8f) null else {
            val plane = 256 * 128
            for (y in 0 until 256) for (x in 0 until 128) {
                val px = (l + (x + 0.5f) * w / 128f).toInt().coerceIn(0, f.w - 1); val py = (t + (y + 0.5f) * h / 256f).toInt().coerceIn(0, f.h - 1)
                val yy = f.y[py * f.w + px].toInt() and 0xFF
                val ci = (py shr 1).coerceAtMost(f.ch - 1) * f.cw + (px shr 1).coerceAtMost(f.cw - 1)
                val u = (f.u[ci].toInt() and 0xFF) - 128; val v = (f.v[ci].toInt() and 0xFF) - 128
                val r: Float; val g: Float; val b: Float
                if (f.limited709) { val yp = (yy - 16) * 1.164f; r = yp + 1.793f * v; g = yp - 0.213f * u - 0.533f * v; b = yp + 2.112f * u } else { r = yy + 1.402f * v; g = yy - 0.344f * u - 0.714f * v; b = yy + 1.772f * u }
                val o = y * 128 + x
                buf[o] = (r / 255f).coerceIn(0f, 1f); buf[plane + o] = (g / 255f).coerceIn(0f, 1f); buf[2 * plane + o] = (b / 255f).coerceIn(0f, 1f)
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(buf), longArrayOf(1, 3, 256, 128)).use { tn ->
                session.run(mapOf(session.inputNames.first() to tn)).use { res ->
                    val fb = (res[0] as OnnxTensor).floatBuffer; val e = FloatArray(fb.remaining()); fb.get(e)
                    var n = 0f; for (v in e) n += v * v; n = kotlin.math.sqrt(n).coerceAtLeast(1e-6f); for (i in e.indices) e[i] /= n
                    e
                }
            }
        }
    } catch (_: Throwable) { null }

    companion object {
        fun create(ctx: Context): OrtOsnet? = try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2); setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT) }
            OrtOsnet(env, env.createSession(ctx.assets.open("models/osnet.onnx").use { it.readBytes() }, opts))
        } catch (e: Throwable) { null }
    }
}

object Embedders {
    @Volatile private var inst: Embedder? = null
    @Volatile private var tried = false
    @Synchronized fun get(ctx: Context): Embedder? { if (!tried) { inst = OrtOsnet.create(ctx.applicationContext); tried = true }; return inst }
}

/** Galeria personalizada: embeddings do atleta aprendidos dos cortes que o USUÁRIO confirmou (só no aparelho; apagável). */
object AthleteGallery {
    private fun file(ctx: Context) = java.io.File(ctx.filesDir, "gallery/athlete.f32")
    fun load(ctx: Context): List<FloatArray> = try {
        val b = java.nio.ByteBuffer.wrap(file(ctx).readBytes()); val n = b.remaining() / (512 * 4)
        List(n) { FloatArray(512) { b.float } }
    } catch (_: Exception) { emptyList() }
    fun addAll(ctx: Context, items: List<FloatArray>, max: Int = 160) {
        if (items.isEmpty()) return
        val cur = ArrayList(load(ctx))
        for (e in items) if (e.size == 512 && cur.none { c -> var d = 0f; for (i in 0 until 512) d += c[i] * e[i]; d > 0.97f }) cur.add(e)
        while (cur.size > max) cur.removeAt(0)
        val f = file(ctx); f.parentFile?.mkdirs()
        val bb = java.nio.ByteBuffer.allocate(cur.size * 512 * 4); cur.forEach { v -> v.forEach { bb.putFloat(it) } }
        f.writeBytes(bb.array())
    }
    fun clear(ctx: Context) { file(ctx).delete() }
    fun size(ctx: Context) = load(ctx).size
}
