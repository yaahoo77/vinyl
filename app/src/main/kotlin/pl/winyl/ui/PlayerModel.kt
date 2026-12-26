package pl.winyl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import pl.winyl.playback.Playback
import pl.winyl.playback.PlaybackState
import pl.winyl.playback.toPlayerUi

class PlayerModel(val playback: Playback) : ViewModel() {
    val ui: StateFlow<PlayerUi?> = playback.snapshots.map { it.toPlayerUi() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), playback.snapshot().toPlayerUi())

    val albumId: String?
        get() = when (val state = playback.state.value) {
            PlaybackState.Idle -> null
            is PlaybackState.Preparing -> state.request.album.id
            is PlaybackState.NotPrepared -> state.request.album.id
            is PlaybackState.InSession -> state.session.selection?.album?.id
        }
}
