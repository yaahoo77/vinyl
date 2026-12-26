package pl.winyl.spotify

import kotlinx.coroutines.delay
import pl.winyl.core.Device
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.ui.DeviceItem

class SpotifyNotInstalled : Exception("Aplikacja Spotify nie jest zainstalowana")

/**
 * Szuka urządzenia do grania. Telefon pojawia się na liście dopiero, gdy działa na nim aplikacja Spotify,
 * dlatego w razie potrzeby [openSpotify] ją otwiera (zwraca false, gdy nie jest zainstalowana).
 */
class DeviceFinder(
    private val player: SpotifyPlayer,
    private val phoneNames: () -> List<String>,
    private val openSpotify: () -> Boolean,
) {
    /** [reopen]: telefon może być na liście, chociaż Spotify śpi i nie reaguje, więc trzeba je otworzyć mimo to. */
    suspend fun find(chosen: DeviceItem?, reopen: Boolean = false, onOpeningSpotify: () -> Unit): Device {
        val devices = player.devices()
        if (chosen != null) {
            // Spotify nie gwarantuje stałych identyfikatorów, nazwa zmienia się rzadziej.
            return devices.find { it.id == chosen.id } ?: devices.find { it.name == chosen.name }
                ?: throw SpotifyException.DeviceUnavailable()
        }
        if (!reopen) thisPhone(devices)?.let { return it }
        if (!openSpotify()) throw SpotifyNotInstalled()
        onOpeningSpotify()
        repeat(ATTEMPTS) {
            delay(RETRY_MS)
            thisPhone(player.devices())?.let { return it }
        }
        throw SpotifyException.DeviceUnavailable()
    }

    fun thisPhone(devices: List<Device>): Device? {
        val phones = devices.filter { it.type.equals("smartphone", ignoreCase = true) }
        val names = phoneNames()
        return phones.find { phone -> names.any { it.equals(phone.name, ignoreCase = true) } }
            ?: phones.find { it.isActive }
            ?: phones.firstOrNull()
    }

    private companion object {
        const val ATTEMPTS = 15
        const val RETRY_MS = 2_000L
    }
}
