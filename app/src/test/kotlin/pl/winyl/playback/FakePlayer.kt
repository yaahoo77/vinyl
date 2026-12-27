package pl.winyl.playback

import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.core.Track
import pl.winyl.spotify.LocalPlace
import pl.winyl.spotify.LocalSpotify

fun device(id: String, name: String, type: String = "Smartphone") = Device(
    id = id, name = name, type = type, isActive = true, isRestricted = false, volumePercent = 80, supportsVolume = true,
)

/** Odtwarza jeden utwór naraz i od razu; dokładniejszą symulację Spotify mają testy modułu core. */
class FakePlayer(private val nowMs: () -> Long = { 0 }, private val tracks: List<Track> = emptyList()) : SpotifyPlayer {
    var devices = listOf(device("p", "Mój telefon"))
    var onDevices: (calls: Int) -> Unit = {}
    var error: SpotifyException? = null
    val calls = mutableListOf<String>()

    private var deviceCalls = 0
    private var volume = 80
    private var queue = emptyList<Track>()
    private var startedAtMs = 0L
    private var pausedAtMs: Long? = null

    override suspend fun devices(): List<Device> {
        error?.let { throw it }
        onDevices(++deviceCalls)
        return devices
    }

    override suspend fun state(): PlaybackState? {
        error?.let { throw it }
        var offset = (pausedAtMs ?: nowMs()) - startedAtMs
        val device = devices.firstOrNull()?.copy(volumePercent = volume)
        for (track in queue) {
            if (offset < track.durationMs) return PlaybackState(device, pausedAtMs == null, track, offset)
            offset -= track.durationMs
        }
        return PlaybackState(device, false, queue.firstOrNull(), 0)
    }

    override suspend fun play(deviceId: String, trackUris: List<String>, positionMs: Long) = call("play") {
        queue = trackUris.map { uri -> tracks.first { it.uri == uri } }
        startedAtMs = nowMs() - positionMs
        pausedAtMs = null
    }

    override suspend fun resume(deviceId: String) = call("resume") {
        startedAtMs += nowMs() - (pausedAtMs ?: nowMs())
        pausedAtMs = null
    }

    override suspend fun pause(deviceId: String) = call("pause") { pausedAtMs = nowMs() }
    override suspend fun seek(deviceId: String, positionMs: Long) = error("Etap 1 nie przewija")
    override suspend fun setVolume(deviceId: String, percent: Int) = call("volume $percent") { volume = percent }
    override suspend fun disableShuffle(deviceId: String) = call("shuffle off") {}
    override suspend fun disableRepeat(deviceId: String) = call("repeat off") {}

    private fun call(name: String, change: () -> Unit) {
        error?.let { throw it }
        calls += name
        change()
    }
}

class FakeLocalSpotify(private val canWake: Boolean = false, private val onPlay: () -> Unit = {}) : LocalSpotify {
    val calls = mutableListOf<String>()
    var onPlace: () -> LocalPlace? = { null }

    override suspend fun wake(limitMs: Long) = canWake.also { calls += "wake" }

    override suspend fun becomeActive() {
        calls += "active"
    }

    override suspend fun play(trackUri: String) {
        calls += "play $trackUri"
        onPlay()
    }

    override suspend fun pause() {
        calls += "pause"
    }

    override suspend fun seekTo(positionMs: Long) {
        calls += "seek $positionMs"
    }

    override suspend fun place() = onPlace()

    override fun release() = Unit
}
