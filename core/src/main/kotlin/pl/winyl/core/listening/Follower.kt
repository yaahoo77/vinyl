package pl.winyl.core.listening

import kotlin.math.abs
import kotlin.math.log10
import pl.winyl.core.audio.Candidate
import pl.winyl.core.audio.FingerprintIndex
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.audio.SilenceDetector

private const val CHECK_EVERY_MS = 60_000L
private const val RECHECK_MS = 15_000L

/** Mniejszej różnicy między płytą a Spotify nie poprawiamy. */
private const val MAX_OFFSET_MS = 10_000L

/** Pojedyncza próbka bywa zagłuszona rozmową albo cicha. Trzy z rzędu to już inna płyta albo koniec grania. */
private const val MAX_MISSES = 3

/**
 * Tak długo wierzymy, że płyta gra, gdy przez cały ten czas mogło być słychać samo Spotify. To zarazem najdłuższy
 * czas, przez który głośne echo może podtrzymywać granie po zatrzymaniu płyty.
 */
private const val PROBE_EVERY_MS = 5 * 60_000L

/** Prędkość znamy z dokładnością do 0,3%, więc o tyle może się mylić przewidywane miejsce igły po [PROBE_EVERY_MS]. */
private const val NEAR_MS = 2_000L

/** Początki utworów z nauki bywają o ok. 3 s obok, więc o tyle echo może być gdzie indziej, niż mówi Spotify. */
private const val ECHO_SPREAD_MS = 4_000L

/** Tak długo po zatrzymaniu Spotify może być je jeszcze słychać: wygaszanie i opóźnienie głośnika Bluetooth. */
private const val ECHO_TAIL_MS = 1_000L

private const val STOPPED_SILENCE_MS = 20_000L

/**
 * Dłuższa cisza między Play a pierwszym dźwiękiem ze Spotify to raczej podniesiona igła niż przerwa między utworami.
 * Za chwilę zagłuszy ją echo.
 */
private const val STOPPED_AT_START_MS = 3_000L

/** Tyle aplikacja może potrzebować, żeby zacząć wykonywać akcję. */
private const val SETTLE_MS = 10_000L

/** Gdy Spotify nie ruszyło albo skończyło stronę przed płytą, to samo miejsce puszczamy ponownie dopiero po minucie. */
private const val RETRY_MS = 60_000L

private const val END_SILENCE_MS = 15 * 60_000L
private const val MAX_HELD_MS = 15 * 60_000L

/** Dwie strony nieznanej płyty. Dłużej bez grania mikrofon słucha już raczej rozmów albo telewizora. */
private const val MAX_IDLE_MS = 45 * 60_000L

/** Tak dokładnie znamy miejsce igły między sprawdzeniami. Echo jest zwykle dalej, bo Spotify nie rusza co do chwili. */
private const val ON_NEEDLE_MS = 300L

/** Jednakowo głośne echo i płyta dają razem 3 dB więcej niż samo echo. */
private const val MIN_DROP_DB = 2.5

/** Taki spadek jest podejrzany, nawet gdy muzykę dalej słychać dokładnie w miejscu igły. */
private const val BIG_DROP_DB = 4.5

/** O tyle większy musi być następny spadek, gdy poprzedni okazał się tylko cichszą muzyką. */
private const val DROP_MARGIN_DB = 2.5

/**
 * Pilnuje, żeby Spotify grało razem z płytą i tylko wtedy, gdy ona gra. Nie jest bezpieczny wątkowo.
 *
 * Mikrofon słyszy też Spotify, a echo tego samego albumu w tym samym miejscu wygląda dla odcisków jak płyta. Dlatego
 * [FollowAction.Play] wynika wyłącznie z tego, co było słychać, gdy Spotify milczało. To, co słychać razem ze Spotify,
 * może najwyżej wzbudzić podejrzenie, a rozstrzyga je próba: Spotify milknie na kilka sekund i albo płytę dalej
 * słychać, i Spotify wraca w jej miejsce, albo zostaje zatrzymane.
 */
