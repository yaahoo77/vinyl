package pl.winyl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pl.winyl.Graph
import pl.winyl.core.Side

/** Ręczna poprawka początków utworów; do zapisania zostaje tylko tutaj. */
class BoundariesModel(private val graph: Graph, private val albumId: String, private val letter: Char) : ViewModel() {
    private val mutableUi = MutableStateFlow<BoundariesUi?>(null)
    val ui: StateFlow<BoundariesUi?> = mutableUi.asStateFlow()
    private var side: Side? = null
    private var isSaving = false

    init {
        viewModelScope.launch {
            val record = graph.library.record(albumId).first() ?: return@launch
            val starts = record.learned[letter] ?: return@launch
            side = record.sides.find { it.letter == letter }?.also {
                mutableUi.value = boundariesUi(record.album.title, it, starts)
            }
        }
    }

    fun move(trackIndex: Int, deltaMs: Long) {
        val ui = mutableUi.value ?: return
        val starts = ui.tracks.mapIndexed { index, track ->
            if (index == trackIndex) (track.startMs + deltaMs).coerceIn(track.minMs, track.maxMs) else track.startMs
        }
        show(starts)
    }

    fun reset() {
        val side = side ?: return
        viewModelScope.launch { graph.library.computedTrackStarts(albumId, side)?.let(::show) }
    }

    fun save(onSaved: () -> Unit) {
        val ui = mutableUi.value ?: return
        if (isSaving) return
        isSaving = true
        viewModelScope.launch {
            graph.library.setTrackStarts(albumId, letter, ui.tracks.map { it.startMs })
            onSaved()
        }
    }

    private fun show(starts: List<Long>) {
        val title = mutableUi.value?.title ?: return
        side?.let { mutableUi.value = boundariesUi(title, it, starts) }
    }
}

private const val MIN_TRACK_MS = 1_000L

/** Za ostatnim utworem nie ma już granicy, więc jego początek może się przesunąć najwyżej o minutę. */
private const val LAST_TRACK_ROOM_MS = 60_000L

internal fun boundariesUi(title: String, side: Side, starts: List<Long>) = BoundariesUi(
    title = title,
    side = side.letter,
    tracks = side.tracks.mapIndexed { index, track ->
        val start = starts[index]
        // Nauka mogła zacząć się w środku pierwszego utworu.
        val min = if (index == 0) -track.durationMs else starts[index - 1] + MIN_TRACK_MS
        val max = starts.getOrNull(index + 1)?.minus(MIN_TRACK_MS) ?: (start + LAST_TRACK_ROOM_MS)
        // Wyliczone początki mogą leżeć bliżej siebie niż MIN_TRACK_MS; wtedy zostają, gdzie są.
        BoundaryItem(track.title, start, minOf(min, start), maxOf(max, start))
    },
)
