package pl.winyl.core.audio

/**
 * Rozpoznana strona. [positionMs] to miejsce igły na końcu próbki, w czasie nauczonego nagrania.
 * [speedRatio] mówi, ile ms nauczonego nagrania mija teraz w 1 ms, a [score] i [otherSideScore] to liczby zgodnych
 * par szczytów dla tej strony i dla najlepszej innej. [alternativePositionMs] jest ustawione, gdy próbka prawie tak
 * samo pasuje do innego miejsca tej strony (np. identyczny refren), więc pozycja jest niepewna, choć strona nie.
 */
data class Match(
    val sideId: Long,
    val positionMs: Long,
    val speedRatio: Float,
    val score: Int,
    val otherSideScore: Int,
    val alternativePositionMs: Long?,
)

internal class Candidate(val sideId: Long, val score: Int, val speed: Float, val startMs: Long, val otherScore: Int, val otherStartMs: Long)

/** Nauczone strony w pamięci. Nie jest bezpieczny wątkowo. */
class FingerprintIndex {
    private val sides = LinkedHashMap<Long, Fingerprint>()
    private var votes = IntArray(0)

    fun put(sideId: Long, fingerprint: Fingerprint) {
        sides[sideId] = fingerprint
    }

    fun remove(sideId: Long) {
        sides.remove(sideId)
    }

    /** Rozpoznaje 10-15 s dźwięku 11025 Hz. Zwraca null, gdy wynik nie jest pewny. */
    fun match(sample: FloatArray): Match? {
        require(sample.size <= MAX_SAMPLE_SECONDS * SAMPLE_RATE)
        return decide(candidates(sample), sample.size)
    }

    internal fun decide(candidates: List<Candidate>, sampleSize: Int): Match? {
        val ranked = candidates.sortedByDescending { it.score }
        val best = ranked.firstOrNull() ?: return null
        val otherSide = ranked.getOrNull(1)?.score ?: 0
        if (best.score < MIN_SCORE || best.score < otherSide * MIN_ADVANTAGE) return null
        val heardMs = (sampleSize * 1000.0 / SAMPLE_RATE * best.speed).toLong()
        val ambiguous = best.otherScore * MIN_ADVANTAGE > best.score
        return Match(
            best.sideId, best.startMs + heardMs, best.speed, best.score, otherSide,
            if (ambiguous) best.otherStartMs + heardMs else null,
        )
    }

    internal fun candidates(sample: FloatArray): List<Candidate> {
        val finder = PeakFinder()
        finder.add(sample, sample.size)
        val query = queryLandmarks(finder.peaks)
        return sides.filterValues { it.frames.isNotEmpty() }.map { (id, side) -> bestIn(id, side, query) }
    }

    /** Hashe próbki dla każdej próbowanej prędkości: hash (32 bity), numer prędkości (8), ramka (24). */
    private fun queryLandmarks(peaks: List<Peak>): LongArray {
        val packed = LongArray(peaks.size * QUERY_FAN_OUT * (2 * TIME_PROBE + 1) * SPEEDS)
        var n = 0
        for (s in 0 until SPEEDS) {
            forEachLandmark(peaks, speedAt(s), QUERY_FAN_OUT, TIME_PROBE) { hash, frame ->
                packed[n++] = hash.toLong() shl 32 or (s.toLong() shl 24) or frame.toLong()
            }
        }
        return packed.copyOf(n).also { it.sort() }
    }

    /** Głosuje na (prędkość, przesunięcie). Obie listy są posortowane po hashu, więc wystarczy jedno przejście. */
    private fun bestIn(id: Long, side: Fingerprint, query: LongArray): Candidate {
        val cells = (side.frames.max() + PAD_FRAMES) / CELL + 2
        val used = cells * SPEEDS
        if (votes.size < used) votes = IntArray(used) else votes.fill(0, 0, used)
        var q = 0
        var d = 0
        while (q < query.size && d < side.hashes.size) {
            val hash = (query[q] ushr 32).toInt()
            val stored = side.hashes[d]
            if (hash < stored) {
                q++
            } else if (hash > stored) {
                d++
            } else {
                val low = query[q++].toInt()
                val shift = PAD_FRAMES - (low and 0xFFFFFF)
                var same = d
                while (same < side.hashes.size && side.hashes[same] == hash) {
                    votes[(low ushr 24) * cells + (side.frames[same++] + shift) / CELL]++
                }
            }
        }
        val best = strongestCell(cells, 0 until 0)
        val nearby = CELLS_APART.let { best % cells - it..best % cells + it }
        val other = strongestCell(cells, nearby)
        return Candidate(id, scoreAt(best), speedAt(best / cells), startMs(best % cells), scoreAt(other), startMs(other % cells))
    }

    private fun strongestCell(cells: Int, excluded: IntRange): Int {
        var best = 0
        for (s in 0 until SPEEDS) for (c in 0 until cells - 1) {
            val at = s * cells + c
            if (votes[at] + votes[at + 1] > scoreAt(best) && c !in excluded) best = at
        }
        return best
    }

    // Przesunięcie rzadko trafia w środek komórki, więc liczą się dwie sąsiednie.
    private fun scoreAt(cell: Int) = votes[cell] + votes[cell + 1]

    private fun startMs(cell: Int): Long = Fingerprint.frameToMs((cell + 1) * CELL - PAD_FRAMES)

    private fun speedAt(index: Int) = 1f + (index - SPEEDS / 2) * SPEED_STEP
}

private const val MAX_SAMPLE_SECONDS = 60

/** Zapas na przesunięcia ujemne, gdy próbka zaczyna się przed nauczonym nagraniem. */
private const val PAD_FRAMES = 1400
private const val CELL = 2
private const val CELLS_APART = 32

// Prędkości od -2,7% do +2,7%. Krok 0,3% to przy 4,5 kHz mniej niż jeden kubełek częstotliwości hasha.
private const val SPEED_STEP = 0.003f
private const val SPEEDS = 19
private const val QUERY_FAN_OUT = 12
private const val TIME_PROBE = 1

// Pomiar syntetyczny (40 stron po 25 min, szum 10 dB, trzaski, prędkość do 2%): obce strony dostają najwyżej 11 głosów,
// a dobre 16 lub więcej w 90% próbek 10 s i 99% próbek 15 s. Na prawdziwych płytach próg trzeba zmierzyć ponownie.
private const val MIN_SCORE = 16

// Dobra strona ma przewagę co najmniej 2,8 w 90% próbek 10 s i 2,7 w 99% próbek 15 s. Obca miewa do 2,0, ale odcina ją MIN_SCORE.
private const val MIN_ADVANTAGE = 1.6f