class Follower(private val index: FingerprintIndex) {
    var status: FollowStatus = FollowStatus.Waiting
        private set

    private val detector = SilenceDetector()
    private var samplesHeard = 0L
    private val nowMs get() = samplesHeard * 1000 / SAMPLE_RATE

    private var lastPlace: SpotifyPlace = SpotifyPlace.Silent
    private var lastMusicAtMs = 0L
    private var lastPlayingAtMs = 0L

    /** Od kiedy trwa [SpotifyPlace.Held]; zostaje ustawione do pierwszego Playing albo Silent. */
    private var heldSinceMs: Long? = null
    private var isResyncWanted = false

    /** Czy Spotify ma teraz grać. */
    private var isFollowing = false
    private var askedAtMs = 0L

    /** Najdłuższa cisza, odkąd czekamy na start Spotify. */
    private var quietAtStartMs = 0L

    // Szukanie płyty, gdy Spotify milczy.

    /** Null, gdy po niepewnym wyniku czekamy na przerwę w muzyce. */
    private var recognizer: Recognizer? = Recognizer(index)

    /** Wcześniejszy dźwięk mógł zawierać echo. */
    private var hearingSinceMs = 0L

    /** Wynik ostatniego rozpoznawania, które nie wskazało miejsca. */
    private var verdict: FollowStatus? = null

    /** Gdzie może teraz być igła. */
    private var expected = emptyList<Line>()
    private var refusedUntilMs = 0L

    // Pilnowanie płyty, gdy Spotify gra.

    /** Miejsce igły; null przed pierwszym rozpoznaniem. */
    private var needle: Line? = null

    /** Kiedy płytę było ostatnio słychać bez Spotify. */
    private var provenAtMs = 0L

    /** Czy przy ostatnim sprawdzeniu najgłośniejsza była muzyka dokładnie z miejsca igły. */
    private var isNeedleHeard = false
    private val recent = RecentSound(SAMPLE_SECONDS)
    private val loudness = Loudness()
    private var neededDropDb = MIN_DROP_DB
    private var nextCheckAtMs = 0L
    private var nextMoveAtMs = 0L
    private var nextDropCheckAtMs = 0L
    private var misses = 0
    private var isDoubtful = false
    private var calmUntilMs = 0L

    /** Miejsce Spotify przed próbą i to, co zapamiętać, gdy płyta okaże się być właśnie tam. */
    private var probedAt: Line? = null
    private var onFalseAlarm: () -> Unit = {}

    /** Miejsce [learnedMs] w chwili [atMs], przesuwające się o [speed] ms nauki na 1 ms. */
    private class Line(val sideId: Long, val learnedMs: Long, val atMs: Long, val speed: Float) {
        fun isNear(sideId: Long, positionMs: Long, nowMs: Long, toleranceMs: Long) =
            sideId == this.sideId && abs(learnedMs + (nowMs - atMs) * speed - positionMs) <= toleranceMs

        fun isNear(now: Line, toleranceMs: Long) = isNear(now.sideId, now.learnedMs, now.atMs, toleranceMs)
    }

    /** [spotify] opisuje chwilę końca porcji. Po [FollowAction.End] nic więcej nie wołać. */
    fun add(samples: FloatArray, spotify: SpotifyPlace): FollowAction? {
        samplesHeard += samples.size
        detector.add(samples)
        if (detector.silentForMs >= LONG_SILENCE_MS) loudness.clear()
        val before = lastPlace
        lastPlace = spotify
        val action = when (spotify) {
            SpotifyPlace.Changing -> {
                quietAtStartMs = maxOf(quietAtStartMs, detector.silentForMs)
                null
            }
            SpotifyPlace.Held -> {
                heldSinceMs = heldSinceMs ?: nowMs
                null
            }
            SpotifyPlace.Silent -> whileSilent(samples, before)
            is SpotifyPlace.Playing -> whilePlaying(samples, spotify, before)
        }
        // W ciszy pojedyncze stuki i słowa to jeszcze nie muzyka, a rozpoznawanie już je odróżnia.
        if (detector.silentForMs == 0L && status != FollowStatus.Waiting) lastMusicAtMs = nowMs
        return action ?: FollowAction.End.takeIf { isOver() }
    }

