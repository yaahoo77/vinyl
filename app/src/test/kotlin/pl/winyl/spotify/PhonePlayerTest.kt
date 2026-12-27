package pl.winyl.spotify

import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.Album
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track
import pl.winyl.playback.FakeLocalSpotify
import pl.winyl.playback.FakePlayer
import pl.winyl.spotify.PhonePlayer.Companion.PHONE_ID

@OptIn(ExperimentalCoroutinesApi::class)
class PhonePlayerTest {
    private val tracks = (1..4).map { Track("t$it", "Utwór $it", 200_000) }
    private val album = Album("a", "spotify:album:a", "Płyta", "Zespół", null, null, tracks)

    private inner class Phone(scope: TestScope, canWake: Boolean = true, isThisPhone: Boolean = true) {
        val api = FakePlayer({ scope.currentTime }, tracks)
        val local = FakeLocalSpotify({ scope.currentTime }, listOf(album), canWake)
        val player = PhonePlayer(api, local, { isThisPhone }, { album }, { scope.currentTime })
    }

    @Test
    fun `utwór, który ruszył od zera, jest od razu przewinięty do miejsca igły`() = runTest {
        val phone = Phone(this)
        val sentAtMs = currentTime
        phone.player.play(PHONE_ID, listOf("t2", "t3"), 90_000)
        val (track, positionMs) = phone.local.playing!!
        assertEquals("t2", track.uri)
        val needleMs = 89_000 + currentTime - sentAtMs
        assertTrue("różnica ${positionMs - needleMs} ms", abs(positionMs - needleMs) <= 500)
        assertTrue("trwało ${currentTime - sentAtMs} ms", currentTime - sentAtMs < 3_000)
        assertEquals("Web API nie bierze w tym udziału", emptyList<String>(), phone.api.calls)
    }

    @Test
    fun `stan pochodzi z telefonu, a nie z serwera`() = runTest {
        val phone = Phone(this)
        phone.player.play(PHONE_ID, listOf("t1"), 1_000)
        phone.api.error = SpotifyException.NoNetwork(Exception())
        val state = phone.player.state()!!
        assertTrue(state.isPlaying)
        assertEquals("t1", state.track!!.uri)
        assertEquals(PHONE_ID, state.device!!.id)
        phone.player.pause(PHONE_ID)
        assertFalse(phone.player.state()!!.isPlaying)
    }

    @Test
    fun `strona w innej kolejności niż album przeskakuje do swojego następnego utworu`() = runTest {
        val phone = Phone(this)
        phone.player.play(PHONE_ID, listOf("t1", "t3"), 190_000)
        repeat(5) {
            advanceTimeBy(5_000)
            phone.player.state()
        }
        assertEquals("t3", phone.local.playing!!.first.uri)
    }

    @Test
    fun `następny utwór tej samej strony gra bez dotykania`() = runTest {
        val phone = Phone(this)
        phone.player.play(PHONE_ID, listOf("t1", "t2"), 190_000)
        val calls = phone.local.calls.size
        repeat(5) {
            advanceTimeBy(5_000)
            phone.player.state()
        }
        assertEquals("t2", phone.local.playing!!.first.uri)
        assertEquals(calls, phone.local.calls.size)
    }

    @Test
    fun `gdy Spotify nie da się obudzić, start jest błędem, a zgaszone Spotify nie udaje grania`() = runTest {
        val phone = Phone(this)
        phone.player.play(PHONE_ID, listOf("t1"), 1_000)
        phone.local.canWake = false
        assertNull(phone.player.state())
        val error = runCatching { phone.player.play(PHONE_ID, listOf("t1"), 1_000) }.exceptionOrNull()
        assertTrue(error is SpotifyException.DeviceUnavailable)
    }

    @Test
    fun `gdy zostaje samo Web API, telefon jest przewijany przez serwer`() = runTest {
        val phone = Phone(this, canWake = false)
        phone.player.play("p", listOf("t2"), 90_000)
        assertEquals(listOf("play", "seek"), phone.api.calls)
        assertEquals(90_500L, phone.api.state()!!.progressMs)
    }

    @Test
    fun `inne urządzenia dalej idą przez Web API`() = runTest {
        val phone = Phone(this, isThisPhone = false)
        phone.player.play("głośnik", listOf("t1"), 1_000)
        phone.player.setVolume("głośnik", 30)
        phone.player.state()
        assertEquals(listOf("play", "volume 30"), phone.api.calls)
        assertEquals(emptyList<String>(), phone.local.calls)
    }
}
