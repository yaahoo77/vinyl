package pl.winyl.core.session

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track

const val MINUTE = 60_000L

fun track(name: String, minutes: Double) = Track("spotify:track:$name", name, (minutes * MINUTE).toLong())

val SIDE_A = Side('A', listOf(track("a1", 3.0), track("a2", 4.0), track("a3", 3.0)))
val SIDE_B = Side('B', listOf(track("b1", 5.0), track("b2", 2.0)))
val ALBUM = Album("album", "spotify:album:album", "Płyta", "Zespół", "1975", null, SIDE_A.tracks + SIDE_B.tracks)
val OTHER_MUSIC = listOf(track("x1", 3.0), track("x2", 6.0), track("x3", 4.0), track("x4", 30.0))

fun side(index: Int, deviceId: String = PHONE) = Selection(ALBUM, listOf(SIDE_A, SIDE_B), index, deviceId)
fun noNetwork() = SpotifyException.NoNetwork(IOException())

class FakeVolumeMemory(var saved: SavedVolume? = null) : VolumeMemory {
    override fun load() = saved
    override fun save(volume: SavedVolume?) {
        saved = volume
    }
}

/** Runner podłączony do udawanego Spotify. */
internal class Fixture(saved: SavedVolume? = null) {
    val time = FakeTime()
    val spotify = FakeSpotify(time, ALBUM.tracks + OTHER_MUSIC)
    val memory = FakeVolumeMemory(saved)
    val listened = mutableListOf<Char>()

    /** Kolejne wartości isBusy, które zobaczyłaby usługa Androida. */
    val busyChanges = mutableListOf<Boolean>()
    lateinit var scope: CoroutineScope
        private set
    lateinit var runner: SessionRunner
        private set

    init {
        launchProcess()
    }

    private fun launchProcess() {
        scope = CoroutineScope(time + Job())
        runner = SessionRunner(scope, spotify, memory, { time.nowMs }, time::sleep) { _, side ->
            listened += side.letter
        }
        // Bez dyspozytora, żeby widzieć każdą wartość dokładnie w chwili zmiany.
        scope.launch(Dispatchers.Unconfined) { runner.isBusy.collect { busyChanges += it } }
    }

    /** System zabija proces bez ostrzeżenia, a użytkownik po chwili uruchamia aplikację od nowa. */
    fun restartProcess(meanwhile: () -> Unit = {}) {
        scope.cancel()
        meanwhile()
        advance(10_000)
        launchProcess()
    }

    val state get() = runner.state.value
    val active get() = state as SessionState.Active
    val commands get() = spotify.commands.toList()

    fun advance(ms: Long) = time.advance(ms)

    fun startSide(
        index: Int = 0,
        trackIndex: Int = 0,
        positionMs: Long = 0,
        deviceId: String = PHONE,
        movingSinceMs: Long? = null,
    ) {
        runner.start(side(index, deviceId), QUIET, trackIndex, positionMs, movingSinceMs)
    }

    /** Strona gra od kilku sekund i nic nie jest w toku. */
    fun playing(index: Int = 0, trackIndex: Int = 0, positionMs: Long = 0): Fixture {
        startSide(index, trackIndex, positionMs)
        advance(10_000)
        check(active.mode == Mode.PLAYING) { state }
        return this
    }

    fun commandsDuring(block: () -> Unit): List<Command> {
        val before = commands.size
        block()
        return commands.drop(before)
    }

    fun close() = scope.cancel()
}
