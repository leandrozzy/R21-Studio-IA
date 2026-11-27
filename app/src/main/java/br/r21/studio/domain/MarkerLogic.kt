package br.r21.studio.domain

import kotlin.math.abs

/** Regras puras de exibição do indicador (testáveis em JVM). Retorna alfa e escala. */
object MarkerLogic {
    data class Level(val alpha: Float, val scale: Float)

    fun level(mode: MarkerMode, tRel: Float, eventsRel: List<Float>, conf: Float): Level {
        fun c(x: Float) = x.coerceIn(0f, 1f)
        return when (mode) {
            MarkerMode.OFF -> Level(0f, 1f)
            MarkerMode.CONTINUOUS -> Level(1f, 1f)
            MarkerMode.START_ONLY -> Level(c((3.4f - tRel) / 0.4f), 1f)
            MarkerMode.START_PLUS_DISCREET -> {
                val k = c((tRel - 2.6f) / 0.7f)
                Level(1f - 0.25f * k, 1f - 0.25f * k)
            }
            MarkerMode.INTERVALS -> {
                val ph = tRel % 6f
                Level(minOf(c(ph / 0.3f), c((2.2f - ph) / 0.3f)), 1f)
            }
            MarkerMode.EVENTS -> {
                val d = eventsRel.minOfOrNull { abs(tRel - it) } ?: 99f
                Level(c((1.8f - d) / 0.3f), 1f + 0.15f * c(1f - d))
            }
            MarkerMode.WHEN_CONFIDENT -> Level(c((conf - 0.6f) / 0.1f), 1f)
        }
    }
}
