package pl.winyl.core.session

import pl.winyl.core.Album
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException

internal sealed interface SessionEvent {
    /** Pierwsze zdarzenie po uruchomieniu; poprzedni proces mógł zginąć w trakcie sesji. */
    data object Launched : SessionEvent
    data class Start(
        val selection: Selection,
        val trackIndex: Int,
        val positionMs: Long,
        val volumePercent: Int,
        /** Kiedy płyta była w podanym miejscu, jeśli kręci się dalej; null, gdy start nie ma jej doganiać. */
        val movingSinceMs: Long? = null,
    ) : SessionEvent

    /** Nowa głośność na resztę sesji. */
    data class ChangeVolume(val percent: Int) : SessionEvent
    data object Pause : SessionEvent
    data object Resume : SessionEvent
    data object End : SessionEvent

    /** Minął czas do następnego odczytu. */
    data object ReadDue : SessionEvent
    data class StateRead(val playback: PlaybackState?, val sentAtMs: Long) : SessionEvent
    data class ReadFailed(val error: SpotifyException, val sentAtMs: Long) : SessionEvent

    /** Odpowiedź na [Command.FindDevice]; null, gdy Spotify nie zna tego urządzenia. */
    data class DeviceFound(val device: Device?) : SessionEvent
    data object CommandDone : SessionEvent
    data class CommandFailed(val error: SpotifyException) : SessionEvent
}

internal sealed interface SessionEffect

internal sealed interface Command : SessionEffect {
    val deviceId: String

    /** Głośność zapamiętana przez UI bywa nieaktualna, więc urządzenie jest odczytywane tuż przed startem. */
    data class FindDevice(override val deviceId: String, val volumePercent: Int) : Command

    /** Bez tego ustawienia strona też zagra, więc odmowa nie przerywa startu. */
    sealed interface Setting : Command

    /** [previous] ma tylko ściszenie na czas sesji: to głośność do przywrócenia. */
    data class SetVolume(override val deviceId: String, val percent: Int, val previous: Int? = null) : Setting
    data class DisableShuffle(override val deviceId: String) : Setting
    data class DisableRepeat(override val deviceId: String) : Setting

    /** [isRetry]: ponowione, bo losowanie zaczęło stronę od złego utworu. Trzeciej próby nie ma. */
    data class Play(
        override val deviceId: String,
        val trackUris: List<String>,
        val positionMs: Long,
        val isRetry: Boolean = false,
    ) : Command
    data class Pause(override val deviceId: String) : Command
    data class Resume(override val deviceId: String) : Command
}

/** Do zapisania, zanim wyjdzie polecenie z tego samego kroku; null kasuje wpis. */
internal data class SaveVolume(val volume: SavedVolume?) : SessionEffect

/** Strona grała wystarczająco długo, by wpisać ją do historii. Najwyżej raz na odsłuch strony. */
internal data class SideListened(val album: Album, val side: Side) : SessionEffect