    /** Użytkownik kliknął „Zsynchronizuj”. */
    fun resync() {
        isResyncWanted = true
    }

    private fun isOver(): Boolean {
        val heldMs = heldSinceMs?.let { nowMs - it } ?: 0
        return heldMs >= MAX_HELD_MS ||
            nowMs - lastMusicAtMs >= END_SILENCE_MS ||
            nowMs - lastPlayingAtMs >= MAX_IDLE_MS
    }

    private fun whileSilent(samples: FloatArray, before: SpotifyPlace): FollowAction? {
        val hasStopped = before != SpotifyPlace.Silent
        val hasFailed = isFollowing && (hasStopped || nowMs - askedAtMs >= SETTLE_MS)
        if (isFollowing && !hasFailed) return null
        if (hasFailed) {
            isFollowing = false
            // Po nieudanym starcie aplikacja sama odczekała już swoje w Held.
            if (heldSinceMs == null) refusedUntilMs = nowMs + RETRY_MS
            status = FollowStatus.Recognizing
        }
        if (hasStopped || hasFailed || isResyncWanted) {
            if (isResyncWanted || heldSinceMs != null) expected = emptyList()
            if (isResyncWanted) status = FollowStatus.Checking
            isResyncWanted = false
            heldSinceMs = null
            verdict = null
            hearingSinceMs = nowMs + if (hasStopped) ECHO_TAIL_MS else 0
            startRecognizing()
        }
        val fromMs = (samplesHeard - samples.size) * 1000 / SAMPLE_RATE
        if (fromMs < hearingSinceMs) return null
        loudness.add(samples)

        val current = recognizer
        if (current == null) {
            if (detector.silentForMs > 0) startRecognizing()
            return null
        }
        when (val heard = current.add(samples)) {
            Recognition.Waiting, Recognition.Listening -> showProgress(heard)
            is Recognition.Found -> return play(heard)
            is Recognition.SideOnly -> giveUp(FollowStatus.SideOnly(heard.sideId))
            Recognition.Unknown -> giveUp(FollowStatus.Unknown)
            Recognition.NothingHeard -> {
                if (needle == null) return FollowAction.End
                startRecognizing()
            }
        }
        return null
    }

    private fun startRecognizing() {
        recognizer = Recognizer(index, ::isExpected.takeIf { status == FollowStatus.Checking })
    }

    private fun isExpected(sideId: Long, positionMs: Long) =
        expected.any { it.isNear(sideId, positionMs, nowMs, NEAR_MS) }

    private fun giveUp(result: FollowStatus) {
        verdict = result
        status = result
        recognizer = null
    }

    private fun showProgress(heard: Recognition) {
        if (status == FollowStatus.Checking && nowMs - hearingSinceMs < FIRST_TRY_MS) return
        if (detector.silentForMs >= LONG_SILENCE_MS) verdict = null
        // Nowe rozpoznawanie potrzebuje kilku sekund, żeby zauważyć muzykę, która grała już wcześniej.
        val isStillPlaying = status == FollowStatus.Recognizing && detector.silentForMs == 0L
        val isMusic = heard == Recognition.Listening || isStillPlaying
        status = verdict ?: if (isMusic) FollowStatus.Recognizing else FollowStatus.Waiting
        // Płyta naprawdę stanęła, więc podejrzenie było słuszne, nawet gdy igła wróci w to samo miejsce.
        if (status == FollowStatus.Waiting) probedAt = null
    }

