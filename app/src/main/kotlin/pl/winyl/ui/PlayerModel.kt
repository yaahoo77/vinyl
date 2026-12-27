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

    val ui: StateFlow<PlayerUi?> = combine(playback.snapshots, graph.library.records, login) { snapshot, records, login ->
        playerUi(snapshot, records, login)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), playback.snapshot().toPlayerUi())

    /** Czeka na odpowiedź o zgody; tu przeżyje obrót ekranu. */
    var awaitingPermission: Wish? = null

    val albumId: String?
        get() = when (val state = playback.state.value) {
            PlaybackState.Idle -> null
            is PlaybackState.Preparing -> state.request.album.id
            is PlaybackState.NotPrepared -> state.request.album.id
            is PlaybackState.InSession -> state.session.selection?.album?.id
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

/** Uzupełnia stan sesji o to, co zmieniło się obok niej: podział na strony i logowanie. */
internal fun playerUi(snapshot: PlaybackSnapshot, records: List<Record>, login: LoginUi): PlayerUi? {
    val ui = snapshot.toPlayerUi() ?: return null
    if (ui.needsLogin && login.isLoggedIn) return ui.copy(status = PlayerStatus.RECONNECTED, problem = null)
    val finished = (snapshot.state as? PlaybackState.InSession)?.session as? SessionState.SideFinished ?: return ui
    val record = records.find { it.album.id == finished.selection.album.id } ?: return ui
    return ui.copy(nextSide = record.sides.getOrNull(finished.selection.sideIndex + 1)?.letter)
}
