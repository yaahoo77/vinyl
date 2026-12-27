package pl.winyl.spotify

import kotlin.math.abs
import kotlinx.coroutines.delay
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyPlayer

/**
 * Web API pilnujące, żeby Spotify na tym telefonie grało od miejsca, o które prosimy. Aplikacja na Androidzie
 * potrafi zacząć utwór od zera, a Web API podaje wtedy dalej miejsce z polecenia, nie prawdziwe.
 */
class PhonePlayer(
    private val api: SpotifyPlayer,
    private val local: LocalSpotify,
    private val isThisPhone: () -> Boolean,
) : SpotifyPlayer by api {
    /** Zaraz po starcie różnica to błąd Spotify. Później mógł przewinąć użytkownik, a serwer jeszcze o tym nie wie. */
    @Volatile
    private var isSuspicious = false

    override suspend fun play(deviceId: String, trackUris: List<String>, positionMs: Long) {
        api.play(deviceId, trackUris, positionMs)
        isSuspicious = true
        if (isThisPhone()) local.wake(limitMs = 3_000)
    }

    override suspend fun state(): PlaybackState? {
        val state = api.state() ?: return null
        if (state.isPlaying && isThisPhone()) align(state)
        return state
    }

    private suspend fun align(state: PlaybackState) {
        val track = state.track ?: return
        var expectedMs = state.progressMs
        repeat(ATTEMPTS) {
            val place = local.place() ?: return
            // Spotify podmienia czasem utwór na to samo nagranie z innym adresem.
            val isSameTrack = place.trackUri == track.uri || abs(place.durationMs - track.durationMs) < SAME_LENGTH_MS
            if (!isSameTrack) return
            val isApart = abs(place.positionMs - expectedMs) > TOLERANCE_MS
            val mustSeek = isApart && isSuspicious
            isSuspicious = isApart
            if (!mustSeek || expectedMs > track.durationMs - TOLERANCE_MS) return
            local.seekTo(expectedMs)
            delay(SEEK_MS)
            expectedMs += SEEK_MS
        }
    }

    private companion object {
        const val ATTEMPTS = 3
        const val TOLERANCE_MS = 2_000L
        const val SAME_LENGTH_MS = 1_500L

        /** Tyle Spotify potrzebuje, żeby pokazać nowe miejsce. */
        const val SEEK_MS = 700L
    }
}
