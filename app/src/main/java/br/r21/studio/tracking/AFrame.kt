package br.r21.studio.tracking

import br.r21.studio.domain.VideoInfo

/**
 * Quadro de análise reduzido, já "em pé". y: w*h; u,v: (w/2)*(h/2).
 */
class AFrame(val ptsUs: Long, val w: Int, val h: Int, val y: ByteArray, val u: ByteArray, val v: ByteArray, val limited709: Boolean = false) {
    val cw get() = w / 2
    val ch get() = h / 2
}

/** Fonte sequencial de quadros de análise (decodificador real no Android; sintética nos testes). */
interface FrameSource {
    val info: VideoInfo
    /** Intervalo entre quadros efetivamente entregues (com salto de quadros, stride * 1/fps). */
    val effectiveFrameUs: Long get() = info.frameUs
    /** Entrega quadros com PTS em [startUs, endUs] em ordem crescente. block retorna false para parar. */
    fun frames(startUs: Long, endUs: Long, block: (AFrame) -> Boolean)
}

/** Rastreador de quadro a quadro (inicializado pelo usuário). */
interface FrameTracker {
    val cutsUs: MutableList<Long>
    val balls: MutableList<br.r21.studio.auto.BallSample> get() = mutableListOf()
    val camera: MutableList<br.r21.studio.auto.CamSample> get() = mutableListOf()
    fun init(f: AFrame, box: br.r21.studio.domain.NBox): br.r21.studio.domain.TrackSample
    fun step(f: AFrame): br.r21.studio.domain.TrackSample
}
