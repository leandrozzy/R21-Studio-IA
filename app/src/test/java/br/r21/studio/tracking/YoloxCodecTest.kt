package br.r21.studio.tracking

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class YoloxCodecTest {
    @Test fun preprocessLetterboxMapsPixelsAndPads() {
        val w = 64; val h = 32
        val f = AFrame(0, w, h, ByteArray(w * h) { 200.toByte() }, ByteArray(w * h / 4) { 128.toByte() }, ByteArray(w * h / 4) { 128.toByte() })
        val out = FloatArray(3 * 416 * 416)
        val lb = YoloxCodec.preprocess(f, 0f, 0f, w.toFloat(), h.toFloat(), 416, out)
        assertEquals(6.5f, lb.scale, 1e-3f)
        assertEquals(200f, out[10 * 416 + 10], 1.5f)           // dentro da imagem (cinza 200 => B=G=R=200)
        assertEquals(114f, out[300 * 416 + 10], 1e-3f)         // preenchimento abaixo (h*escala=208)
    }

    @Test fun tilesCoverPortraitAndLandscapeFrames() {
        val p = YoloxCodec.tiles(360, 640); assertTrue(p.size >= 2); assertEquals(0f, p.first()[1], 0f); assertEquals(640f, p.last()[3], 0.5f)
        val l = YoloxCodec.tiles(640, 360); assertTrue(l.size >= 2); assertEquals(640f, l.last()[2], 0.5f)
    }

    @Test fun decodesRealModelOutputLikeReference() {
        // Fixture local opcional: saída bruta do YOLOX-tiny para uma captura real (não versionada).
        val f = File("/tmp/yx/raw.bin"); assumeTrue(f.exists())
        val bb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); val raw = FloatArray(bb.remaining()); bb.get(raw)
        val r = 416f / 1919f
        val boxes = YoloxCodec.decode(raw, 416, YoloxCodec.Letterbox(r, 0f, 0f, 1080f, 1919f))
        println("boxes=" + boxes.map { it.map { v -> v.toInt() } })
        // referência do Python: (415,670,607,1100), (280,764,364,990), (545,821,630,1020)
        fun has(x0: Int, y0: Int, x1: Int, y1: Int) = boxes.any { kotlin.math.abs(it[0] - x0) < 25 && kotlin.math.abs(it[1] - y0) < 25 && kotlin.math.abs(it[2] - x1) < 25 && kotlin.math.abs(it[3] - y1) < 25 }
        assertTrue(has(415, 670, 607, 1100)); assertTrue(has(280, 764, 364, 990)); assertTrue(has(545, 821, 630, 1020))
    }
}
