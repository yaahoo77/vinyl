package pl.winyl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.winyl.Graph
import pl.winyl.core.session.Mode
import pl.winyl.core.session.SessionState
import pl.winyl.data.Record
import pl.winyl.playback.PlayRequest
import pl.winyl.playback.PlaybackSnapshot
import pl.winyl.playback.PlaybackState

/** Start, kolekcja i ekran płyty pokazują te same dane z bazy. */
class LibraryModel(private val graph: Graph) : ViewModel() {
    private val records: StateFlow<List<Record>?> =
        graph.library.records.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    val start: StateFlow<StartUi?> = combine(records, graph.login.state) { records, login ->
        records?.let { startUi(it, login) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    val collection: StateFlow<CollectionUi?> = records.map { it?.let(::collectionUi) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    fun album(id: String): Flow<AlbumUi?> = combine(records, graph.playback.snapshots) { records, snapshot ->
        records?.find { it.album.id == id }?.let { record ->
            AlbumUi(
                album = record.album,
                sides = record.sides,
                playCount = record.plays.size,
                playingUri = snapshot.playingUri(record.album.id),
                learnedSides = record.learned.keys,
            )
        }
    }

    fun request(albumId: String, sideIndex: Int, trackIndex: Int): PlayRequest? =
        records.value?.find { it.album.id == albumId }?.let { PlayRequest(it.album, it.sides, sideIndex, trackIndex) }

    fun delete(albumId: String) {
        viewModelScope.launch { graph.library.delete(albumId) }
    }

    private companion object {
        const val STOP_MS = 5_000L
    }
}

private const val ROW_LENGTH = 20

internal fun startUi(records: List<Record>, login: LoginUi) = StartUi(
    login = login,
    recent = records.filter { it.plays.isNotEmpty() }.sortedByDescending { it.plays.first().atMs }
        .take(ROW_LENGTH).map { it.toItem() },
    albums = records.sortedByDescending { it.addedAtMs }.take(ROW_LENGTH).map { it.toItem() },
    canListen = records.any { it.learned.isNotEmpty() },
)

internal fun collectionUi(records: List<Record>): CollectionUi {
    val byName = Collator.getInstance(Locale.forLanguageTag("pl"))
    return CollectionUi(
        albums = records
            .sortedWith(compareBy<Record, String>(byName) { it.album.artist }.thenBy(byName) { it.album.title })
            .map { it.toItem() },
        history = records.flatMap { record -> record.plays.map { record to it } }
            .sortedByDescending { (_, play) -> play.atMs }
            .map { (record, play) ->
                val album = record.album
                HistoryItem(play.id, album.id, album.title, album.artist, album.coverUrl, play.side, play.atMs)
            },
    )
}

private fun Record.toItem() = AlbumItem(
    id = album.id,
    title = album.title,
    artist = album.artist,
    year = album.year,
    coverUrl = album.coverUrl,
    sideCount = sides.size,
    playCount = plays.size,
    learnedSides = learned.keys.toList(),
)

/** Po adresie, a nie po numerze, bo podział na strony można zmienić w trakcie grania. */
private fun PlaybackSnapshot.playingUri(albumId: String): String? {
    val active = (state as? PlaybackState.InSession)?.session as? SessionState.Active ?: return null
    if (active.mode != Mode.PLAYING || active.selection.album.id != albumId) return null
    return active.selection.side.tracks[active.positionAt(nowMs).trackIndex].uri
}
