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
