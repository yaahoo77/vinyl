package pl.winyl.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackBoundariesTest {
    private val durations = listOf(200_000L, 185_000L, 240_000L, 210_000L)

    private fun assertStarts(expected: List<Long>, actual: List<Long>, toleranceMs: Double) {
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) assertEquals("utwór ${i + 1}: $actual", expected[i].toDouble(), actual[i].toDouble(), toleranceMs)
    }

    /** Strona zaczyna się w 6 s, przerwy trwają 3 s, a czas płynie [stretch] razy wolniej niż na Spotify. */
    private fun side(stretch: Double): Pair<List<Long>, List<Gap>> {
        val starts = durations.runningFold(6_000L) { t, d -> t + (d * stretch).toLong() }
        val gaps = listOf(Gap(0, 6_000)) + starts.drop(1).dropLast(1).map { Gap(it - 3_000, it) } +
            Gap(starts.last() - 2_000, starts.last() + 20_000)
        return starts.dropLast(1) to gaps
    }

    @Test
    fun `przerwy wyznaczaja starty takze przy innej predkosci`() {
        for (stretch in listOf(0.98, 1.0, 1.02)) side(stretch).let { (starts, gaps) -> assertStarts(starts, trackStarts(durations, gaps), 0.0) }
    }

    @Test
    fun `cisza w srodku utworu nie jest granica`() {
        val (starts, gaps) = side(1.01)
        val extra = listOf(Gap(90_000, 92_000), Gap(300_000, 302_500), Gap(700_000, 702_000))
        assertStarts(starts, trackStarts(durations, (gaps + extra).sortedBy { it.startMs }), 0.0)
    }

    @Test
    fun `brakujace przerwy sa wyliczane z dlugosci`() {
        for (stretch in listOf(0.98, 1.02)) {
            val (starts, gaps) = side(stretch)
            assertStarts(starts, trackStarts(durations, gaps - gaps[2]), 3_000.0)
            assertStarts(starts, trackStarts(durations, listOf(gaps.first(), gaps.last())), 3_000.0)
        }
    }

    @Test
    fun `bez przerw zostaja same dlugosci`() {
        assertEquals(listOf(0L, 200_000L, 385_000L, 625_000L), trackStarts(durations, emptyList()))
    }
}
