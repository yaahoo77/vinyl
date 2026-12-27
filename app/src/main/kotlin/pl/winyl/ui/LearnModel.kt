package pl.winyl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import pl.winyl.Graph
import pl.winyl.data.Record
import pl.winyl.listening.Learning

/** Nauka strony [letter]. Trwa w [Graph.listener], więc wyjście z ekranu jej nie przerywa. */
class LearnModel(private val graph: Graph, private val albumId: String, private val letter: Char) : ViewModel() {
    private val record: StateFlow<Record?> = graph.library.record(albumId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val ui: StateFlow<LearnUi?> = combine(record, graph.listener.learning) { record, learning ->
        record?.let { learnUi(it, letter, learning) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Dopiero po odpowiedzi na pytanie o mikrofon; bez zgody [Graph.listener] pokaże, czego brakuje. */
    fun start() {
        val record = record.value ?: return
        record.sides.find { it.letter == letter }?.let { graph.listener.learn(record.album, it) }
    }

    fun finishSide() = graph.listener.finishSide()

    fun cancel() = graph.listener.stop()

    /** Zakończona nauka nie ma już czego pokazywać, a trwająca zostaje. */
    fun close() {
        if (!graph.listener.isMicOn.value) graph.listener.stop()
    }
}

/** Null, gdy takiej strony nie ma. */
internal fun learnUi(record: Record, letter: Char, learning: Learning?): LearnUi? {
    val side = record.sides.find { it.letter == letter } ?: return null
    val unlearned = record.sides.map { it.letter }.filter { it != letter && it !in record.learned }
    return LearnUi(
        title = record.album.title,
        artist = record.album.artist,
        coverUrl = record.album.coverUrl,
        side = letter,
        expectedMs = side.durationMs,
        state = learning?.takeIf { it.album.id == record.album.id && it.side.letter == letter }?.state ?: LearnState.Ready,
        nextSide = unlearned.firstOrNull { it > letter } ?: unlearned.firstOrNull(),
    )
}
