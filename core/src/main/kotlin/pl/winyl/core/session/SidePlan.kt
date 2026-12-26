package pl.winyl.core.session

import pl.winyl.core.Side
import pl.winyl.core.Track

/**
 * Podział utworów albumu na strony: `letters[i]` to litera strony utworu `tracks[i]`.
 *
 * Litery użytych stron są zawsze kolejne, od A. Gdy poprawka opróżni stronę albo wskaże literę
 * z przeskokiem, litery dosuwają się w dół (A, C -> A, B). Na stronie utwory zostają w kolejności z albumu.
 */
data class SidePlan(val tracks: List<Track>, val letters: List<Char>) {
    init {
        require(tracks.size == letters.size) { "Każdy utwór musi mieć literę strony" }
        require(letters == compact(letters)) { "Litery stron muszą być kolejne od A: $letters" }
    }

    val sides: List<Side>
        get() = letters.distinct().sorted().map { letter ->
            Side(letter, tracks.filterIndexed { index, _ -> letters[index] == letter })
        }

    fun assign(trackIndex: Int, letter: Char): SidePlan {
        require(trackIndex in tracks.indices) { "Nie ma utworu $trackIndex" }
        require(letter in 'A'..'Z') { "Niepoprawna litera strony: $letter" }
        return copy(letters = compact(letters.toMutableList().also { it[trackIndex] = letter }))
    }

    companion object {
        /** Na LP mieści się ok. 22-25 min na stronę, więc do 50 min starcza jedna płyta. */
        private const val TYPICAL_SIDE_MS = 25 * 60_000L
        private const val MAX_SIDES = 26

        fun propose(tracks: List<Track>): SidePlan {
            val durations = tracks.map { it.durationMs }
            return SidePlan(tracks, balancedLetters(durations, sideCount(durations)))
        }

        private fun sideCount(durations: List<Long>): Int {
            if (durations.size < 2) return durations.size
            val largestEven = minOf(MAX_SIDES, durations.size / 2 * 2)
            return (2..largestEven step 2).firstOrNull { durations.sum() <= it * TYPICAL_SIDE_MS } ?: largestEven
        }

        /**
         * Przy stałej sumie i liczbie stron najmniejsza suma kwadratów długości oznacza najmniejsze
         * odchylenia od średniej, a pozwala liczyć podział programowaniem dynamicznym.
         */
        private fun balancedLetters(durations: List<Long>, sideCount: Int): List<Char> {
            if (durations.isEmpty()) return emptyList()
            val offsets = durations.runningFold(0L, Long::plus)
            fun cost(from: Int, to: Int) = (offsets[to] - offsets[from]).toDouble().let { it * it }

            var best = List(durations.size + 1) { if (it == 0) 0.0 else Double.POSITIVE_INFINITY }
            val sideStarts = mutableListOf<List<Int>>()
            repeat(sideCount) { side ->
                val starts = List(durations.size + 1) { end ->
                    (end - 1 downTo side).minByOrNull { start -> best[start] + cost(start, end) } ?: 0
                }
                best = List(durations.size + 1) { end ->
                    if (end <= side) Double.POSITIVE_INFINITY else best[starts[end]] + cost(starts[end], end)
                }
                sideStarts += starts
            }

            val letters = MutableList(durations.size) { 'A' }
            var end = durations.size
            for (side in sideCount - 1 downTo 0) {
                val start = sideStarts[side][end]
                for (track in start until end) letters[track] = 'A' + side
                end = start
            }
            return letters
        }

        private fun compact(letters: List<Char>): List<Char> {
            val used = letters.distinct().sorted()
            return letters.map { 'A' + used.indexOf(it) }
        }
    }
}
