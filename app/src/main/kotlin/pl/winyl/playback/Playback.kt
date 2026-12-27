package pl.winyl.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.Journal
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.core.session.EndReason
import pl.winyl.core.session.Mode
import pl.winyl.core.session.Selection
import pl.winyl.core.session.SessionRunner
import pl.winyl.core.session.SessionState
import pl.winyl.data.Record
import pl.winyl.data.Settings
import pl.winyl.spotify.DeviceFinder
import pl.winyl.spotify.SpotifyNotInstalled
import pl.winyl.spotify.toProblem
import pl.winyl.ui.Problem

/** Wybrane przez użytkownika miejsce na płycie. */
data class PlayRequest(
    val album: Album,
    val sides: List<Side>,
    val sideIndex: Int,
    val trackIndex: Int = 0,
    val positionMs: Long = 0,
    /** Płyta była w tym miejscu o tej chwili zegara i kręci się dalej; null, gdy użytkownik wybrał miejsce sam. */
    val movingSinceMs: Long? = null,
) {
    val side: Side get() = sides[sideIndex]
}

sealed interface PlaybackState {
    data object Idle : PlaybackState

    /** Szukanie urządzenia, jeszcze przed rozpoczęciem sesji. */
    data class Preparing(val request: PlayRequest, val isOpeningSpotify: Boolean = false) : PlaybackState
    data class NotPrepared(val request: PlayRequest, val problem: Problem) : PlaybackState

    /** [lastActive]: ostatni znany stan grania, także po zakończeniu sesji. */
    data class InSession(val session: SessionState, val lastActive: SessionState.Active? = null) : PlaybackState
}

data class PlaybackSnapshot(val state: PlaybackState, val nowMs: Long)

