package pl.winyl.core.session

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SidePlanTest {
    private fun plan(vararg minutes: Double) =
        SidePlan.propose(minutes.mapIndexed { index, length -> track("t$index", length) })

    private fun SidePlan.letters() = letters.joinToString("")

    @Test
    fun `LP dzieli sie na dwie strony o najblizszej dlugosci`() {
        // Kind of Blue: 24:45 + 21:00
        assertEquals("AAABB", plan(9.4, 9.8, 5.6, 11.6, 9.4).letters())
        // Wish You Were Here: 21:03 + 23:13
        assertEquals("AABBB", plan(13.5, 7.5, 5.1, 5.6, 12.5).letters())
    }

    @Test
    fun `album powyzej 50 minut dostaje dwie plyty`() {
        assertEquals("AABB", plan(12.5, 12.5, 12.5, 12.5).letters())
        assertEquals("ABCD", plan(12.6, 12.5, 12.5, 12.5).letters())
        assertEquals(4, plan(*DoubleArray(13) { 5.7 }).sides.size)
        assertEquals(6, plan(*DoubleArray(30) { 4.0 }).sides.size)
    }

    @Test
    fun `singiel i EP maja dwie krotkie strony`() {
        assertEquals("AB", plan(3.0, 4.0).letters())
        assertEquals("AABB", plan(4.0, 3.0, 3.0, 4.0).letters())
    }

    @Test
    fun `jeden utwor to jedna strona a pusty album nie ma stron`() {
        assertEquals("A", plan(60.0).letters())
        assertEquals(emptyList<Any>(), plan().sides)
    }

    @Test
    fun `stron nie jest wiecej niz utworow`() {
        assertEquals(2, plan(40.0, 40.0, 40.0).sides.size)
    }

    @Test
    fun `propozycja jest najlepsza sposrod wszystkich podzialow`() {
        val random = Random(1)
        repeat(200) {
            val tracks = List(random.nextInt(4, 10)) { track("t$it", random.nextDouble(1.0, 14.0)) }
            val plan = SidePlan.propose(tracks)
            assertEquals(tracks, plan.sides.flatMap { it.tracks })
            assertEquals(0, plan.sides.size % 2)

            fun spread(lengths: List<Long>) = lengths.sumOf { val d = it - lengths.average(); d * d }
            fun splits(rest: List<Long>, sides: Int): List<List<Long>> =
                if (sides == 1) listOf(listOf(rest.sum()))
                else (1..rest.size - sides + 1).flatMap { first ->
                    splits(rest.drop(first), sides - 1).map { listOf(rest.take(first).sum()) + it }
                }
            val best = splits(tracks.map { it.durationMs }, plan.sides.size).minOf(::spread)
            assertEquals(best, spread(plan.sides.map { it.durationMs }), 1e-3 * best + 1)
        }
    }

    @Test
    fun `przeniesiony utwor trafia na miejsce z kolejnosci albumu`() {
        val moved = plan(5.0, 5.0, 5.0, 5.0).assign(0, 'B')
        assertEquals("BABB", moved.letters())
        assertEquals(listOf("t0", "t2", "t3"), moved.sides[1].tracks.map { it.title })
    }

    @Test
    fun `nowa litera tworzy nastepna strone`() {
        val plan = plan(5.0, 5.0, 5.0, 5.0)
        assertEquals("AABC", plan.assign(3, 'C').letters())
        assertEquals("AABC", plan.assign(3, 'Z').letters())
    }

    @Test
    fun `oprozniona strona znika a litery sie dosuwaja`() {
        val plan = SidePlan(plan(5.0, 5.0, 5.0).tracks, listOf('A', 'B', 'C'))
        assertEquals("AAB", plan.assign(1, 'A').letters())
        assertEquals("AAB", plan.assign(0, 'B').letters())
    }

    @Test
    fun `po dowolnych poprawkach plan jest poprawny`() {
        val random = Random(2)
        repeat(200) {
            var plan = plan(*DoubleArray(random.nextInt(1, 12)) { 4.0 })
            repeat(30) {
                val track = random.nextInt(plan.tracks.size)
                plan = plan.assign(track, 'A' + random.nextInt(26))
                assertEquals(List(plan.sides.size) { 'A' + it }, plan.sides.map { it.letter })
                assertTrue(plan.sides.all { it.tracks.isNotEmpty() })
                assertEquals(plan.tracks.toSet(), plan.sides.flatMap { it.tracks }.toSet())
            }
        }
    }

    @Test
    fun `niepoprawny podzial jest odrzucany`() {
        val tracks = plan(5.0, 5.0).tracks
        assertThrows(IllegalArgumentException::class.java) { SidePlan(tracks, listOf('A', 'C')) }
        assertThrows(IllegalArgumentException::class.java) { SidePlan(tracks, listOf('A')) }
        assertThrows(IllegalArgumentException::class.java) { SidePlan.propose(tracks).assign(0, 'a') }
    }
}