    private fun play(found: Recognition.Found): FollowAction? {
        val place = Line(found.sideId, found.positionMs, nowMs, found.speedRatio)
        val isRefused = nowMs < refusedUntilMs && needle?.isNear(place, MAX_OFFSET_MS) == true
        needle = place
        provenAtMs = nowMs
        if (isRefused) {
            startRecognizing()
            return null
        }
        if (probedAt?.isNear(place, MAX_OFFSET_MS) == true) {
            onFalseAlarm()
        } else {
            neededDropDb = MIN_DROP_DB
            calmUntilMs = 0
        }
        verdict = null
        expected = emptyList()
        recognizer = null
        quietAtStartMs = 0
        isNeedleHeard = false
        misses = 0
        isDoubtful = false
        nextCheckAtMs = nowMs
        isFollowing = true
        askedAtMs = nowMs
        status = FollowStatus.Following
        return FollowAction.Play(found.sideId, found.positionMs)
    }

    private fun whilePlaying(samples: FloatArray, spotify: SpotifyPlace.Playing, before: SpotifyPlace): FollowAction? {
        lastPlayingAtMs = nowMs
        if (heldSinceMs != null) {
            heldSinceMs = null
            isFollowing = true
            status = FollowStatus.Following
            nextCheckAtMs = nowMs
        }
        // Pauza nie zadziałała albo jest jeszcze w drodze.
        if (!isFollowing) return if (nowMs - askedAtMs < SETTLE_MS) null else pause(status)

        if (before is SpotifyPlace.Playing) recent.add(samples) else recent.clear()
        loudness.add(samples)
        if (detector.silentForMs >= STOPPED_SILENCE_MS) return stop(FollowStatus.Waiting)
        if (isResyncWanted) {
            isResyncWanted = false
            return stop(FollowStatus.Checking)
        }
        val place = Line(spotify.sideId, spotify.learnedMs, nowMs, 1f)
        if (quietAtStartMs >= STOPPED_AT_START_MS) return probe(place)
        val isMusic = detector.silentForMs == 0L
        if (isMusic && nowMs - provenAtMs >= PROBE_EVERY_MS) return probe(place)
        val dropDb = if (isMusic && nowMs >= nextDropCheckAtMs) loudness.dropDb else 0.0
        return if (nowMs >= nextCheckAtMs || dropDb >= MIN_DROP_DB) check(place, dropDb) else null
    }

    /**
     * Szuka śladów, że płyta nie gra już razem ze Spotify. Ich brak niczego nie dowodzi, bo echo mogło ją zagłuszyć:
     * od tego jest [PROBE_EVERY_MS].
     */
    private fun check(spotify: Line, dropDb: Double): FollowAction? {
        if (needle?.isNear(spotify, MAX_OFFSET_MS) == false) {
            // Utwór na płycie bywa dłuższy niż w Spotify i wtedy żadna poprawka nie utrzyma ich razem.
            if (nowMs < nextMoveAtMs) return null
            nextMoveAtMs = nowMs + CHECK_EVERY_MS
            return probe(spotify)
        }
        if (!recent.isFull) return null

        val sample = recent.copy()
        val candidates = index.candidates(sample)
        // Każda strona osobno, bo echo i płyta mogą być dwiema różnymi stronami.
        val heard = candidates.mapNotNull { index.decide(listOf(it), sample.size) }.flatMap { match ->
            listOfNotNull(match.positionMs, match.alternativePositionMs)
                .map { Line(match.sideId, it, nowMs, match.speedRatio) }
        }
        val strangers = heard.filterNot { it.isNear(spotify, MAX_OFFSET_MS) }
        val onNeedle = candidates.findNear(needle, ON_NEEDLE_MS, sample.size)
        val inEcho = if (onNeedle == null) candidates.findNear(spotify, ECHO_SPREAD_MS, sample.size) else null
        val isMissed = heard.isEmpty() && onNeedle == null && inEcho == null

        misses = if (isMissed) misses + 1 else 0
        val isElsewhere = strangers.isNotEmpty() && (strangers.size == heard.size || isDoubtful)
        isDoubtful = strangers.isNotEmpty()
        val hasVanished = isNeedleHeard && inEcho != null
        if (!isMissed) isNeedleHeard = inEcho == null && strangers.isEmpty()
        // Igła mogła też przeskoczyć o mniej niż 10 s.
        if (isNeedleHeard && !isMissed) needle = onNeedle ?: heard.first()

        val isCalm = nowMs < calmUntilMs
        nextCheckAtMs = nowMs + if ((isMissed || isDoubtful) && !isCalm) RECHECK_MS else CHECK_EVERY_MS
        nextDropCheckAtMs = nowMs + RECHECK_MS
        if (dropDb >= if (isNeedleHeard && !isMissed) maxOf(BIG_DROP_DB, neededDropDb) else neededDropDb) {
            return probe(spotify) { neededDropDb = dropDb + DROP_MARGIN_DB }
        }
        if (isCalm || !hasVanished && !isElsewhere && misses < MAX_MISSES) return null
        return probe(spotify, strangers) { calmUntilMs = nowMs + PROBE_EVERY_MS }
    }

