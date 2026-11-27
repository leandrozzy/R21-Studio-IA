package br.r21.studio.tracking

import br.r21.studio.domain.NBox
import org.junit.Assert.*
import org.junit.Test

class MultiTrackerTest {
    private fun det(cx: Float, cy: Float, s: Float = 0.8f) = Detection(NBox.fromCenter(cx, cy, 0.06f, 0.18f), s)

    @Test fun keepsEachPlayersIdAndCreatesNewIdsForNewPlayers() {
        val mt = MultiTracker(); val ids = HashMap<Int, MutableSet<Int>>()
        for (f in 0 until 40) {
            val d = arrayListOf(det(0.2f + f * 0.005f, 0.5f), det(0.8f - f * 0.005f, 0.5f))
            if (f >= 20) d.add(det(0.5f, 0.3f))
            val ms = mt.update(d, 1000, 1000, 0f, 0f)
            for (m in ms) ids.getOrPut(d.indexOf(m.det)) { HashSet() }.add(m.track.id)
        }
        assertEquals(1, ids[0]!!.size); assertEquals(1, ids[1]!!.size); assertEquals(1, ids[2]!!.size)
        assertEquals(3, (ids[0]!! + ids[1]!! + ids[2]!!).size)
    }

    @Test fun cameraShiftIsCompensatedSoIdsSurviveFastPans() {
        val mt = MultiTracker(); val seen = HashSet<Int>()
        for (f in 0 until 30) { // a câmera gira rápido: o conteúdo anda 0,04 do quadro por quadro; o jogador fica parado no mundo
            val ms = mt.update(listOf(det(0.9f - f * 0.03f, 0.5f)), 1000, 1000, -30f, 0f)
            seen.add(ms.first().track.id)
        }
        assertEquals(1, seen.size)
    }

    @Test fun lowConfidenceDetectionsKeepAnExistingTrackAlive() {
        val mt = MultiTracker()
        for (f in 0 until 5) mt.update(listOf(det(0.5f, 0.5f, 0.9f)), 1000, 1000, 0f, 0f)
        val id = mt.tracks.first().id
        val ms = mt.update(listOf(det(0.5f, 0.5f, 0.3f)), 1000, 1000, 0f, 0f)   // oclusão parcial: só detecção fraca (2ª etapa do ByteTrack)
        assertEquals(id, ms.first().track.id)
    }
}
