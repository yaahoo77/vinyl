package pl.winyl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.winyl.Graph
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.session.SessionState
import pl.winyl.data.Record
import pl.winyl.playback.PlayRequest
import pl.winyl.playback.PlaybackSnapshot
import pl.winyl.playback.PlaybackState
import pl.winyl.playback.toPlayerUi

/** To, co użytkownik wybrał. Dane, a nie gotowa akcja, bo po obrocie ekranu stara nawigacja już nie istnieje. */
sealed interface Wish {
    data object Listen : Wish
    data class Learn(val album: Album, val side: Side) : Wish
    data class Play(val request: PlayRequest) : Wish
}

class PlayerModel(private val graph: Graph) : ViewModel() {
    val playback = graph.playback

    val login: StateFlow<LoginUi> = graph.login.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, LoginUi(isLoggedIn = false))

    val ui: StateFlow<PlayerUi?> = combine(
        playback.snapshots,
        graph.library.records,
        login,
        graph.listener.following,
        ::playerUi,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), playback.snapshot().toPlayerUi())

    /** Czeka na odpowiedź o zgody; tu przeżyje obrót ekranu. */
    var awaitingPermission: Wish? = null

    val albumId: String? get() = playback.snapshot().albumId

    fun end() {
        graph.listener.stop()
        playback.end()
    }

    /** [onShown] dopiero wtedy, gdy odtwarzacz ma co pokazać: pusty sam się zamyka. */
    fun play(request: PlayRequest, onShown: () -> Unit) {
        // Spotify zepsułoby naukę, a rozpoznawanie jest już niepotrzebne.
        graph.listener.stop()
        playback.play(request)
        viewModelScope.launch {
            ui.first { it != null }
            onShown()
        }
    }
}

/** Uzupełnia stan sesji o to, co dzieje się obok niej: mikrofon, podział na strony, naukę i logowanie. */
internal fun playerUi(
    snapshot: PlaybackSnapshot,
    records: List<Record>,
    login: LoginUi,
    following: FollowUi?,
): PlayerUi? {
    val session = snapshot.toPlayerUi() ?: return null
    val record = records.find { it.album.id == snapshot.albumId }
    val isLearned = record?.learned.orEmpty().containsKey(session.side)
    val ui = session.copy(follow = following, canListen = following == null && isLearned)
    if (ui.needsLogin && login.isLoggedIn) return ui.copy(status = PlayerStatus.RECONNECTED, problem = null)
    val finished = (snapshot.state as? PlaybackState.InSession)?.session as? SessionState.SideFinished ?: return ui
    if (record == null) return ui
    return ui.copy(nextSide = record.sides.getOrNull(finished.selection.sideIndex + 1)?.letter)
}

private val PlaybackSnapshot.albumId: String?
    get() = when (state) {
        PlaybackState.Idle -> null
        is PlaybackState.Preparing -> state.request.album.id
        is PlaybackState.NotPrepared -> state.request.album.id
        is PlaybackState.InSession -> state.session.selection?.album?.id
    }
