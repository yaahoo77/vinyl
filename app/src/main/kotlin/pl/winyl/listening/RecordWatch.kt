package pl.winyl.listening

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import pl.winyl.Journal
import pl.winyl.core.listening.FollowAction
import pl.winyl.core.listening.FollowStatus
import pl.winyl.core.listening.Follower
import pl.winyl.core.listening.SpotifyPlace
import pl.winyl.core.listening.lessonPlace
import pl.winyl.core.listening.placeOnSide
import pl.winyl.core.session.EndReason
import pl.winyl.core.session.Mode
import pl.winyl.core.session.SessionState
import pl.winyl.data.KnownSides
import pl.winyl.data.Library
import pl.winyl.data.Record
import pl.winyl.playback.PlayRequest
import pl.winyl.playback.Playback
import pl.winyl.playback.PlaybackState
import pl.winyl.spotify.toProblem
import pl.winyl.ui.FollowUi
import pl.winyl.ui.ListenUi
import pl.winyl.ui.Problem

/**
 * Jedno słuchanie: od „Słuchaj” do długiej ciszy albo przejęcia sterowania przez użytkownika. Decyduje [Follower],
 * a tutaj jego decyzje trafiają do [playback]. Wszystko poza obliczeniami dzieje się w wątku wywołującego.
 *
 * [show] dostaje stan ekranu słuchania, a po pierwszym rozpoznaniu stan dla odtwarzacza.
 */
