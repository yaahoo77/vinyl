package pl.winyl.core.session

import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException

/** Strona płyty wybrana do odtwarzania i urządzenie Spotify, na którym ma grać. */
data class Selection(
    val album: Album,
    val sides: List<Side>,
    val sideIndex: Int,
    val deviceId: String,
) {
    val side: Side get() = sides[sideIndex]

    /** Null po ostatniej stronie. */
    val nextSide: Selection? get() = if (sideIndex < sides.lastIndex) copy(sideIndex = sideIndex + 1) else null
}

data class TrackPosition(val trackIndex: Int, val positionMs: Long)

/** Stan dla UI. */
sealed interface SessionState {
    val selection: Selection?

    data object Idle : SessionState {
        override val selection: Selection? get() = null
    }

    /**
     * [offsetMs] to miejsce na stronie (licząc od początku jej pierwszego utworu) w chwili [measuredAtMs]
     * zegara sesji. Między odczytami bieżące miejsce liczy [positionAt].
     */
    data class Active(
        override val selection: Selection,
        val mode: Mode,
        val offsetMs: Long,
        val measuredAtMs: Long,
        /** Ostatni nieudany odczyt lub polecenie, np. brak sieci. Znika po następnym udanym odczycie. */
        val problem: SpotifyException? = null,
    ) : SessionState {
        fun offsetAt(nowMs: Long): Long =
            if (mode == Mode.PLAYING) (offsetMs + nowMs - measuredAtMs).coerceAtMost(selection.side.durationMs) else offsetMs

        fun positionAt(nowMs: Long): TrackPosition = selection.side.positionAt(offsetAt(nowMs))
    }

    data class SideFinished(override val selection: Selection) : SessionState

    data class Ended(override val selection: Selection, val reason: EndReason) : SessionState
}

enum class Mode { STARTING, PLAYING, PAUSED }

sealed interface EndReason {
    data object ByUser : EndReason

    /** Użytkownik przejął sterowanie w Spotify. */
    data class HandedOver(val change: ManualChange) : EndReason

    /** Spotify przyjęło polecenie, ale nie zaczęło grać wybranej strony. */
    data object NotStarted : EndReason
    data class Failed(val error: SpotifyException) : EndReason
}

enum class ManualChange { STOPPED, OTHER_MUSIC, SEEKED, OTHER_DEVICE }

internal fun Side.startOf(trackIndex: Int): Long = tracks.take(trackIndex).sumOf { it.durationMs }

internal fun Side.positionAt(offsetMs: Long): TrackPosition {
    var start = 0L
    for (index in 0 until tracks.lastIndex) {
        val end = start + tracks[index].durationMs
        if (offsetMs < end) return TrackPosition(index, offsetMs - start)
        start = end
    }
    return TrackPosition(tracks.lastIndex, (offsetMs - start).coerceAtMost(tracks.last().durationMs))
}
