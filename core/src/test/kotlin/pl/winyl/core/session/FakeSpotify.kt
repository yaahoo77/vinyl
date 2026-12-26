package pl.winyl.core.session

import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.core.Track

const val PHONE = "phone"
const val SPEAKER = "speaker"
const val USER_VOLUME = 84
const val QUIET = 30

/** Udaje Spotify razem z odtwarzaniem w czasie, opóźnieniami i tym, co użytkownik robi w samym Spotify. */
internal class FakeSpotify(private val time: FakeTime, catalog: List<Track>) : SpotifyPlayer {
    private val tracksByUri = catalog.associateBy { it.uri }

    /** Co Spotify zagra po ostatnim utworze listy; pusto = zatrzyma się. */
    var autoplay: List<Track> = emptyList()
    var autoplayDelayMs = 0L
    var relinked: Map<String, Track> = emptyMap()
    var crossfadeMs = 0L
    var volumeStep = 1

    /** Kolejność utworów po włączeniu losowania. */
    var shuffle: (List<Track>) -> List<Track> = { it.reversed() }

    var commandLatencyMs: () -> Long = { 100 }
    var readLatencyMs: () -> Long = { 100 }
    /** Tyle czasu po zmianie Spotify zgłasza jeszcze stary stan. */
    var reportLagMs = 0L
    var readError: SpotifyException? = null
    var commandError: (Command) -> SpotifyException? = { null }

    val commands = mutableListOf<Command>()
    var reads = 0
        private set

    private data class World(
        val sinceMs: Long,
        /** Lista z polecenia play; [queue] to kolejność, w jakiej naprawdę gra. */
        val list: List<Track> = emptyList(),
        val queue: List<Track> = emptyList(),
        val offsetMs: Long = 0,
        val isPlaying: Boolean = false,
        val isShuffling: Boolean = false,
        val isRepeating: Boolean = false,
        val activeDevice: String? = PHONE,
        val devices: List<Device> = listOf(device(PHONE), device(SPEAKER)),
    )

    private val history = mutableListOf(World(sinceMs = Long.MIN_VALUE / 2))
    private val world get() = history.last()

    val isPlaying: Boolean get() = playbackIn(world)?.isPlaying == true
    val playing: Track? get() = playbackIn(world)?.takeIf { it.isPlaying }?.track
    val progressMs: Long get() = playbackIn(world)?.progressMs ?: 0
    fun volumeOf(deviceId: String) = world.devices.first { it.id == deviceId }.volumePercent

    override suspend fun devices(): List<Device> {
        execute(Command.FindDevice("", 0)) {}
        return world.devices.map { it.copy(isActive = it.id == world.activeDevice) }
    }

    override suspend fun state(): PlaybackState? {
        reads++
        time.sleep(readLatencyMs() / 2)
        val error = readError
        val playback = playbackIn(history.last { it.sinceMs <= time.nowMs - reportLagMs })
        time.sleep(readLatencyMs() / 2)
        if (error != null) throw error
        return playback
    }

    override suspend fun play(deviceId: String, trackUris: List<String>, positionMs: Long) =
        execute(Command.Play(deviceId, trackUris, positionMs)) {
            userPlays(trackUris.map(tracksByUri::getValue), positionMs, deviceId)
        }

    override suspend fun resume(deviceId: String) = execute(Command.Resume(deviceId)) { userResumes() }
    override suspend fun pause(deviceId: String) = execute(Command.Pause(deviceId)) { userPauses() }
    override suspend fun seek(deviceId: String, positionMs: Long) = error("Etap 1 nie przewija")
    override suspend fun setVolume(deviceId: String, percent: Int) =
        execute(Command.SetVolume(deviceId, percent)) { userSetsVolume(deviceId, (percent + volumeStep - 1) / volumeStep * volumeStep) }

    override suspend fun disableShuffle(deviceId: String) = execute(Command.DisableShuffle(deviceId)) {
        requireActive(deviceId)
        userShuffles(false)
    }

    override suspend fun disableRepeat(deviceId: String) = execute(Command.DisableRepeat(deviceId)) {
        requireActive(deviceId)
        userRepeats(false)
    }

    private fun requireActive(deviceId: String) {
        if (world.activeDevice != deviceId) throw SpotifyException.DeviceUnavailable()
    }

