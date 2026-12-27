package pl.winyl.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.winyl.core.session.SidePlan
import pl.winyl.data.Record
import pl.winyl.listening.Learning

class LearnModelTest {
    private val tracks = Mocks.album.tracks.take(4)
    private val album = Mocks.album.copy(tracks = tracks)
    private val plan = SidePlan(tracks, listOf('A', 'B', 'C', 'C'))

    private fun record(vararg learned: Char) =
        Record(album, plan, addedAtMs = 0, plays = emptyList(), learned = learned.associateWith { listOf(0L) })

    @Test
    fun `następna do nauki jest dalsza strona, a na końcu pominięta wcześniejsza`() {
        assertEquals('B', learnUi(record(), 'A', null)?.nextSide)
        assertEquals('C', learnUi(record('A', 'B'), 'A', null)?.nextSide)
        assertEquals('A', learnUi(record('B'), 'C', null)?.nextSide)
        assertNull(learnUi(record('A', 'B'), 'C', null)?.nextSide)
        assertNull(learnUi(record(), 'D', null))
    }

    @Test
    fun `ekran strony nie pokazuje nauki innej strony`() {
        val learning = Learning(album, plan.sides[0], LearnState.Learning(5_000, isSilent = false))
        assertEquals(learning.state, learnUi(record(), 'A', learning)?.state)
        assertEquals(LearnState.Ready, learnUi(record(), 'B', learning)?.state)
    }

    @Test
    fun `początek utworu nie może minąć sąsiednich`() {
        val items = boundariesUi("Płyta", plan.sides[2], listOf(4_000, 90_000)).tracks
        val firstMs = plan.sides[2].tracks[0].durationMs
        assertEquals(-firstMs..89_000L, items[0].minMs..items[0].maxMs)
        assertEquals(5_000L..150_000L, items[1].minMs..items[1].maxMs)
    }
}
