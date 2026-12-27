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
        assertEquals("p", finder().find(chosen = null) {})
        assertEquals(0, opened)
    }

    @Test
    fun `Spotify, które dało się obudzić, nie otwiera się na ekranie`() = runTest {
        player.devices = emptyList()
        val local = FakeLocalSpotify(canWake = true)
        assertEquals(PhonePlayer.PHONE_ID, finder(local = local).find(chosen = null) {})
        assertEquals(listOf("active"), local.calls)
        assertEquals(0, opened)
    }

    @Test
    fun `bez zgody na sterowanie Spotify otwiera się i pyta, a potem już samo się budzi`() = runTest {
        player.devices = listOf(device("p", "SM-1"))
        val local = FakeLocalSpotify(willAgree = true)
        finder(local = local).prepare(chosen = null)
        assertEquals(1, opened)
        assertEquals(PhonePlayer.PHONE_ID, finder(local = local).find(chosen = null) {})
        assertEquals(1, opened)
    }

    @Test
    fun `gdy telefonu nie ma, otwiera Spotify i czeka, aż się pojawi`() = runTest {
        player.devices = emptyList()
        var isWaiting = false
        player.onDevices = { calls -> if (calls == 4) player.devices = listOf(device("p", "SM-1")) }
        assertEquals("p", finder().find(chosen = null) { isWaiting = true })
        assertEquals(1, opened)
        assertTrue(isWaiting)
    }

    @Test
    fun `po nieudanym starcie otwiera Spotify, chociaż telefon jest na liście`() = runTest {
        player.devices = listOf(device("p", "SM-1"))
        assertEquals("p", finder().find(chosen = null, reopen = true) {})
        assertEquals(1, opened)
    }

    @Test
    fun `gdy telefon się nie pojawi, kończy z błędem zamiast czekać bez końca`() = runTest {
        player.devices = emptyList()
        val error = runCatching { finder().find(chosen = null) {} }.exceptionOrNull()
        assertTrue(error is SpotifyException.DeviceUnavailable)
    }

    @Test
    fun `brak aplikacji Spotify jest osobnym błędem`() = runTest {
        player.devices = emptyList()
        val error = runCatching { finder(isInstalled = false).find(chosen = null) {} }.exceptionOrNull()
        assertTrue(error is SpotifyNotInstalled)
    }

    @Test
    fun `wybrane urządzenie jest rozpoznawane po nazwie, gdy zmieni identyfikator`() = runTest {
        player.devices = listOf(device("p", "Mój telefon"), device("nowy", "Kuchnia", "Speaker"))
        assertEquals("nowy", finder().find(DeviceItem("stary", "Kuchnia")) {})
    }

    @Test
    fun `nieobecne wybrane urządzenie nie jest zastępowane telefonem`() = runTest {
        player.devices = listOf(device("p", "Mój telefon"))
        val error = runCatching { finder().find(DeviceItem("k", "Kuchnia")) {} }.exceptionOrNull()
        assertTrue(error is SpotifyException.DeviceUnavailable)
        assertEquals(0, opened)
    }
}