/** Jedyne wejście do sterowania graniem: używa go UI i powiadomienie. */
@OptIn(ExperimentalCoroutinesApi::class)
class Playback(
    private val scope: CoroutineScope,
    private val runner: SessionRunner,
    private val player: SpotifyPlayer,
    private val finder: DeviceFinder,
    private val settings: Settings,
    private val nowMs: () -> Long,
    private val findRecord: suspend (albumId: String) -> Record?,
    private val startService: () -> Unit,
    /** Mikrofon pilnuje płyty i sam wie, kiedy słuchanie się skończyło. */
    private val isFollowed: () -> Boolean = { false },
) {
    /** Null: o stanie decyduje sesja. */
    private val preparation = MutableStateFlow<PlaybackState?>(null)

    /** Zakończona sesja, której użytkownik nie chce już widzieć. */
    private val dismissed = MutableStateFlow<SessionState?>(null)
    private var preparing: Job? = null

    /** Ostatnio puszczona płyta. */
    var album: Album? = null
        private set

    private val sessions = runner.state.scan(PlaybackState.InSession(SessionState.Idle)) { previous, session ->
        val lastActive = session as? SessionState.Active
            // Nowa sesja mogła skończyć się tak szybko, że jej stanu grania nikt nie zobaczył.
            ?: previous.lastActive?.takeIf { it.selection === session.selection }
        PlaybackState.InSession(session, lastActive)
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackState.InSession(SessionState.Idle))

    val state: StateFlow<PlaybackState> = combine(preparation, sessions, dismissed) { preparation, _, dismissed ->
        // Najświeższa wartość, żeby po przygotowaniu nie mignął stan poprzedniej sesji.
        val current = sessions.value
        val session = current.session
        preparation ?: when {
            session is SessionState.Idle || session === dismissed -> PlaybackState.Idle
            session is SessionState.Ended && session.reason == EndReason.ByUser -> PlaybackState.Idle
            else -> current
        }
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackState.Idle)

    /** Czy trzeba utrzymać usługę: trwa słuchanie albo sprzątanie po nim. */
    val isBusy: StateFlow<Boolean> = combine(preparation, runner.isBusy) { preparation, isRunnerBusy ->
        preparation is PlaybackState.Preparing || isRunnerBusy
    }.stateIn(scope, SharingStarted.Eagerly, false)

    /** False, dopóki polecenie jest w drodze: [state] mówi wtedy, co będzie, a nie, co słychać. */
    val isSettled: StateFlow<Boolean> get() = runner.isSettled

    /** Stan z bieżącym czasem; podczas grania odświeżany, żeby pasek postępu się przesuwał. */
    val snapshots: Flow<PlaybackSnapshot> = state.transformLatest { state ->
        emit(PlaybackSnapshot(state, nowMs()))
        while (state is PlaybackState.InSession && state.session.isPlaying) {
            delay(TICK_MS)
            emit(PlaybackSnapshot(state, nowMs()))
        }
    }

    init {
        scope.launch {
            runner.state.map { it.journalText() }.distinctUntilChanged().collect { Journal.add("sesja: $it") }
        }
        scope.launch {
            runner.state.map { it is SessionState.Active && it.mode == Mode.PAUSED }.distinctUntilChanged()
                .collectLatest { isPaused ->
                    if (isPaused) {
                        delay(MAX_PAUSE_MS)
                        if (!isFollowed()) runner.end()
                    }
                }
        }
    }

    fun snapshot() = PlaybackSnapshot(state.value, nowMs())

    /**
     * Z tła tylko wtedy, gdy działa mikrofon: bez niego Android nie pozwoli uruchomić usługi. Otworzyć Spotify
     * można wyłącznie z widocznego ekranu.
     */
    fun play(request: PlayRequest) {
        preparing?.cancel()
        album = request.album
        Journal.add("puść ${request.album.title}, strona ${request.sides[request.sideIndex].letter}, " +
            "utwór ${request.trackIndex + 1} od ${request.positionMs / 1_000} s")
        // Telefon był na liście, a mimo to Spotify nie ruszyło.
        val reopenSpotify = (runner.state.value as? SessionState.Ended)?.reason == EndReason.NotStarted
        preparation.value = PlaybackState.Preparing(request)
        startService()
        preparing = scope.launch {
            val problem = try {
                val deviceId = finder.find(settings.device.value, reopenSpotify) {
                    preparation.value = PlaybackState.Preparing(request, isOpeningSpotify = true)
                }
                val selection = Selection(request.album, request.sides, request.sideIndex, deviceId)
                runner.start(
                    selection = selection,
                    volumePercent = settings.volumePercent.value,
                    trackIndex = request.trackIndex,
                    positionMs = request.positionMs,
                    movingSinceMs = request.movingSinceMs,
                )
                // Do tej chwili sesja pokazuje jeszcze poprzednią płytę.
                sessions.first { it.session.selection === selection }
                null
            } catch (e: SpotifyException) {
                e.toProblem()
            } catch (_: SpotifyNotInstalled) {
                Problem.SpotifyMissing
            }
            if (problem != null) {
                Journal.add("nie puszczę: $problem")
                runner.end()
            }
            preparation.value = problem?.let { PlaybackState.NotPrepared(request, it) }
        }
    }

    fun setVolume(percent: Int) = runner.setVolume(percent)

    fun pause() = runner.pause()

    fun resume() = runner.resume()

    fun end() {
        preparing?.cancel()
        preparation.value = null
        dismissed.value = runner.state.value.takeIf { it !is SessionState.Active }
        runner.end()
    }

    /**
     * Zatrzymuje Spotify także wtedy, gdy gra poza naszą sesją: mikrofon nie odróżni go od płyty. Bez sieci
     * nie da się tego zrobić, ale wtedy płyta i tak może grać sama.
     */
    suspend fun silence() {
        end()
        withTimeoutOrNull(SILENCE_LIMIT_MS) { isBusy.first { !it } }
        try {
            player.state()?.takeIf { it.isPlaying }?.device?.let { player.pause(it.id) }
        } catch (_: SpotifyException) {
            return
        }
    }

    /** Czy w Spotify gra muzyka, której nie puściła ta aplikacja. Bez sieci: nie wiadomo, więc false. */
    suspend fun isUserPlaying(): Boolean {
        if (runner.state.value is SessionState.Active) return false
        return try {
            player.state()?.isPlaying == true
        } catch (_: SpotifyException) {
            false
        }
    }

    /**
     * Budzi Spotify zawczasu, a w razie potrzeby otwiera, póki ekran jest widoczny: z tła Android na to nie pozwoli.
     * Null, gdy będzie na czym grać.
     */
    suspend fun prepareDevice(): Problem? = try {
        finder.prepare(settings.device.value)
        null
    } catch (e: SpotifyException) {
        e.toProblem()
    } catch (_: SpotifyNotInstalled) {
        Problem.SpotifyMissing
    }

    /** Puszcza przerwaną stronę od miejsca, w którym płyta powinna być teraz. */
    fun retry() {
        when (val state = state.value) {
            is PlaybackState.NotPrepared -> play(state.request)
            is PlaybackState.InSession -> {
                val selection = state.session.selection ?: return
                val request = PlayRequest(selection.album, selection.sides, selection.sideIndex)
                val now = nowMs()
                val position = state.lastActive?.takeIf { it.offsetAt(now) < selection.side.durationMs }?.positionAt(now)
                play(
                    if (position == null) request
                    else request.copy(
                        trackIndex = position.trackIndex,
                        positionMs = position.positionMs,
                        movingSinceMs = now,
                    ),
                )
            }
            else -> Unit
        }
    }

    fun playNextSide() {
        val finished = (runner.state.value as? SessionState.SideFinished)?.selection ?: return
        scope.launch {
            // Podział na strony mógł się zmienić, odkąd zaczęła się poprzednia.
            val record = findRecord(finished.album.id)
            val next = PlayRequest(
                album = record?.album ?: finished.album,
                sides = record?.sides ?: finished.sides,
                sideIndex = finished.sideIndex + 1,
            )
            if (next.sideIndex in next.sides.indices) play(next)
        }
    }

    private companion object {
        const val TICK_MS = 500L
        const val SILENCE_LIMIT_MS = 15_000L

        /** Tyle samo, ile po ciszy na płycie: potem słuchanie uznajemy za skończone. */
        const val MAX_PAUSE_MS = 15 * 60_000L
    }
}

private val SessionState.isPlaying get() = this is SessionState.Active && mode == Mode.PLAYING

private fun SessionState.journalText(): String = when (this) {
    SessionState.Idle -> "pusta"
    is SessionState.Active -> "$mode${problem?.let { ", $it" }.orEmpty()}"
    is SessionState.SideFinished -> "koniec strony"
    is SessionState.Ended -> "koniec: $reason"
}
