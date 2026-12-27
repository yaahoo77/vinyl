package pl.winyl.core.audio

import kotlin.math.max
import kotlin.math.min

/**
 * Czasy startu utworów (ms od początku nauki) z długości utworów na Spotify i przerw z [SilenceDetector.gaps].
 *
 * Szuka takiego przypisania przerw do granic, które najlepiej zgadza się z długościami utworów przy jednej wspólnej
 * prędkości strony. Przerwa w środku utworu zostaje bez granicy, a granica bez przerwy jest wyliczana z długości.
 * Gdy nauka zaczęła się w środku utworu, jego start jest ujemny.
 */
fun trackStarts(durationsMs: List<Long>, gaps: List<Gap>): List<Long> {
    require(durationsMs.isNotEmpty() && durationsMs.all { it > 0 })
    val expected = durationsMs.runningFold(0L) { sum, d -> sum + d }.map { it / 1000.0 }
    val startsWithMusic = gaps.isEmpty() || gaps.first().startMs > MUSIC_FROM_ZERO_MS
    val candidates = if (startsWithMusic) listOf(Gap(0, 0)) + gaps else gaps

    val best = (-SPEED_RANGE..SPEED_RANGE)
        .map { alignAt(1 + it * STRETCH_STEP, expected, candidates, startsWithMusic) }
        .minBy { it.cost }
    return placeStarts(best, expected).map { (it * 1000).toLong() }
}

/** Granica nr [boundary] (ostatnia to koniec muzyki) przypisana do chwili [time] w sekundach nauki. */
private class Anchor(val boundary: Int, val gap: Int, val time: Double, val cost: Double, val previous: Anchor?)

private class Alignment(val stretch: Double, val cost: Double, val anchors: List<Anchor>)

private const val MUSIC_FROM_ZERO_MS = 1000L

// Długość strony może się różnić od Spotify o prędkość gramofonu i wersję wydania, razem do 4%.
private const val STRETCH_STEP = 0.002
private const val SPEED_RANGE = 20
private const val STRETCH_SPREAD = 0.015

// Pauzy między utworami na płycie i na Spotify różnią się zwykle o 1-3 s. Koniec muzyki zaciera wyciszenie.
private const val START_SPREAD = 2.0
private const val END_SPREAD = 5.0

// Brak przerwy kosztuje tyle, co przerwa odległa o ok. 2,5 odchylenia od miejsca wyliczonego z długości.
private const val MISSING_GAP_COST = 6.0
// Krótka cisza bywa w środku utworu, ale kilkunastosekundowa to już koniec strony, więc pominięcie jej kosztuje.
private const val FREE_GAP_SECONDS = 2.0
private const val MAX_UNUSED_GAP_COST = 8.0

// Igła opada zwykle w pierwszych sekundach nauki, a muzyka startuje kilka sekund później.
private const val LEAD_IN_SPREAD = 20.0
private const val MAX_LEAD_IN_COST = 8.0
private const val NO_LEAD_IN_COST = 3.0
// Igła opuszczona dalej niż na początku strony. Zgodność pozostałych przerw musi to wyraźnie potwierdzić.
private const val LATE_START_COST = 2.0
private const val MAX_LATE_START_COST = 8.0
// Nauka i tak wymaga wysłuchania 80% strony.
private const val MAX_LATE_PART = 0.25

private fun square(x: Double) = x * x

private fun alignAt(stretch: Double, expected: List<Double>, gaps: List<Gap>, startsWithMusic: Boolean): Alignment {
    val end = expected.lastIndex
    // Pierwsza jest cisza przed muzyką. Jeśli nauka zaczęła się w środku utworu, nie oznacza żadnej granicy.
    val musicFrom = gaps.first().endMs / 1000.0
    val unused = gaps.drop(1).runningFold(0.0) { sum, gap ->
        sum + ((gap.endMs - gap.startMs) / 1000.0 - FREE_GAP_SECONDS).coerceIn(0.0, MAX_UNUSED_GAP_COST)
    }.let { listOf(0.0) + it }
    val placed = ArrayList<Anchor>()
    for ((j, gap) in gaps.withIndex()) {
        val found = ArrayList<Anchor>()
        val artificial = startsWithMusic && j == 0
        for (k in if (artificial) 0..0 else 0..end) {
            val time = (if (k == end) gap.startMs else gap.endMs) / 1000.0
            val leadIn = time - stretch * expected[k]
            val leadInCost = if (artificial) NO_LEAD_IN_COST else min(MAX_LEAD_IN_COST, square(max(0.0, leadIn) / LEAD_IN_SPREAD))
            val missed = musicFrom - leadIn
            val lateCost = when {
                missed <= 0 -> 0.0
                missed > MAX_LATE_PART * expected[end] -> Double.POSITIVE_INFINITY
                else -> min(MAX_LATE_START_COST, LATE_START_COST + square(missed / START_SPREAD))
            }
            // Granic sprzed początku muzyki nie dało się usłyszeć, więc ich brak nic nie znaczy.
            val missing = (0 until k).count { leadIn + stretch * expected[it] >= musicFrom }
            var best = Anchor(k, j, time, leadInCost + lateCost + missing * MISSING_GAP_COST + unused[j], null)
            for (p in placed) {
                if (p.boundary >= k) continue
                val deviation = time - p.time - stretch * (expected[k] - expected[p.boundary])
                val cost = p.cost + square(deviation / if (k == end) END_SPREAD else START_SPREAD) +
                    (k - p.boundary - 1) * MISSING_GAP_COST + unused[j] - unused[p.gap + 1]
                if (cost < best.cost) best = Anchor(k, j, time, cost, p)
            }
            found += best
        }
        placed += found
    }
    fun total(last: Anchor) = last.cost + (end - last.boundary) * MISSING_GAP_COST + unused.last() - unused[last.gap + 1]
    val last = placed.minBy(::total)
    val anchors = generateSequence(last) { it.previous }.toList().reversed()
    return Alignment(stretch, total(last) + square((stretch - 1) / STRETCH_SPREAD), anchors)
}

private fun placeStarts(alignment: Alignment, expected: List<Double>): List<Double> = expected.dropLast(1).mapIndexed { k, at ->
    val before = alignment.anchors.lastOrNull { it.boundary <= k }
    val after = alignment.anchors.firstOrNull { it.boundary >= k }
    when {
        before == null -> after!!.time - alignment.stretch * (expected[after.boundary] - at)
        after == null -> before.time + alignment.stretch * (at - expected[before.boundary])
        before === after -> before.time
        else -> {
            val part = (at - expected[before.boundary]) / (expected[after.boundary] - expected[before.boundary])
            before.time + part * (after.time - before.time)
        }
    }
}
