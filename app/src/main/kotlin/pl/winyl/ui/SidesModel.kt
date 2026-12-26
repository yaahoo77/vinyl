package pl.winyl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pl.winyl.Graph
import pl.winyl.core.SpotifyException
import pl.winyl.core.session.SidePlan
import pl.winyl.spotify.toProblem

/** Podział na strony: dla nowej płyty proponowany, dla płyty z kolekcji zapisany wcześniej. */
class SidesModel(private val graph: Graph, private val albumId: String) : ViewModel() {
    private val mutableUi = MutableStateFlow<SidesUi>(SidesUi.Loading)
    val ui: StateFlow<SidesUi> = mutableUi.asStateFlow()

    init {
        load()
        viewModelScope.launch {
            graph.login.connected.collect {
                if ((mutableUi.value as? SidesUi.Failed)?.problem == Problem.LoginRequired) load()
            }
        }
    }

    fun load() {
        mutableUi.value = SidesUi.Loading
        viewModelScope.launch {
            val saved = graph.library.records.first().find { it.album.id == albumId }
            mutableUi.value = if (saved != null) {
                SidesUi.Ready(saved.album, saved.plan, isNew = false)
            } else {
                try {
                    val album = graph.spotify.album(albumId)
                    // Album bez utworów nie ma stron, więc nie dałoby się go puścić.
                    if (album.tracks.isEmpty()) SidesUi.Failed(Problem.Other(null))
                    else SidesUi.Ready(album, SidePlan.propose(album.tracks), isNew = true)
                } catch (e: SpotifyException) {
                    SidesUi.Failed(e.toProblem())
                }
            }
        }
    }

    fun assign(trackIndex: Int, letter: Char) {
        val ready = mutableUi.value as? SidesUi.Ready ?: return
        mutableUi.value = ready.copy(plan = ready.plan.assign(trackIndex, letter))
    }

    fun save(onSaved: () -> Unit) {
        val ready = mutableUi.value as? SidesUi.Ready ?: return
        if (ready.isSaving) return
        mutableUi.value = ready.copy(isSaving = true)
        viewModelScope.launch {
            graph.library.save(ready.album, ready.plan)
            onSaved()
        }
    }
}
