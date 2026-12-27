package pl.winyl.core.listening

import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SilenceDetector

// W pomiarach syntetycznych próbka 10 s wystarcza w ok. 9 miejscach na 10, a 15 s prawie wszędzie. Jedna próba
// zajmuje na telefonie do ok. 1 s, więc następne są dopiero wtedy, gdy przybędzie dźwięku.
private const val FIRST_TRY_MS = 10_000L
private const val TRY_EVERY_MS = 5_000L
private const val SAMPLE_SECONDS = 15
private const val GIVE_UP_MS = 45_000L

/** Dłuższa cisza to podniesiona igła albo koniec strony, a nie przerwa między utworami. */
private const val LONG_SILENCE_MS = 10_000L

/**
 * Rozpoznaje stronę z [index] i miejsce na niej z kolejnych porcji dźwięku 11025 Hz. Pamięta tylko ostatnie 15 s.
 * Po wyniku końcowym nic więcej nie wołać.
 */
class Recognizer(private val index: FingerprintIndex) {
    private val detector = SilenceDetector()
    private val recent = FloatArray(SAMPLE_SECONDS * SAMPLE_RATE)
    private var samplesHeard = 0L
    private var lastMusicMs = 0L
    private var nextTryMs = FIRST_TRY_MS

    /** Strona rozpoznana bez pewnego miejsca. */
    private var likelySideId: Long? = null

    private val elapsedMs get() = samplesHeard * 1000 / SAMPLE_RATE

    fun add(samples: FloatArray): Recognition {
        remember(samples)
        detector.add(samples)
        val musicMs = musicMs()
        if (musicMs < MIN_MUSIC_MS) {
            nextTryMs = FIRST_TRY_MS
            likelySideId = null
            return if (elapsedMs - lastMusicMs >= NO_MUSIC_MS) Recognition.NothingHeard else Recognition.Waiting
        }
        lastMusicMs = elapsedMs
        if (musicMs < nextTryMs) return Recognition.Listening

        nextTryMs = (musicMs / TRY_EVERY_MS + 1) * TRY_EVERY_MS
        val count = minOf(samplesHeard, recent.size.toLong()).toInt()
        val match = index.match(recent.copyOfRange(recent.size - count, recent.size))
        if (match != null) {
            if (match.alternativePositionMs == null) return Recognition.Found(match.sideId, match.positionMs)
            likelySideId = match.sideId
        }
        if (musicMs < GIVE_UP_MS) return Recognition.Listening
        return likelySideId?.let(Recognition::SideOnly) ?: Recognition.Unknown
    }

    private fun remember(samples: FloatArray) {
        val count = minOf(samples.size, recent.size)
        recent.copyInto(recent, 0, count)
        samples.copyInto(recent, recent.size - count, samples.size - count)
        samplesHeard += samples.size
    }

    /** Ile muzyki było od ostatniej długiej ciszy, bez krótkich przerw. */
    private fun musicMs(): Long {
        val gaps = detector.gaps
        val last = gaps.indexOfLast { it.endMs - it.startMs >= LONG_SILENCE_MS }
        val sinceMs = if (last < 0) 0 else gaps[last].endMs
        return elapsedMs - sinceMs - gaps.drop(last + 1).sumOf { it.endMs - it.startMs }
    }
}
