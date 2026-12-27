package pl.winyl.playback

import kotlinx.coroutines.delay
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.spotify.LocalSpotify
import pl.winyl.spotify.LocalState

/**
 * Udaje aplikację Spotify na telefonie razem z tym, co psuło synchronizację: utwór ładuje się przez [loadMs] i zawsze
 * rusza od zera, a przewinięcie w tym czasie przepada.
 */
class FakeLocalSpotify(
    private val nowMs: () -> Long = { 0 },
    private val albums: List<Album> = emptyList(),
    var canWake: Boolean = false,
    private val loadMs: Long = 700,
    /** Użytkownik zgodzi się na sterowanie, gdy Spotify o to zapyta. */
    private val willAgree: Boolean = false,
) : LocalSpotify {
    val calls = mutableListOf<String>()
    override var volumePercent = 80

    private var queue = emptyList<Track>()
    private var startsAtMs = 0L
    private var pausedAtMs: Long? = null

    /** Utwór i miejsce w nim; null, gdy nic nie było włączone albo lista się skończyła. */
    val playing: Pair<Track, Long>?
        get() {
            var offset = ((pausedAtMs ?: nowMs()) - startsAtMs).coerceAtLeast(0)
            for (track in queue) {
                if (offset < track.durationMs) return track to offset
                offset -= track.durationMs
            }
            return null
        }
    val isPlaying get() = pausedAtMs == null && playing != null

    override suspend fun wake(askUser: Boolean): Boolean {
        delay(50)
        if (askUser) {
            calls += "ask"
            canWake = canWake || willAgree
        }
        return canWake
    }

    override suspend fun becomeActive() {
        calls += "active"
    }

    override suspend fun playAlbum(albumUri: String, trackIndex: Int) =
        load("album $trackIndex", albums.first { it.uri == albumUri }.tracks.drop(trackIndex))

    override suspend fun playTrack(trackUri: String) =
        load("track $trackUri", albums.flatMap { it.tracks }.filter { it.uri == trackUri }.take(1))

    private suspend fun load(call: String, tracks: List<Track>) {
        delay(50)
        calls += call
        queue = tracks
        startsAtMs = nowMs() + loadMs
        pausedAtMs = null
    }

    override suspend fun resume() {
        delay(50)
        calls += "resume"
        startsAtMs += nowMs() - (pausedAtMs ?: nowMs())
        pausedAtMs = null
    }

    override suspend fun pause() {
        delay(50)
        calls += "pause"
        if (pausedAtMs == null) pausedAtMs = nowMs()
    }

    override suspend fun seekTo(positionMs: Long) {
        delay(50)
        calls += "seek"
        if (nowMs() >= startsAtMs) startsAtMs += (playing?.second ?: return) - positionMs
    }

    override suspend fun disableShuffle() {
        calls += "shuffle off"
    }

    override suspend fun disableRepeat() {
        calls += "repeat off"
    }

    override suspend fun state(): LocalState? {
        delay(20)
        if (!canWake) return null
        val playing = playing
        return LocalState(playing?.first, isPlaying, playing?.second ?: 0, isShuffling = false, isRepeating = false)
    }

    override fun release() = Unit
}
