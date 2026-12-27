package pl.winyl.playback

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.winyl.core.Album
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track
import pl.winyl.core.session.SessionRunner
import pl.winyl.core.session.SidePlan
import pl.winyl.data.PrefsVolumeMemory
import pl.winyl.data.Record
import pl.winyl.data.Settings
import pl.winyl.spotify.DeviceFinder
import pl.winyl.ui.PlayerStatus
import pl.winyl.ui.PlayerUi
import pl.winyl.ui.Problem

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTest {
    private val tracks = (1..4).map { Track("t$it", "Utwór $it", 5 * MINUTE) }
    private val album = Album("a", "spotify:album:a", "Płyta", "Zespół", null, null, tracks)
    private val request = PlayRequest(album, SidePlan(tracks, listOf('A', 'A', 'B', 'B')).sides, sideIndex = 0)

    private class Setup(val playback: Playback, val player: FakePlayer) {
        var serviceStarts = 0
        var listened = 0
        var record: Record? = null
        val ui: PlayerUi? get() = playback.snapshot().toPlayerUi()
    }

    private fun TestScope.setup(isSpotifyInstalled: Boolean = true, isFollowed: Boolean = false): Setup {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val player = FakePlayer({ currentTime }, tracks)
        lateinit var setup: Setup
        val playback = Playback(
            scope = backgroundScope,
            runner = SessionRunner(
                scope = backgroundScope,
                player = player,
                volumeMemory = PrefsVolumeMemory(prefs("lowered_volume")),
                nowMs = { currentTime },
                onSideListened = { _, _ -> setup.listened++ },
            ),
            player = player,
            finder = DeviceFinder(player, { listOf("Mój telefon") }, FakeLocalSpotify()) { isSpotifyInstalled },
            settings = Settings(prefs("settings")),
            nowMs = { currentTime },
            findRecord = { setup.record },
            startService = { setup.serviceStarts++ },
            isFollowed = { isFollowed },
        )
        setup = Setup(playback, player)
        runCurrent()
        return setup
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `puszcza stronę cicho od wybranego utworu i uruchamia usługę`() = runTest {
        val setup = setup()
        setup.playback.play(request.copy(trackIndex = 1))
        pass(10_000)
        assertEquals(PlayerStatus.PLAYING, setup.ui?.status)
        assertEquals("Utwór 2", setup.ui?.trackTitle)
        assertTrue(setup.player.calls.indexOf("volume 20") in 0 until setup.player.calls.indexOf("play"))
        assertEquals(1, setup.serviceStarts)
        assertTrue(setup.playback.isBusy.value)
    }

    @Test
    fun `po końcu strony przywraca głośność, zwalnia usługę i proponuje następną`() = runTest {
        val setup = setup()
        setup.playback.play(request)
        pass(11 * MINUTE)
        assertEquals(PlayerStatus.SIDE_FINISHED, setup.ui?.status)
        assertEquals("volume 80", setup.player.calls.last())
        assertFalse(setup.playback.isBusy.value)
        assertEquals(1, setup.listened)

        setup.playback.playNextSide()
        pass(10_000)
        assertEquals('B', setup.ui?.side)
        assertEquals("Utwór 3", setup.ui?.trackTitle)
    }

    @Test
    fun `następna strona pochodzi z podziału poprawionego w trakcie grania`() = runTest {
        val setup = setup()
        setup.playback.play(request)
        pass(11 * MINUTE)
        setup.record = Record(album, SidePlan(tracks, listOf('A', 'A', 'A', 'B')), addedAtMs = 0, plays = emptyList())
        setup.playback.playNextSide()
        pass(10_000)
        assertEquals("Utwór 4", setup.ui?.trackTitle)
    }

    @Test
    fun `suwak głośności działa w trakcie grania`() = runTest {
        val setup = setup()
        setup.playback.play(request)
        pass(10_000)
        setup.playback.setVolume(45)
        pass(10_000)
        assertEquals("volume 45", setup.player.calls.last())
        assertEquals(PlayerStatus.PLAYING, setup.ui?.status)
    }

    @Test
    fun `zakończenie chowa odtwarzacz, zatrzymuje muzykę i sprząta`() = runTest {
        val setup = setup()
        setup.playback.play(request)
        pass(MINUTE)
        setup.playback.end()
        pass(MINUTE)
        assertEquals(null, setup.ui)
        assertTrue("pause" in setup.player.calls)
        assertEquals("volume 80", setup.player.calls.last())
        assertFalse(setup.playback.isBusy.value)
    }

    @Test
    fun `brak Spotify na telefonie jest pokazany i można go schować`() = runTest {
        val setup = setup(isSpotifyInstalled = false)
        setup.player.devices = emptyList()
        setup.playback.play(request)
        pass(1_000)
        assertEquals(PlayerStatus.FAILED, setup.ui?.status)
        assertEquals(Problem.SpotifyMissing, setup.ui?.problem)
        assertFalse(setup.playback.isBusy.value)
        setup.playback.end()
        pass(1_000)
        assertEquals(null, setup.ui)
    }

    @Test
    fun `ponowienie po wygaśnięciu logowania zaczyna tam, gdzie jest już płyta`() = runTest {
        val setup = setup()
        setup.playback.play(request)
        pass(2 * MINUTE)
        setup.player.error = SpotifyException.LoginRequired()
        pass(MINUTE)
        assertEquals(Problem.LoginRequired, setup.ui?.problem)
        setup.player.error = null
        pass(3 * MINUTE)
        setup.playback.retry()
        pass(10_000)
        val ui = setup.ui
        assertNotNull(ui)
        assertEquals("Utwór 2", ui!!.trackTitle)
        assertEquals(MINUTE.toDouble(), ui.positionMs.toDouble(), 20_000.0)
    }

    @Test
    fun `zapomniana pauza kończy słuchanie po kwadransie`() = runTest {
        val setup = setup()
        setup.playback.play(request)
        pass(MINUTE)
        setup.playback.pause()
        pass(14 * MINUTE)
        assertEquals(PlayerStatus.PAUSED, setup.ui?.status)
        pass(2 * MINUTE)
        assertEquals(null, setup.ui)
        assertFalse(setup.playback.isBusy.value)
    }

    @Test
    fun `pauzy nie kończy kwadrans, gdy płyty pilnuje mikrofon`() = runTest {
        val setup = setup(isFollowed = true)
        setup.playback.play(request)
        pass(MINUTE)
        setup.playback.pause()
        pass(40 * MINUTE)
        assertEquals(PlayerStatus.PAUSED, setup.ui?.status)
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
