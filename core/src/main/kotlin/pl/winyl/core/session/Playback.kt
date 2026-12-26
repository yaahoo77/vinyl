package pl.winyl.core.session

import kotlin.math.abs
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.Track

/** Relinking podmienia URI, a czasem o ułamki sekund także długość nagrania. */
private const val SAME_TRACK_MS = 2_000L

/** Mniejszych przesunięć nie da się odróżnić od opóźnień sieci i buforowania. */
private const val SEEK_TOLERANCE_MS = 5_000L

/** Po naszym play miejsce nie może być wcześniejsze niż zadane; jeśli jest, Spotify zgłasza jeszcze stary stan. */
internal const val START_TOLERANCE_MS = 1_000L

/** Najdłuższe przenikanie w ustawieniach Spotify: o tyle wcześniej może wejść każdy następny utwór. */
private const val CROSSFADE_MS = 12_000L

/** Tyle przed wyliczonym końcem strony Spotify mogło już skończyć ostatni utwór. */
internal const val END_TOLERANCE_MS = SEEK_TOLERANCE_MS + CROSSFADE_MS

/** O tyle koniec strony może się opóźnić, gdy Spotify buforowało, a my nie mieliśmy odczytów. */
internal const val LATE_END_MS = 60_000L

internal fun Track.isSameAs(other: Track): Boolean =
    uri == other.uri ||
        title.trim().equals(other.title.trim(), ignoreCase = true) && abs(durationMs - other.durationMs) <= SAME_TRACK_MS

internal fun PlaybackState?.isElsewhere(deviceId: String): Boolean = this?.device != null && device.id != deviceId

/** Czy to, co gra, zaczęło się mniej więcej wtedy, gdy skończyła się strona. */
internal fun PlaybackState.startedAround(sideEndMs: Long, nowMs: Long): Boolean =
    nowMs - progressMs in sideEndMs - END_TOLERANCE_MS..sideEndMs + LATE_END_MS

internal val SessionState.Active.endsAtMs: Long get() = measuredAtMs + selection.side.durationMs - offsetMs

/**
 * Miejsce na stronie, jeśli odczyt jest naturalnym dalszym ciągiem tego stanu; null, gdy gra co innego
 * albo ktoś przewinął. Odczyt może być w tyle za zegarem (Spotify buforuje), ale nie może się cofnąć
 * ani wyprzedzić zegara o więcej niż przenikanie na każdej mijanej granicy utworów.
 */
internal fun SessionState.Active.continuedBy(
    playback: PlaybackState?,
    nowMs: Long,
    backwardMs: Long = SEEK_TOLERANCE_MS,
): Long? {
    val expected = offsetMs + nowMs - measuredAtMs
    val currentTrack = selection.side.positionAt(offsetMs).trackIndex
    return candidates(playback)
        .filter { (index, offset) ->
            val crossfades = (index - currentTrack).coerceAtLeast(0) * CROSSFADE_MS
            offset in offsetMs - backwardMs..expected + SEEK_TOLERANCE_MS + crossfades
        }
        .minByOrNull { (_, offset) -> abs(offset - expected) }
        ?.value
}

/**
 * Miejsce, w którym strona dalej stoi, albo null, gdy ktoś je zmienił. Po dłuższej pauzie Spotify potrafi
 * zgłaszać brak odtwarzania; to nie jest ręczna zmiana.
 */
internal fun SessionState.Active.pausedIn(playback: PlaybackState?): Long? =
    if (playback?.track == null) offsetMs
    else candidates(playback).map { it.value }.firstOrNull { abs(it - offsetMs) <= SEEK_TOLERANCE_MS }

internal fun SessionState.Active.changeSeenIn(playback: PlaybackState?): ManualChange = when {
    playback.isElsewhere(selection.deviceId) -> ManualChange.OTHER_DEVICE
    playback == null || playback.track == null && !playback.isPlaying -> ManualChange.STOPPED
    candidates(playback).none() -> ManualChange.OTHER_MUSIC
    mode == Mode.PLAYING && !playback.isPlaying -> ManualChange.STOPPED
    else -> ManualChange.SEEKED
}

/** Ten sam utwór może być na stronie dwa razy, stąd lista par (indeks utworu, miejsce na stronie). */
private fun SessionState.Active.candidates(playback: PlaybackState?): List<IndexedValue<Long>> {
    val playing = playback?.track ?: return emptyList()
    return selection.side.tracks.withIndex()
        .filter { (_, track) -> track.isSameAs(playing) }
        .map { (index, track) ->
            IndexedValue(index, selection.side.startOf(index) + playback.progressMs.coerceAtMost(track.durationMs))
        }
}

/** Głośność urządzenia ściszonego na czas sesji. */
internal data class LoweredVolume(
    val saved: SavedVolume,
    /** Głośność zgłoszona po naszym poleceniu. Null: jeszcze nie widać, że urządzenie się ściszyło. */
    val applied: Int? = null,
) {
    /** Null, gdy użytkownik sam zmienił głośność: wtedy jej nie przywracamy. */
    fun observe(device: Device?): LoweredVolume? {
        val volume = saved.volumeOn(device) ?: return this
        return when {
            applied != null -> takeIf { abs(volume - applied) <= UNCHANGED_PERCENT }
            volume.isCloseTo(saved.loweredPercent) -> copy(applied = volume)
            else -> this
        }
    }

    fun restore(): Command.SetVolume? = applied?.let { saved.restore() }

    private companion object {
        const val UNCHANGED_PERCENT = 2
    }
}

internal fun SavedVolume.restore() = Command.SetVolume(deviceId, previousPercent)

/** Null, gdy odczyt nic nie mówi o głośności tego urządzenia. */
internal fun SavedVolume.volumeOn(device: Device?): Int? = device?.takeIf { it.id == deviceId }?.volumePercent

/** Telefony mają zwykle 15 stopni głośności, więc zgłaszają wartość zaokrągloną do ok. 7%. */
internal const val SAME_VOLUME_PERCENT = 7

internal fun Int.isCloseTo(percent: Int): Boolean = abs(this - percent) <= SAME_VOLUME_PERCENT
