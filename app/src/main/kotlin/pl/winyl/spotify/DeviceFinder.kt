package pl.winyl.spotify

import kotlinx.coroutines.delay
import pl.winyl.core.Device
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.ui.DeviceItem

class SpotifyNotInstalled : Exception("Aplikacja Spotify nie jest zainstalowana")

/**
 * Szuka urządzenia do grania. Telefon jest na liście tylko wtedy, gdy Spotify jest na ekranie albo gra, dlatego
 * w razie potrzeby budzi je [local], a gdy to zawiedzie, otwiera [openSpotify] (false: nie jest zainstalowane).
 */
class DeviceFinder(
    private val player: SpotifyPlayer,
    private val phoneNames: () -> List<String>,
    private val local: LocalSpotify,
    private val openSpotify: () -> Boolean,
) {
    /** Budzi Spotify zawczasu, póki ekran jest widoczny: z tła Android nie pozwoliłby go otworzyć. */
    suspend fun prepare(chosen: DeviceItem?) {
        if (chosen == null && local.wake()) return
        val devices = player.devices()
        if (chosen != null) known(chosen, devices)
        else if (thisPhone(devices) == null) open()
    }

    /**
     * [trackUri] zagra przez chwilę, jeśli bez tego Spotify nie zgłosi telefonu. [reopen]: telefon może być na
     * liście, chociaż Spotify śpi i nie reaguje, więc trzeba je obudzić mimo to.
     */
    suspend fun find(
        chosen: DeviceItem?,
        trackUri: String,
        reopen: Boolean = false,
        onOpeningSpotify: () -> Unit,
    ): Device {
        val devices = player.devices()
        if (chosen != null) return known(chosen, devices)
        if (!reopen) thisPhone(devices)?.let { return it }
        if (local.wake()) {
            local.becomeActive()
            if (!reopen) waitForPhone(limitMs = 3_000)?.let { return it }
            local.play(trackUri)
            waitForPhone(limitMs = 8_000)?.let { return it }
            local.pause()
        }
        return open(onOpeningSpotify)
    }

    private fun known(chosen: DeviceItem, devices: List<Device>): Device =
        // Spotify nie gwarantuje stałych identyfikatorów, nazwa zmienia się rzadziej.
        devices.find { it.id == chosen.id } ?: devices.find { it.name == chosen.name }
            ?: throw SpotifyException.DeviceUnavailable()

    private suspend fun open(onOpeningSpotify: () -> Unit = {}): Device {
        if (!openSpotify()) throw SpotifyNotInstalled()
        onOpeningSpotify()
        return waitForPhone(limitMs = 30_000) ?: throw SpotifyException.DeviceUnavailable()
    }

    private suspend fun waitForPhone(limitMs: Long): Device? {
        repeat((limitMs / RETRY_MS).toInt()) {
            delay(RETRY_MS)
            thisPhone(player.devices())?.let { return it }
        }
        return null
    }

    fun thisPhone(devices: List<Device>): Device? {
        val phones = devices.filter { it.type.equals("smartphone", ignoreCase = true) }
        val names = phoneNames()
        return phones.find { phone -> names.any { it.equals(phone.name, ignoreCase = true) } }
            ?: phones.find { it.isActive }
            ?: phones.firstOrNull()
    }

    private companion object {
        const val RETRY_MS = 1_000L
    }
}
