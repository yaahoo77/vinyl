package pl.winyl.spotify

import kotlinx.coroutines.delay
import pl.winyl.core.Device
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.ui.DeviceItem

class SpotifyNotInstalled : Exception("Aplikacja Spotify nie jest zainstalowana")

/**
 * Szuka urządzenia do grania. Na tym telefonie wystarczy obudzić Spotify przez [local]. Gdy to zawiedzie, zostaje
 * Web API, które widzi telefon tylko wtedy, gdy Spotify jest na ekranie albo gra, więc trzeba je otworzyć
 * ([openSpotify], false: nie jest zainstalowane).
 */
class DeviceFinder(
    private val api: SpotifyPlayer,
    private val phoneNames: () -> List<String>,
    private val local: LocalSpotify,
    private val openSpotify: () -> Boolean,
) {
    /**
     * Budzi Spotify zawczasu, póki ekran jest widoczny: z tła Android nie pozwoliłby go otworzyć. Gdy nie da się go
     * obudzić, otwiera je nawet wtedy, gdy telefon jest na liście, bo tylko na ekranie zapyta o zgodę na sterowanie.
     */
    suspend fun prepare(chosen: DeviceItem?) {
        if (chosen != null) onServer(chosen) else if (!local.wake()) open {}
    }

    /**
     * Identyfikator urządzenia. [reopen]: telefon może być na liście, chociaż Spotify śpi i nie reaguje, więc trzeba
     * je otworzyć mimo to.
     */
    suspend fun find(chosen: DeviceItem?, reopen: Boolean = false, onOpeningSpotify: () -> Unit): String {
        if (chosen != null) return onServer(chosen)
        if (local.wake()) {
            local.becomeActive()
            return PhonePlayer.PHONE_ID
        }
        val listed = if (reopen) null else thisPhone(api.devices())
        return listed?.id ?: open(onOpeningSpotify)
    }

    private suspend fun onServer(chosen: DeviceItem): String {
        val devices = api.devices()
        // Spotify nie gwarantuje stałych identyfikatorów, nazwa zmienia się rzadziej.
        val device = devices.find { it.id == chosen.id } ?: devices.find { it.name == chosen.name }
        return device?.id ?: throw SpotifyException.DeviceUnavailable()
    }

    private suspend fun open(onOpeningSpotify: () -> Unit): String {
        if (!openSpotify()) throw SpotifyNotInstalled()
        onOpeningSpotify()
        delay(RETRY_MS)
        if (local.wake(askUser = true)) return PhonePlayer.PHONE_ID
        repeat(ATTEMPTS) {
            thisPhone(api.devices())?.let { return it.id }
            delay(RETRY_MS)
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
