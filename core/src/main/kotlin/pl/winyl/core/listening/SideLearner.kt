package pl.winyl.core.listening

import kotlin.math.abs
import kotlin.math.roundToLong
import pl.winyl.core.audio.Fingerprinter
import pl.winyl.core.audio.Gap
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SilenceDetector
import pl.winyl.core.audio.trackStarts
import pl.winyl.core.session.TrackPosition

/**
 * Krótszy dźwięk to jeszcze nie muzyka: po stuku igły [SilenceDetector] przez ok. 3 s bierze za nią nowe tło,
 * a ciszę potwierdza dopiero po następnych 1,5 s.
 */
internal const val MIN_MUSIC_MS = 6_000L

/** Tak długo mikrofon czeka na muzykę. */
internal const val NO_MUSIC_MS = 5 * 60_000L

/** Krótszy dźwięk, po którym zapada długa cisza, to rozmowa przed opuszczeniem igły, a nie przerwana strona. */
private const val FALSE_START_MS = 30_000L

/** Fałszywe początki zaczynają czekanie od nowa, ale nie bez końca. */
private const val MAX_WAIT_MS = 20 * 60_000L

/** Taka część strony wystarczy, żeby uznać ją za wysłuchaną: wydania różnią się długością i liczbą utworów. */
private const val MIN_HEARD_PART = 0.8

private const val END_SILENCE_MS = 15_000L

/** Wcześniej cisza może być częścią utworu albo podniesieniem igły na chwilę. */
private const val INTERRUPTED_SILENCE_MS = 60_000L

// Rowek końcowy, który nie wygląda na ciszę, kończy naukę po tym czasie. Zapas mieści 4% różnicy prędkości i pauzy.
private const val LIMIT_PART = 1.1
private const val LIMIT_EXTRA_MS = 60_000L

// Typowe odchyłki: prędkości gramofonu i jednej pauzy między utworami względem Spotify.
private const val SPEED_SPREAD = 0.01
private const val PAUSE_SPREAD_MS = 2_000.0

/** Większa różnica to utwór w innej wersji niż na Spotify, a nie prędkość gramofonu. */
private const val MAX_SPEED_DEVIATION = 0.04

/**
 * Uczy się jednej strony z kolejnych porcji dźwięku 11025 Hz. [durationsMs] to długości jej utworów według Spotify,
 * w kolejności. Dźwięku nie przechowuje. Po wyniku z [add] albo [finish] nauka jest skończona i nic więcej nie wołać.
 */
class SideLearner(private val durationsMs: List<Long>) {
    private val expectedMs = durationsMs.sum()
    private val fingerprinter = Fingerprinter()
    private val detector = SilenceDetector()
    private var samplesHeard = 0L
    private var musicFromMs: Long? = null
    private var waitingFromMs = 0L

    private val elapsedMs get() = samplesHeard * 1000 / SAMPLE_RATE
    private val heardMs get() = musicFromMs?.let { elapsedMs - detector.silentForMs - it } ?: 0
    private val isMostlyHeard get() = heardMs >= expectedMs * MIN_HEARD_PART

    val progress get() = LearningProgress(heardMs, isSilent = detector.silentForMs > 0)

    init {
        require(durationsMs.isNotEmpty() && durationsMs.all { it > 0 })
    }

    /** Zwraca wynik, gdy strona się skończyła albo nie ma na co dalej czekać. */
    fun add(samples: FloatArray): LearningResult? {
        // Koniec strony może wypaść w środku dużej porcji.
        for (from in samples.indices step SAMPLE_RATE) {
            val part = samples.copyOfRange(from, minOf(from + SAMPLE_RATE, samples.size))
            fingerprinter.add(part)
            detector.add(part)
            samplesHeard += part.size
            if (musicFromMs == null) musicFromMs = findMusic()
            if (musicFromMs != null && heardMs < FALSE_START_MS && detector.silentForMs >= INTERRUPTED_SILENCE_MS) {
                musicFromMs = null
                waitingFromMs = elapsedMs - detector.silentForMs
            }
            if (isOver()) return finish()
        }
        return null
    }