    private fun List<Candidate>.findNear(line: Line?, toleranceMs: Long, sampleSize: Int): Line? =
        findPlace(sampleSize) { sideId, positionMs -> line?.isNear(sideId, positionMs, nowMs, toleranceMs) == true }
            ?.let { Line(it.sideId, it.positionMs, nowMs, it.speedRatio) }

    /** Ucisza Spotify, żeby usłyszeć samą płytę. Igła może być tam, gdzie dotąd, tam, gdzie Spotify, i w [others]. */
    private fun probe(spotify: Line, others: List<Line> = emptyList(), onFalseAlarm: () -> Unit = {}): FollowAction {
        quietAtStartMs = 0
        expected = listOfNotNull(needle, spotify) + others
        probedAt = spotify
        this.onFalseAlarm = onFalseAlarm
        return pause(FollowStatus.Checking)
    }

    /** Ucisza Spotify, a płyty trzeba potem szukać bez żadnych założeń. */
    private fun stop(status: FollowStatus): FollowAction {
        expected = emptyList()
        probedAt = null
        return pause(status)
    }

    private fun pause(status: FollowStatus): FollowAction {
        this.status = status
        isFollowing = false
        askedAtMs = nowMs
        return FollowAction.Pause
    }
}

/** Głośność sekunda po sekundzie z ostatnich minut. */
private class Loudness {
    private val levels = ArrayDeque<Double>()
    private var rumble = 0f
    private var power = 0.0
    private var count = 0

    fun add(samples: FloatArray) {
        for (sample in samples) {
            // Mały głośnik nie gra basu, więc zmiany poniżej 300 Hz mówią tylko o pokoju.
            rumble += RUMBLE_SHARE * (sample - rumble)
            power += (sample - rumble) * (sample - rumble)
            if (++count == SAMPLE_RATE) {
                levels += 10 * log10(power / count + SILENCE_POWER)
                if (levels.size > MEMORY_SECONDS) levels.removeFirst()
                power = 0.0
                count = 0
            }
        }
    }

    fun clear() = levels.clear()

    /** O ile dB ostatnie sekundy są cichsze od wcześniejszych minut; 0, dopóki nie ma z czym porównać. */
    val dropDb: Double
        get() {
            if (levels.size < DROP_SECONDS + MIN_REFERENCE_SECONDS) return 0.0
            return median(levels.dropLast(DROP_SECONDS)) - median(levels.takeLast(DROP_SECONDS))
        }

    private fun median(levels: List<Double>) = levels.sorted()[levels.size / 2]

    private companion object {
        const val MEMORY_SECONDS = 180

        /** Przerwa między utworami trwa krócej niż połowa tego czasu, więc nie zmienia mediany. */
        const val DROP_SECONDS = 14
        const val MIN_REFERENCE_SECONDS = 8
        const val RUMBLE_SHARE = 0.16f
        const val SILENCE_POWER = 1e-10
    }
}
