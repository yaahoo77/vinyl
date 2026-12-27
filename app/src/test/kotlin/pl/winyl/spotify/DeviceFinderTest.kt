package pl.winyl.spotify

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.SpotifyException
import pl.winyl.playback.FakeLocalSpotify
import pl.winyl.playback.FakePlayer
import pl.winyl.playback.device
import pl.winyl.ui.DeviceItem

class DeviceFinderTest {
    private val player = FakePlayer()
    private var opened = 0

    private fun finder(isInstalled: Boolean = true, local: LocalSpotify = FakeLocalSpotify()) =
        DeviceFinder(player, { listOf("Mój telefon", "SM-1") }, local) {
            opened++
            isInstalled
        }

    @Test
    fun `telefon widoczny na liście nie wymaga otwierania Spotify`() = runTest {
        player.devices = listOf(device("tv", "Telewizor", "TV"), device("p", "mój telefon"))
        assertEquals("p", finder().find(chosen = null, trackUri = "t") {}.id)
        assertEquals(0, opened)
    }

    @Test
    fun `śpiące Spotify budzi się w tle, a utwór puszcza tylko wtedy, gdy telefonu dalej nie ma na liście`() = runTest {
        player.devices = emptyList()
        player.onDevices = { calls -> if (calls == 3) player.devices = listOf(device("p", "SM-1")) }
        val awake = FakeLocalSpotify(canWake = true)
        assertEquals("p", finder(local = awake).find(chosen = null, trackUri = "t") {}.id)
        assertEquals(listOf("wake", "active"), awake.calls)

        player.devices = emptyList()
        player.onDevices = {}
        val silent = FakeLocalSpotify(canWake = true) { player.devices = listOf(device("p", "SM-1")) }
        assertEquals("p", finder(local = silent).find(chosen = null, trackUri = "t") {}.id)
        assertEquals(listOf("wake", "active", "play t"), silent.calls)
        assertEquals("nic nie otwiera się na ekranie", 0, opened)
    }

    @Test
    fun `gdy obudzone Spotify nie zgłasza telefonu, nie zostaje włączona muzyka`() = runTest {
        player.devices = emptyList()
        val local = FakeLocalSpotify(canWake = true)
        runCatching { finder(local = local).find(chosen = null, trackUri = "t") {} }
        assertEquals("pause", local.calls.last())
        assertEquals(1, opened)
    }

    @Test
    fun `przygotowanie nie otwiera Spotify, które dało się obudzić`() = runTest {
        player.devices = emptyList()
        finder(local = FakeLocalSpotify(canWake = true)).prepare(chosen = null)
        assertEquals(0, opened)
        runCatching { finder().prepare(chosen = null) }
        assertEquals(1, opened)
    }

    @Test
    fun `gdy telefonu nie ma, otwiera Spotify i czeka, aż się pojawi`() = runTest {
        player.devices = emptyList()
        var isWaiting = false
        player.onDevices = { calls -> if (calls == 4) player.devices = listOf(device("p", "SM-1")) }
        assertEquals("p", finder().find(chosen = null, trackUri = "t") { isWaiting = true }.id)
        assertEquals(1, opened)
        assertTrue(isWaiting)
    }

    @Test
    fun `po nieudanym starcie otwiera Spotify, chociaż telefon jest na liście`() = runTest {
        player.devices = listOf(device("p", "SM-1"))
        assertEquals("p", finder().find(chosen = null, trackUri = "t", reopen = true) {}.id)
        assertEquals(1, opened)
    }

    @Test
    fun `gdy telefon się nie pojawi, kończy z błędem zamiast czekać bez końca`() = runTest {
        player.devices = emptyList()
        val error = runCatching { finder().find(chosen = null, trackUri = "t") {} }.exceptionOrNull()
        assertTrue(error is SpotifyException.DeviceUnavailable)
    }

    @Test
    fun `brak aplikacji Spotify jest osobnym błędem`() = runTest {
        player.devices = emptyList()
        val error = runCatching { finder(isInstalled = false).find(chosen = null, trackUri = "t") {} }.exceptionOrNull()
        assertTrue(error is SpotifyNotInstalled)
    }

    @Test
    fun `wybrane urządzenie jest rozpoznawane po nazwie, gdy zmieni identyfikator`() = runTest {
        player.devices = listOf(device("p", "Mój telefon"), device("nowy", "Kuchnia", "Speaker"))
        assertEquals("nowy", finder().find(DeviceItem("stary", "Kuchnia"), "t") {}.id)
    }

    @Test
    fun `nieobecne wybrane urządzenie nie jest zastępowane telefonem`() = runTest {
        player.devices = listOf(device("p", "Mój telefon"))
        val error = runCatching { finder().find(DeviceItem("k", "Kuchnia"), "t") {} }.exceptionOrNull()
        assertTrue(error is SpotifyException.DeviceUnavailable)
        assertEquals(0, opened)
    }
}
