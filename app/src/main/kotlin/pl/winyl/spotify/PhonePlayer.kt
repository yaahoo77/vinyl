package pl.winyl.spotify

import kotlin.math.abs
import kotlinx.coroutines.delay
import pl.winyl.Journal
import pl.winyl.core.Album
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.core.Track
import pl.winyl.core.session.SPOTIFY_START_DELAY_MS

/**
 * Na tym telefonie steruje aplikacją Spotify bezpośrednio ([local]), a na innych urządzeniach przez Web API ([api]).
 * Serwery Spotify nie wiedzą, co naprawdę robi telefon: nie widzą go, gdy Spotify śpi, i potrafią podawać miejsce
 * z polecenia, chociaż utwór zaczął się od zera.
 *
 * Aplikacja nie przyjmuje listy utworów, więc gra album ([album]) od wybranego utworu, a końca strony pilnuje sesja.
 */
class PhonePlayer(
    private val api: SpotifyPlayer,
    private val local: LocalSpotify,
    private val isThisPhone: () -> Boolean,
    private val album: () -> Album?,
    private val nowMs: () -> Long,
) : SpotifyPlayer {
    /** Null, dopóki nic nie puszczono. Sesja zaczęta przez Web API musi się przez nie skończyć. */
    @Volatile
    private var isLocal: Boolean? = null
    private var side = emptyList<String>()
    private var lastPlayed: String? = null
    private var lastLogged = ""

    override suspend fun devices(): List<Device> =
        if (isThisPhone() && local.wake()) listOf(phone()) else api.devices()

    override suspend fun state(): PlaybackState? {
        if (isLocal == false || !isThisPhone() && isLocal == null) return api.state()
        if (!local.wake()) return if (isLocal == true) null else api.state()
        val state = local.state() ?: return null
        log(state)
        if (isLocal == true && state.isPlaying) keepOrder(state)
        return PlaybackState(
            device = phone(),
            isPlaying = state.isPlaying,
            track = state.track,
            progressMs = state.positionMs,
            isShuffling = state.isShuffling,
            isRepeating = state.isRepeating,
        )
    }

    override suspend fun play(deviceId: String, trackUris: List<String>, positionMs: Long) {
        val sentAtMs = nowMs()
        isLocal = deviceId == PHONE_ID
        if (deviceId != PHONE_ID) {
            api.play(deviceId, trackUris, positionMs)
            if (isThisPhone()) seekOnServer(deviceId) { positionMs - SPOTIFY_START_DELAY_MS + nowMs() - sentAtMs }
            return
        }
        if (!local.wake()) throw SpotifyException.DeviceUnavailable()
        side = trackUris
        start(trackUris.first())
        // Sesja prosi o miejsce, w którym igła będzie po typowym opóźnieniu startu. Tu widać, kiedy naprawdę ruszyło.
        align { positionMs - SPOTIFY_START_DELAY_MS + nowMs() - sentAtMs }
    }

    override suspend fun resume(deviceId: String) =
        if (deviceId == PHONE_ID) command { local.resume() } else api.resume(deviceId)

    override suspend fun pause(deviceId: String) =
        if (deviceId == PHONE_ID) command { local.pause() } else api.pause(deviceId)

    override suspend fun seek(deviceId: String, positionMs: Long) =
        if (deviceId == PHONE_ID) command { local.seekTo(positionMs) } else api.seek(deviceId, positionMs)

    override suspend fun disableShuffle(deviceId: String) =
        if (deviceId == PHONE_ID) command { local.disableShuffle() } else api.disableShuffle(deviceId)

    override suspend fun disableRepeat(deviceId: String) =
        if (deviceId == PHONE_ID) command { local.disableRepeat() } else api.disableRepeat(deviceId)

    override suspend fun setVolume(deviceId: String, percent: Int) {
        if (deviceId == PHONE_ID) local.volumePercent = percent else api.setVolume(deviceId, percent)
    }

    private suspend fun command(send: suspend () -> Unit) {
        if (!local.wake()) throw SpotifyException.DeviceUnavailable()
        send()
    }

    private suspend fun start(trackUri: String) {
        val album = album()
        val index = album?.tracks?.indexOfFirst { it.uri == trackUri } ?: -1
        val track = album?.tracks?.getOrNull(index)
        lastPlayed = trackUri
        if (album != null && track != null) {
            local.playAlbum(album.uri, index)
            if (waitFor(track)) return
        }
        local.playTrack(trackUri)
        if (!waitFor(track ?: Track(trackUri, "", 0))) throw SpotifyException.DeviceUnavailable()
    }

    /** Zapas na wypadek, gdy Spotify nie dało się obudzić: na telefonie Web API zaczyna utwór od zera. */
    private suspend fun seekOnServer(deviceId: String, expectedMs: () -> Long) {
        delay(SERVER_START_MS)
        try {
            api.seek(deviceId, expectedMs())
        } catch (e: SpotifyException) {
            Journal.add("przewijanie przez serwer: ${e.message}")
        }
    }

    private suspend fun waitFor(track: Track): Boolean {
        repeat((START_LIMIT_MS / POLL_MS).toInt()) {
            val state = local.state()
            if (state?.track?.isSameAs(track) == true) {
                if (state.isPlaying) return true
                local.resume()
            }
            delay(POLL_MS)
        }
        return false
    }

    private suspend fun align(expectedMs: () -> Long) {
        repeat(SEEK_ATTEMPTS) {
            val state = local.state() ?: return
            val end = (state.track ?: return).durationMs - TOLERANCE_MS
            if (abs(state.positionMs - expectedMs()) <= TOLERANCE_MS || expectedMs() !in 0..end) return
            local.seekTo(expectedMs())
            delay(SEEK_MS)
        }
    }

    /** Strona nie musi iść w kolejności albumu, a Spotify gra album po kolei. */
    private suspend fun keepOrder(state: LocalState) {
        val playing = state.track ?: return
        val tracks = album()?.tracks ?: return
        val index = tracks.indexOfFirst { it.isSameAs(playing) }
        val previous = tracks.getOrNull(index - 1)?.uri
        val expected = side.getOrNull(side.indexOf(lastPlayed) + 1)
        val hasMovedOn = previous != null && previous == lastPlayed && state.positionMs < JUST_STARTED_MS
        when {
            index < 0 -> return
            hasMovedOn && expected != null && expected != tracks[index].uri -> start(expected)
            tracks[index].uri in side -> lastPlayed = tracks[index].uri
        }
    }

    private fun phone() = Device(
        id = PHONE_ID,
        name = "Ten telefon",
        type = "Smartphone",
        isActive = true,
        isRestricted = false,
        volumePercent = local.volumePercent,
        supportsVolume = true,
    )

    private fun log(state: LocalState) {
        val line = "${if (state.isPlaying) "gra" else "stoi"} ${state.track?.title}"
        if (line != lastLogged) Journal.add("Spotify $line od ${state.positionMs / 1_000} s")
        lastLogged = line
    }

    companion object {
        const val PHONE_ID = "ten-telefon"
        private const val START_LIMIT_MS = 6_000L
        private const val POLL_MS = 250L
        private const val SERVER_START_MS = 1_500L
        private const val SEEK_ATTEMPTS = 5
        private const val TOLERANCE_MS = 500L
        private const val JUST_STARTED_MS = 15_000L

        /** Tyle Spotify potrzebuje, żeby pokazać nowe miejsce. */
        private const val SEEK_MS = 500L
    }
}

/** Spotify podmienia czasem utwór na to samo nagranie z innym adresem. */
private fun Track.isSameAs(other: Track) =
    uri == other.uri || title.equals(other.title, ignoreCase = true) && abs(durationMs - other.durationMs) < 2_000