internal class RecordWatch(
    private val library: Library,
    private val playback: Playback,
    private val known: KnownSides,
    private val worker: CoroutineDispatcher,
    private val nowMs: () -> Long,
    private val show: (ListenUi?, FollowUi?) -> Unit,
) {
    /** Puszczona strona; jej początki utworów przeliczają miejsce w Spotify na czas nauki. */
    private class Target(val sideId: Long, val startsMs: List<Long>, val durationsMs: List<Long>)

    private val follower = Follower(known.index)
    private var target: Target? = null
    private var shown: FollowStatus? = null
    private var isSyncWanted = false
    private var isPausedByUs = false

    /** Nasza pauza już zadziałała, więc jeśli Spotify znów gra, to wznowił je użytkownik. */
    private var isPauseDone = false
    private var changingUntilMs = 0L
    private var failedAtMs: Long? = null
    private var isRetryWanted = false
    private var micBusySinceMs: Long? = null

    /** Użytkownik słyszy, że Spotify nie zgadza się z płytą, albo chce spróbować ponownie po błędzie. */
    fun sync() {
        isSyncWanted = true
        isRetryWanted = true
    }

    suspend fun run(sound: () -> Flow<Sound>) {
        while (true) {
            try {
                sound().first(::isOverAfter)
                return
            } catch (e: MicBusy) {
                if (target == null) throw e
                if (!waitForMicrophone()) return
            }
        }
    }

    /** Bez mikrofonu nie wiadomo, czy płyta gra, więc Spotify milczy. Zwraca false, gdy nie ma już na co czekać. */
    private suspend fun waitForMicrophone(): Boolean {
        val place = place(nowMs()) ?: return false
        val busySinceMs = micBusySinceMs ?: nowMs().also { micBusySinceMs = it }
        if (nowMs() - busySinceMs > MAX_MIC_BUSY_MS) {
            playback.end()
            return false
        }
        if (place != SpotifyPlace.Held) pause()
        show(null, FollowUi.MIC_BUSY)
        delay(MIC_RETRY_MS)
        // W dźwięku jest dziura, więc miejsce na płycie trzeba ustalić od nowa.
        isSyncWanted = true
        return true
    }

    private suspend fun isOverAfter(sound: Sound): Boolean {
        micBusySinceMs = null
        val place = place(sound.endedAtMs) ?: return true
        if (isSyncWanted) {
            isSyncWanted = false
            follower.resync()
        }
        val action = withContext(worker) { follower.add(sound.samples, place) }
        if (action == FollowAction.End) {
            end()
            return true
        }
        if (action != null) {
            Journal.add("płyta: $action, Spotify: $place")
            // Obliczenia trwają do ok. 1 s i w tym czasie użytkownik mógł wstrzymać muzykę albo ją przejąć.
            val current = place(sound.endedAtMs) ?: return true
            when {
                current == SpotifyPlace.Held -> Unit
                action is FollowAction.Play -> {
                    // Mikrofon wziął za płytę muzykę, którą użytkownik sam włączył w Spotify.
                    if (playback.isUserPlaying()) {
                        show(null, null)
                        return true
                    }
                    if (!play(action, sound.endedAtMs)) {
                        playback.end()
                        return true
                    }
                }
                else -> pause()
            }
        }
        report(isHeld = place == SpotifyPlace.Held)
        return false
    }

    /** Null, gdy użytkownik zakończył słuchanie albo przejął sterowanie w Spotify. */
    private fun place(atMs: Long): SpotifyPlace? {
        val target = target ?: return SpotifyPlace.Silent
        if (nowMs() < changingUntilMs) return SpotifyPlace.Changing
        val session = when (val state = playback.state.value) {
            PlaybackState.Idle -> return null
            is PlaybackState.Preparing -> return SpotifyPlace.Changing
            is PlaybackState.NotPrepared -> return afterFailure(state.problem)
            is PlaybackState.InSession -> state.session
        }
        val place = when (session) {
            SessionState.Idle -> return null
            is SessionState.SideFinished -> SpotifyPlace.Silent
            is SessionState.Active -> when (session.mode) {
                Mode.STARTING -> SpotifyPlace.Changing
                Mode.PAUSED -> {
                    if (!isPausedByUs) return SpotifyPlace.Held
                    if (playback.isSettled.value) isPauseDone = true
                    SpotifyPlace.Silent
                }
                Mode.PLAYING -> if (isPauseDone) return null else SpotifyPlace.Playing(
                    sideId = target.sideId,
                    learnedMs = lessonPlace(session.positionAt(atMs), target.startsMs, target.durationsMs),
                )
            }
            is SessionState.Ended -> return when (val reason = session.reason) {
                EndReason.ByUser, is EndReason.HandedOver -> null
                EndReason.NotStarted -> afterFailure(problem = null)
                is EndReason.Failed -> afterFailure(reason.error.toProblem())
            }
        }
        return if (playback.isSettled.value) place else SpotifyPlace.Changing
    }

    /** Chwilowy kłopot mija sam, więc co jakiś czas wolno rozpoznać płytę od nowa i spróbować jeszcze raz. */
    private fun afterFailure(problem: Problem?): SpotifyPlace {
        val failedAtMs = failedAtMs ?: nowMs().also { failedAtMs = it }
        val isPassing = when (problem) {
            Problem.LoginRequired, Problem.PremiumRequired, Problem.QuotaExceeded, Problem.SpotifyMissing -> false
            else -> true
        }
        val mayRetry = isRetryWanted || isPassing && nowMs() - failedAtMs >= RETRY_MS
        // Po nieudanym starcie sesja może jeszcze zatrzymywać to, co grało wcześniej.
        return if (mayRetry && !playback.isBusy.value) SpotifyPlace.Silent else SpotifyPlace.Held
    }

    /** Zwraca false, gdy tej strony nie ma już w kolekcji. */
    private suspend fun play(action: FollowAction.Play, heardAtMs: Long): Boolean {
        val letter = known.sides[action.sideId.toInt()].letter
        val record = record(action.sideId) ?: return false
        val sideIndex = record.sides.indexOfFirst { it.letter == letter }
        val startsMs = record.learned[letter]
        if (sideIndex < 0 || startsMs == null) return false
        val durationsMs = record.sides[sideIndex].tracks.map { it.durationMs }
        val place = placeOnSide(action.learnedMs, startsMs, durationsMs)
        target = Target(action.sideId, startsMs, durationsMs)
        isPausedByUs = false
        isPauseDone = false
        failedAtMs = null
        isRetryWanted = false
        changingUntilMs = nowMs() + COMMAND_MS
        playback.play(
            PlayRequest(
                album = record.album,
                sides = record.sides,
                sideIndex = sideIndex,
                trackIndex = place.trackIndex,
                positionMs = place.positionMs,
                movingSinceMs = heardAtMs,
            ),
        )
        return true
    }

    private fun pause() {
        isPausedByUs = true
        isPauseDone = false
        changingUntilMs = nowMs() + COMMAND_MS
        playback.pause()
    }

    private fun end() {
        if (target != null) playback.end()
        else if (shown == FollowStatus.Waiting || shown == FollowStatus.Recognizing) show(ListenUi.NothingHeard, null)
    }

    private suspend fun report(isHeld: Boolean) {
        val status = follower.status
        if (target != null) return show(null, if (isHeld) FollowUi.HELD else status.toUi())
        if (status == shown) return
        shown = status
        val ui = when (status) {
            FollowStatus.Waiting -> ListenUi.Waiting
            is FollowStatus.SideOnly -> sideOnly(status.sideId)
            FollowStatus.Unknown -> ListenUi.Unknown
            else -> ListenUi.Listening
        }
        show(ui, null)
    }

    private suspend fun sideOnly(sideId: Long): ListenUi {
        val album = record(sideId)?.album ?: return ListenUi.Unknown
        val letter = known.sides[sideId.toInt()].letter
        return ListenUi.SideOnly(album.id, album.title, album.artist, album.coverUrl, letter)
    }

    private suspend fun record(sideId: Long): Record? {
        val albumId = known.sides[sideId.toInt()].albumId
        return library.records.first().find { it.album.id == albumId }
    }

    private companion object {
        /** Tyle może minąć, zanim polecenie będzie widać w stanie [Playback]. */
        const val COMMAND_MS = 500L
        const val RETRY_MS = 60_000L
        const val MIC_RETRY_MS = 5_000L

        /** Tyle samo, ile po ciszy na płycie: potem słuchanie uznajemy za skończone. */
        const val MAX_MIC_BUSY_MS = 15 * 60_000L
    }
}

private fun FollowStatus.toUi(): FollowUi = when (this) {
    FollowStatus.Waiting -> FollowUi.WAITING
    FollowStatus.Recognizing -> FollowUi.RECOGNIZING
    is FollowStatus.SideOnly -> FollowUi.PLACE_UNKNOWN
    FollowStatus.Unknown -> FollowUi.RECORD_UNKNOWN
    FollowStatus.Following -> FollowUi.TOGETHER
    FollowStatus.Checking -> FollowUi.CHECKING
}
