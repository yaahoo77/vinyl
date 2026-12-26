package pl.winyl.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.winyl.Graph
import pl.winyl.core.SpotifyException
import pl.winyl.spotify.toProblem

class SearchModel(private val graph: Graph) : ViewModel() {
    /** Stan Compose, a nie Flow: pole tekstowe gubi znaki, gdy jego treść wraca z opóźnieniem. */
    var query by mutableStateOf("")

    private val found = MutableStateFlow<SearchState>(SearchState.Idle)
    private var search: Job? = null
    private var lastQuery = ""

    val state: StateFlow<SearchState> = combine(found, graph.library.records) { found, records ->
        if (found is SearchState.Results) found.copy(owned = records.mapTo(mutableSetOf()) { it.album.id }) else found
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchState.Idle)

    init {
        viewModelScope.launch {
            graph.login.connected.collect {
                if ((found.value as? SearchState.Failed)?.problem == Problem.LoginRequired) search()
            }
        }
    }

    /** Przy pustym polu powtarza ostatnie wyszukiwanie. */
    fun search() {
        val text = query.trim().ifEmpty { lastQuery }
        if (text.isEmpty()) return
        query = text
        lastQuery = text
        search?.cancel()
        found.value = SearchState.Loading
        search = viewModelScope.launch {
            found.value = try {
                SearchState.Results(graph.spotify.searchAlbums(text), owned = emptySet())
            } catch (e: SpotifyException) {
                SearchState.Failed(e.toProblem())
            }
        }
    }
}