    private suspend fun execute(command: Command, change: () -> Unit) {
        if (command !is Command.FindDevice) commands += command
        val latency = commandLatencyMs()
        time.sleep(latency / 2)
        commandError(command)?.let { throw it }
        change()
        time.sleep(latency / 2)
    }

    fun userPlays(tracks: List<Track>, positionMs: Long = 0, deviceId: String = PHONE) = change {
        val queue = if (isShuffling) shuffle(tracks) else tracks
        copy(
            list = tracks,
            queue = queue,
            offsetMs = positionMs.coerceAtMost(queue.first().durationMs - 1),
            isPlaying = true,
            activeDevice = deviceId,
        )
    }

    /** Bieżący utwór gra dalej, zmienia się tylko to, co po nim. */
    fun userShuffles(isOn: Boolean) = change {
        val (index, progressMs) = locate(offsetMs) ?: return@change copy(isShuffling = isOn)
        val current = queue[index]
        val rest = if (isOn) shuffle(list - current) else list.drop(list.indexOf(current) + 1)
        copy(queue = listOf(current) + rest, offsetMs = progressMs, isShuffling = isOn)
    }

    fun userRepeats(isOn: Boolean) = change { copy(isRepeating = isOn) }
    fun userPauses() = change { copy(isPlaying = false) }
    fun userResumes() = change { copy(isPlaying = true) }
    fun userSeeksBy(ms: Long) = change { copy(offsetMs = offsetMs + ms) }
    fun userSwitchesTo(deviceId: String?) = change { copy(activeDevice = deviceId) }
    fun userSetsVolume(deviceId: String, percent: Int) = changeDevice(deviceId) { it.copy(volumePercent = percent) }
    fun changeDevice(deviceId: String, change: (Device) -> Device) =
        change { copy(devices = devices.map { if (it.id == deviceId) change(it) else it }) }
    fun removeDevice(deviceId: String) = change { copy(devices = devices.filter { it.id != deviceId }) }

    private fun change(change: World.() -> World) {
        val current = world
        val isStillPlaying = playbackIn(current)?.isPlaying == true
        val hasFinished = current.isPlaying && !isStillPlaying
        val now = current.copy(
            sinceMs = time.nowMs,
            offsetMs = if (hasFinished) 0 else current.offsetAt(time.nowMs),
            isPlaying = isStillPlaying,
        )
        history += now.change()
    }

    private fun World.offsetAt(nowMs: Long): Long {
        val offset = if (isPlaying) offsetMs + nowMs - sinceMs else offsetMs
        return if (isRepeating && queue.isNotEmpty()) offset % queue.sumOf { it.durationMs - crossfadeMs } else offset
    }

    /** Numer utworu w kolejce i miejsce w nim; null po jej końcu. */
    private fun World.locate(offsetMs: Long): Pair<Int, Long>? {
        var offset = offsetMs
        for ((index, track) in queue.withIndex()) {
            val length = track.durationMs - crossfadeMs
            if (offset < length) return index to offset
            offset -= length
        }
        return null
    }

    private fun playbackIn(world: World): PlaybackState? {
        val deviceId = world.activeDevice ?: return null
        val device = world.devices.firstOrNull { it.id == deviceId }?.copy(isActive = true) ?: return null
        fun playback(isPlaying: Boolean, track: Track?, progressMs: Long) =
            PlaybackState(device, isPlaying, track, progressMs, world.isShuffling, world.isRepeating)

        if (world.queue.isEmpty()) return playback(false, null, 0)
        val total = world.offsetAt(time.nowMs)
        world.locate(total)?.let { (index, progressMs) ->
            val track = world.queue[index]
            return playback(world.isPlaying, relinked[track.uri] ?: track, progressMs)
        }
        var offset = total - world.queue.sumOf { it.durationMs - crossfadeMs } - autoplayDelayMs
        if (offset >= 0) {
            for (track in autoplay) {
                if (offset < track.durationMs) return playback(world.isPlaying, track, offset)
                offset -= track.durationMs
            }
        }
        return playback(false, world.queue.first(), 0)
    }

    private companion object {
        fun device(id: String) = Device(
            id = id, name = id, type = "", isActive = false, isRestricted = false,
            volumePercent = USER_VOLUME, supportsVolume = true,
        )
    }
}
