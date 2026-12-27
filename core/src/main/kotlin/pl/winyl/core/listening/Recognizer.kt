package pl.winyl.core.listening

import pl.winyl.core.audio.Candidate
import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SilenceDetector

// W pomiarach syntetycznych próbka 10 s wystarcza w ok. 9 miejscach na 10, a 15 s prawie wszędzie. Jedna próba
// zajmuje na telefonie do ok. 1 s, więc następne są dopiero wtedy, gdy przybędzie dźwięku.
internal const val FIRST_TRY_MS = 10_000L
private const val TRY_EVERY_MS = 5_000L
internal const val SAMPLE_SECONDS = 15
private const val GIVE_UP_MS = 45_000L

// Płyta słyszana tam, gdzie się jej spodziewamy, wychodzi z 4 s w ok. 8 próbach na 10, a z 6 s w ponad 9 na 10.
private const val FIRST_QUICK_TRY_MS = 4_000L
private const val QUICK_TRY_EVERY_MS = 2_000L

/**
 * Przypadkowe miejsce dostaje z 4-8 s dźwięku zwykle 2-4 głosy, czasem 7. Tyle wystarcza tylko tam, gdzie płyta miała
 * być: szansa, że przypadek trafi akurat w te kilka sekund długiej strony, jest poniżej 1%.
 */
private const val MIN_EXPECTED_SCORE = 5

/** Dłuższa cisza to podniesiona igła albo koniec strony, a nie przerwa między utworami. */
internal const val LONG_SILENCE_MS = 10_000L

/**
 * Rozpoznaje stronę z [index] i miejsce na niej z kolejnych porcji dźwięku 11025 Hz. Pamięta tylko ostatnie 15 s.
 * Po wyniku końcowym nic więcej nie wołać.
 *
 * [isExpected] (strona, miejsce) mówi, czy igła może tam teraz być. Gdy jest podane, próby zaczynają się już po 4 s,
 * a w spodziewanym miejscu wystarcza słabsze dopasowanie.
 */
class Recognizer(
    private val index: FingerprintIndex,
    private val isExpected: ((sideId: Long, positionMs: Long) -> Boolean)? = null,
) {
    private val detector = SilenceDetector()
    private val recent = RecentSound(SAMPLE_SECONDS)
    private var samplesHeard = 0L
    private var lastMusicMs = 0L
    private var nextTryMs = FIRST_TRY_MS
    private var nextQuickTryMs = FIRST_QUICK_TRY_MS

    /** Strona rozpoznana bez pewnego miejsca. */
    private var likelySideId: Long? = null

    private val elapsedMs get() = samplesHeard * 1000 / SAMPLE_RATE

    fun add(samples: FloatArray): Recognition {
        recent.add(samples)
        detector.add(samples)
        samplesHeard += samples.size
        // Detektor potrzebuje 6 s, żeby odróżnić muzykę od stuku igły, a tu o muzyce rozstrzyga samo dopasowanie.
        if (isExpected != null && elapsedMs in nextQuickTryMs until FIRST_TRY_MS) {
            nextQuickTryMs = elapsedMs + QUICK_TRY_EVERY_MS
            tryMatch()?.let { return it }
        }
        val musicMs = musicMs()
        if (musicMs < MIN_MUSIC_MS) {
            nextTryMs = FIRST_TRY_MS
            likelySideId = null
            return if (elapsedMs - lastMusicMs >= NO_MUSIC_MS) Recognition.NothingHeard else Recognition.Waiting
        }
        lastMusicMs = elapsedMs
        if (musicMs < nextTryMs) return Recognition.Listening

        nextTryMs = (musicMs / TRY_EVERY_MS + 1) * TRY_EVERY_MS
        tryMatch()?.let { return it }
        if (musicMs < GIVE_UP_MS) return Recognition.Listening
        return likelySideId?.let(Recognition::SideOnly) ?: Recognition.Unknown
    }

    private fun tryMatch(): Recognition.Found? {
        val sample = recent.copy()
        val candidates = index.candidates(sample)
        val match = index.decide(candidates, sample.size)
        if (match != null) {
            if (match.alternativePositionMs == null) {
                return Recognition.Found(match.sideId, match.positionMs, match.speedRatio)
            }
            likelySideId = match.sideId
        }
        return isExpected?.let { candidates.findPlace(sample.size, it) }
    }

    /** Ile muzyki było od ostatniej długiej ciszy, bez krótkich przerw. */
    private fun musicMs(): Long {
        val gaps = detector.gaps
        val last = gaps.indexOfLast { it.endMs - it.startMs >= LONG_SILENCE_MS }
        val sinceMs = if (last < 0) 0 else gaps[last].endMs
        return elapsedMs - sinceMs - gaps.drop(last + 1).sumOf { it.endMs - it.startMs }
    }
}

/** Pierwsze spodziewane miejsce, w którym słychać którąś ze stron, choćby słabo. */
internal fun List<Candidate>.findPlace(
    sampleSize: Int,
    isExpected: (sideId: Long, positionMs: Long) -> Boolean,
): Recognition.Found? {
    for (side in sortedByDescending { it.score }) {
        val heardMs = (sampleSize * 1000.0 / SAMPLE_RATE * side.speed).toLong()
        for ((startMs, score) in listOf(side.startMs to side.score, side.otherStartMs to side.otherScore)) {
            if (score >= MIN_EXPECTED_SCORE && isExpected(side.sideId, startMs + heardMs)) {
                return Recognition.Found(side.sideId, startMs + heardMs, side.speed)
            }
        }
    }
    return null
}

/** Ostatnie [seconds] sekund dźwięku. */
internal class RecentSound(seconds: Int) {
    private val samples = FloatArray(seconds * SAMPLE_RATE)
    private var count = 0

    val isFull get() = count == samples.size

    fun add(new: FloatArray) {
        val kept = minOf(new.size, samples.size)
        samples.copyInto(samples, 0, kept)
        new.copyInto(samples, samples.size - kept, new.size - kept)
        count = minOf(count + kept, samples.size)
    }

    fun clear() {
        count = 0
    }

    fun copy(): FloatArray = samples.copyOfRange(samples.size - count, samples.size)
}
