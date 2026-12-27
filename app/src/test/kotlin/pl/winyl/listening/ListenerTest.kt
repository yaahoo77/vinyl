package pl.winyl.listening

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.winyl.core.Album
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track
import pl.winyl.core.audio.SAMPLE_RATE
import pl.winyl.core.session.SessionRunner
import pl.winyl.core.session.SidePlan
import pl.winyl.data.Library
import pl.winyl.data.PrefsVolumeMemory
import pl.winyl.data.Settings
import pl.winyl.data.WinylDb
import pl.winyl.playback.FakeLocalSpotify
import pl.winyl.playback.FakePlayer
import pl.winyl.playback.PlayRequest
import pl.winyl.playback.Playback
import pl.winyl.playback.toPlayerUi
import pl.winyl.spotify.DeviceFinder
import pl.winyl.ui.FollowUi
import pl.winyl.ui.LearnState
import pl.winyl.ui.ListenUi
import pl.winyl.ui.MicProblem
import pl.winyl.ui.PlayerStatus

/** Droga od dźwięku do Spotify na sztucznej muzyce; dokładność rozpoznawania sprawdzają testy modułu core. */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ListenerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, WinylDb::class.java).allowMainThreadQueries().build()
    private val library = Library(db) { 0 }
    private val tracks = (1..2).map { Track("t$it", "Utwór $it", 60_000) }
    private val album = Album("a", "spotify:album:a", "Płyta", "Zespół", null, null, tracks)
    private val plan = SidePlan(tracks, listOf('A', 'A'))
    private val side = plan.sides.single()

    /** Co usłyszy mikrofon po następnym włączeniu; potem słychać już tylko ciszę. */
    private var heard = FloatArray(0)
    private var isMicBusy = false
    private var hasPermission = true

    @After
    fun close() = db.close()

    private inner class Setup(scope: TestScope) {
        val player = FakePlayer({ scope.currentTime }, tracks)
        val playback = Playback(
            scope = scope.backgroundScope,
            runner = SessionRunner(
                scope = scope.backgroundScope,
                player = player,
                volumeMemory = PrefsVolumeMemory(context.getSharedPreferences("lowered_volume", Context.MODE_PRIVATE)),
                nowMs = { scope.currentTime },
                onSideListened = { _, _ -> },
            ),
            player = player,
            finder = DeviceFinder(player, { listOf("Mój telefon") }, FakeLocalSpotify()) { true },
            settings = Settings(context.getSharedPreferences("settings", Context.MODE_PRIVATE)),
            nowMs = { scope.currentTime },
            findRecord = { null },
            startService = {},
        )
        val listener = Listener(
            scope = scope.backgroundScope,
            library = library,
            playback = playback,
            sound = { play(scope) },
            hasPermission = { hasPermission },
            startService = {},
            nowMs = { scope.currentTime },
            worker = StandardTestDispatcher(scope.testScheduler),
        )
    }

    private fun play(scope: TestScope): Flow<Sound> = flow {
        var next = 0
        while (true) {
            if (isMicBusy) throw MicBusy()
            val chunk = if (next < heard.size) heard.copyOfRange(next, minOf(next + CHUNK, heard.size)) else silence
            next += CHUNK
            delay(chunk.size * 1_000L / SAMPLE_RATE)
            emit(Sound(chunk, scope.currentTime))
        }
    }

    /** Losowe wybrzmiewające dźwięki: inna muzyka dla każdego ziarna. */
    private fun music(seed: Long, seconds: Int): FloatArray {
        val random = Random(seed)
        val out = noise(seconds)
        val length = SAMPLE_RATE / 4
        for (start in 0 until out.size - 2 * length step length / 2) {
            val frequency = 350 + random.nextInt(3_500)
            for (i in 0 until 2 * length) {
                out[start + i] += (0.2 * exp(-3.0 * i / length) * sin(2 * PI * frequency * i / SAMPLE_RATE)).toFloat()
            }
        }
        return out
    }

    private fun noise(seconds: Int): FloatArray {
        val random = Random(7)
        return FloatArray(seconds * SAMPLE_RATE) { (random.nextGaussian() * 0.0005).toFloat() }
    }

    /** Baza pracuje na własnych wątkach, więc obok czasu wirtualnego trzeba dać jej chwilę prawdziwego. */
    private fun TestScope.passUntil(limitMs: Long, isDone: () -> Boolean) {
        val end = currentTime + limitMs
        while (!isDone() && currentTime < end) {
            advanceTimeBy(500)
            runCurrent()
            Thread.sleep(1)
        }
        assertTrue("nie doczekano się po $limitMs ms", isDone())
    }

    private val silence by lazy { noise(1).copyOf(CHUNK) }
    private val song by lazy { music(seed = 1, seconds = 120) }

    private fun TestScope.learnSide(setup: Setup) {
        heard = noise(5) + song + noise(30)
        setup.listener.learn(album, side)
        passUntil(200_000) { setup.listener.learning.value?.state == LearnState.Learned }
    }

    @Test
    fun `nauczona strona jest rozpoznawana od środka i Spotify gra od tego miejsca`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        assertFalse(setup.listener.isMicOn.value)

        heard = song.copyOfRange(70 * SAMPLE_RATE, song.size)
        val startedAtMs = currentTime
        setup.listener.listen()
        assertTrue(setup.listener.isMicOn.value)
        passUntil(60_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.PLAYING }

        assertNull(setup.listener.listening.value)
        assertTrue("po rozpoznaniu mikrofon słucha dalej", setup.listener.isMicOn.value)
        assertEquals(FollowUi.TOGETHER, setup.listener.following.value)
        val ui = setup.playback.snapshot().toPlayerUi()!!
        assertEquals("Utwór 2", ui.trackTitle)
        val needleMs = 10_000 + currentTime - startedAtMs
        assertEquals(needleMs.toDouble(), ui.positionMs.toDouble(), 3_000.0)
    }

    @Test
    fun `nieznana płyta nie uruchamia Spotify`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        heard = music(seed = 2, seconds = 90)
        setup.listener.listen()
        passUntil(90_000) { setup.listener.listening.value == ListenUi.Unknown }
        assertFalse("play" in setup.player.calls)
        assertNull(setup.listener.following.value)
    }

    private fun TestScope.listenTo(setup: Setup, sound: FloatArray) {
        heard = sound
        setup.listener.listen()
        passUntil(60_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.PLAYING }
    }

    private fun Setup.plays() = player.calls.count { it == "play" }

    private fun seconds(from: Int, to: Int) = song.copyOfRange(from * SAMPLE_RATE, to * SAMPLE_RATE)

    @Test
    fun `podniesiona igła zatrzymuje Spotify, a opuszczona puszcza je od nowego miejsca`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, seconds(0, 40) + noise(40) + seconds(70, 120))
        passUntil(60_000) { setup.listener.following.value == FollowUi.WAITING }
        assertEquals(PlayerStatus.PAUSED, setup.playback.snapshot().toPlayerUi()!!.status)

        passUntil(60_000) { setup.plays() == 2 && setup.listener.following.value == FollowUi.TOGETHER }
        assertEquals("Utwór 2", setup.playback.snapshot().toPlayerUi()!!.trackTitle)
    }

    @Test
    fun `pauza użytkownika trwa, chociaż płyta gra`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, song)
        setup.playback.pause()
        passUntil(5_000) { setup.listener.following.value == FollowUi.HELD }
        repeat(80) {
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertEquals(1, setup.plays())
        assertEquals(FollowUi.HELD, setup.listener.following.value)
    }

    @Test
    fun `zatrzymanie muzyki w Spotify oddaje sterowanie i wyłącza mikrofon`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, song)
        setup.player.pause("p")
        passUntil(30_000) { !setup.listener.isMicOn.value }
        assertNull(setup.listener.following.value)
        assertEquals(PlayerStatus.STOPPED_IN_SPOTIFY, setup.playback.snapshot().toPlayerUi()!!.status)
        assertEquals(1, setup.plays())
    }

    @Test
    fun `gdy rozmowa zabierze mikrofon, Spotify milczy, a potem płyta jest rozpoznawana od nowa`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, song)
        isMicBusy = true
        passUntil(10_000) { setup.listener.following.value == FollowUi.MIC_BUSY }
        passUntil(10_000) { setup.player.calls.last() == "pause" }

        isMicBusy = false
        heard = seconds(50, 120)
        passUntil(60_000) { setup.plays() == 2 && setup.listener.following.value == FollowUi.TOGETHER }
        assertTrue(setup.listener.isMicOn.value)
    }

    @Test
    fun `bez sieci słuchanie czeka, a gdy wróci, Spotify rusza samo`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, seconds(0, 30) + noise(40) + song)
        passUntil(60_000) { setup.player.calls.last() == "pause" && setup.playback.isSettled.value }
        setup.player.error = SpotifyException.NoNetwork(Exception())
        passUntil(60_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.FAILED }
        assertTrue(setup.listener.isMicOn.value)

        setup.player.error = null
        passUntil(100_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.PLAYING }
    }

    @Test
    fun `błąd, którego czas nie naprawi, czeka na użytkownika`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, seconds(0, 30) + noise(40) + song + song)
        passUntil(60_000) { setup.player.calls.last() == "pause" && setup.playback.isSettled.value }
        setup.player.error = SpotifyException.PremiumRequired()
        passUntil(60_000) {
            setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.FAILED &&
                setup.listener.following.value == FollowUi.HELD
        }
        setup.player.error = null
        repeat(90) {
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertEquals(FollowUi.HELD, setup.listener.following.value)
        assertEquals(1, setup.plays())

        setup.listener.sync()
        passUntil(40_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.PLAYING }
    }

    @Test
    fun `synchronizacja na żądanie ucisza Spotify i puszcza je od miejsca igły`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, song)
        setup.listener.sync()
        passUntil(5_000) { setup.player.calls.last() == "pause" }
        passUntil(40_000) { setup.plays() == 2 && setup.listener.following.value == FollowUi.TOGETHER }
    }

    @Test
    fun `muzyka włączona w Spotify po końcu strony zostaje w spokoju`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, song + noise(60) + song)
        passUntil(150_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.SIDE_FINISHED }
        repeat(45) {
            advanceTimeBy(1_000)
            runCurrent()
        }
        // Mikrofon słyszy teraz album, który użytkownik puścił sam.
        setup.player.play("p", listOf("t1", "t2"), 0)
        val calls = setup.player.calls.size
        passUntil(60_000) { !setup.listener.isMicOn.value }
        assertNull(setup.listener.following.value)
        assertEquals(calls, setup.player.calls.size)
    }

    @Test
    fun `muzyka wznowiona w Spotify, gdy płyta milczy, należy do użytkownika`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, seconds(0, 40))
        passUntil(60_000) { setup.player.calls.last() == "pause" && setup.playback.isSettled.value }
        advanceTimeBy(2_000)
        runCurrent()
        setup.player.resume("p")
        passUntil(60_000) { !setup.listener.isMicOn.value }
        assertEquals("resume", setup.player.calls.last())
        assertEquals(PlayerStatus.PLAYING, setup.playback.snapshot().toPlayerUi()!!.status)
    }

    @Test
    fun `strona usunięta z kolekcji w trakcie słuchania już nie zagra`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        learnSide(setup)
        listenTo(setup, seconds(0, 40) + noise(40) + song)
        library.delete(album.id)
        passUntil(150_000) { !setup.listener.isMicOn.value }
        assertEquals(1, setup.plays())
        assertNull(setup.playback.snapshot().toPlayerUi())
    }

    @Test
    fun `nauka ucisza Spotify, a zatrzymana nic nie zapisuje`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        setup.playback.play(PlayRequest(album, plan.sides, sideIndex = 0))
        passUntil(20_000) { setup.playback.snapshot().toPlayerUi()?.status == PlayerStatus.PLAYING }

        heard = song
        setup.listener.learn(album, side)
        passUntil(60_000) { setup.listener.learning.value?.state is LearnState.Learning }
        assertTrue("pause" in setup.player.calls)
        setup.listener.stop()
        passUntil(5_000) { !setup.listener.isMicOn.value }
        assertNull(setup.listener.learning.value)
        assertTrue(library.records.first().single().learned.isEmpty())
    }

    @Test
    fun `nauka zatrzymuje też muzykę włączoną ręcznie w Spotify`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        setup.player.play("p", listOf("t1"), 0)
        heard = song
        setup.listener.learn(album, side)
        passUntil(30_000) { setup.listener.learning.value?.state is LearnState.Learning }
        assertEquals("pause", setup.player.calls.last())
    }

    @Test
    fun `bez Spotify na telefonie mikrofon się nie włącza`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        setup.player.devices = emptyList()
        setup.listener.listen()
        passUntil(60_000) { setup.listener.listening.value is ListenUi.SpotifyFailed }
        assertFalse(setup.listener.isMicOn.value)
    }

    @Test
    fun `szybkie zatrzymywanie i wznawianie nie zostawia włączonego mikrofonu`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        heard = song
        setup.listener.listen()
        passUntil(20_000) { setup.listener.listening.value == ListenUi.Listening }
        setup.listener.stop()
        setup.listener.listen()
        setup.listener.stop()
        passUntil(5_000) { !setup.listener.isMicOn.value }
        assertNull(setup.listener.listening.value)
    }

    @Test
    fun `nowa nauka zastępuje poprzednią bez wyłączania mikrofonu na ekranie`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        heard = song
        setup.listener.learn(album, side)
        passUntil(30_000) { setup.listener.learning.value?.state is LearnState.Learning }
        setup.listener.listen()
        assertNull(setup.listener.learning.value)
        repeat(20) {
            advanceTimeBy(100)
            runCurrent()
            assertTrue(setup.listener.isMicOn.value)
        }
        assertEquals(null, setup.listener.learning.value)
    }

    @Test
    fun `brak zgody i zajęty mikrofon są pokazane`() = runTest {
        library.save(album, plan)
        val setup = Setup(this)
        hasPermission = false
        setup.listener.listen()
        assertEquals(ListenUi.Failed(MicProblem.DENIED), setup.listener.listening.value)
        assertFalse(setup.listener.isMicOn.value)

        hasPermission = true
        isMicBusy = true
        setup.listener.learn(album, side)
        passUntil(20_000) { setup.listener.learning.value?.state == LearnState.Failed(MicProblem.BUSY) }
        assertNull(setup.listener.listening.value)
        assertFalse(setup.listener.isMicOn.value)
    }

    private companion object {
        const val CHUNK = SAMPLE_RATE / 4
    }
}
