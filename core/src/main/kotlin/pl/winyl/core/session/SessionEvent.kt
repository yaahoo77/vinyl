package pl.winyl.core.session

import pl.winyl.core.Album
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException

internal sealed interface SessionEvent {
    data class Start(
        val selection: Selection,
        val trackIndex: Int,
        val positionMs: Long,
        val volumePercent: Int,
    ) : SessionEvent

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

    /** [previous] ma tylko ściszenie na czas sesji: to głośność do przywrócenia. */
    data class SetVolume(override val deviceId: String, val percent: Int, val previous: Int? = null) : Command
    data class Play(override val deviceId: String, val trackUris: List<String>, val positionMs: Long) : Command
    data class Pause(override val deviceId: String) : Command
    data class Resume(override val deviceId: String) : Command
}

/** Strona grała wystarczająco długo, by wpisać ją do historii. Najwyżej raz na odsłuch strony. */
internal data class SideListened(val album: Album, val side: Side) : SessionEffect