    /** Użytkownik zgłosił koniec strony. */
    fun finish(): LearningResult {
        val fromMs = musicFromMs ?: return LearningResult.NothingHeard
        if (!isMostlyHeard) return LearningResult.Interrupted(heardMs)
        // Wszystko przed muzyką to jedna przerwa, żeby stuk igły nie wyglądał na początek pierwszego utworu.
        val leadIn = if (fromMs > 0) listOf(Gap(0, fromMs)) else emptyList()
        val gaps = leadIn + detector.gaps.filter { it.startMs >= fromMs }
        return LearningResult.Learned(LearnedSide(fingerprinter.finish(), gaps, trackStarts(durationsMs, gaps)))
    }

    private fun isOver(): Boolean {
        val fromMs = musicFromMs ?: return elapsedMs - waitingFromMs >= NO_MUSIC_MS || elapsedMs >= MAX_WAIT_MS
        return detector.silentForMs >= (if (isMostlyHeard) END_SILENCE_MS else INTERRUPTED_SILENCE_MS) ||
            elapsedMs - fromMs >= expectedMs * LIMIT_PART + LIMIT_EXTRA_MS
    }

    private fun findMusic(): Long? {
        val gaps = detector.gaps.filter { it.startMs >= waitingFromMs }
        val silence = listOf(Gap(waitingFromMs, waitingFromMs)) + gaps + Gap(elapsedMs, elapsedMs)
        val music = silence.zipWithNext().find { (before, after) -> after.startMs - before.endMs >= MIN_MUSIC_MS }
        return music?.first?.endMs
    }
}

/** Utwór i miejsce w jego nagraniu na Spotify dla miejsca [learnedMs] z nauki. */
fun placeOnSide(learnedMs: Long, trackStartsMs: List<Long>, durationsMs: List<Long>): TrackPosition {
    require(trackStartsMs.isNotEmpty() && trackStartsMs.size == durationsMs.size)
    val index = trackStartsMs.indexOfLast { it <= learnedMs }
    if (index < 0) return TrackPosition(0, 0)
    val positionMs = (learnedMs - trackStartsMs[index]) * spotifyPace(trackStartsMs, durationsMs)
    return TrackPosition(index, positionMs.toLong().coerceAtMost(durationsMs[index]))
}

/**
 * Odwrotność [placeOnSide]: w którym miejscu nauki byłaby igła, gdyby grała to, co Spotify. Końcówki utworu, której
 * na płycie nie ma, bo zaczyna się tam już następny, odpowiada ostatnia chwila przed tym następnym.
 */
fun lessonPlace(place: TrackPosition, trackStartsMs: List<Long>, durationsMs: List<Long>): Long {
    require(place.trackIndex in trackStartsMs.indices && trackStartsMs.size == durationsMs.size)
    val learnedMs = trackStartsMs[place.trackIndex] + place.positionMs / spotifyPace(trackStartsMs, durationsMs)
    val nextStartMs = trackStartsMs.getOrNull(place.trackIndex + 1) ?: return learnedMs.roundToLong()
    return learnedMs.roundToLong().coerceAtMost(nextStartMs - 1).coerceAtLeast(trackStartsMs[place.trackIndex])
}

/**
 * Ile ms nagrania na Spotify mija w 1 ms nauki. Przy gramofonie szybszym o 2% koniec 10-minutowego utworu byłby bez
 * tego 12 s obok. Odstępy między początkami utworów zawierają też pauzy inne niż na Spotify, więc im krótszy
 * odcinek, tym mniej im ufamy.
 */
private fun spotifyPace(trackStartsMs: List<Long>, durationsMs: List<Long>): Double {
    val learnedMs = (trackStartsMs.last() - trackStartsMs.first()).toDouble()
    val pace = durationsMs.dropLast(1).sum() / learnedMs
    if (learnedMs <= 0 || abs(pace - 1) > MAX_SPEED_DEVIATION) return 1.0
    val speedVariance = square(SPEED_SPREAD * learnedMs)
    val pauseVariance = square(PAUSE_SPREAD_MS) * (trackStartsMs.size - 1)
    return 1 + (pace - 1) * speedVariance / (speedVariance + pauseVariance)
}

private fun square(x: Double) = x * x
