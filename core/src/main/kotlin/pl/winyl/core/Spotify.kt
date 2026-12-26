package pl.winyl.core

data class Device(
    val id: String,
    val name: String,
    val type: String,
    val isActive: Boolean,
    val isRestricted: Boolean,
    val volumePercent: Int?,
    val supportsVolume: Boolean,
)

data class PlaybackState(
    val device: Device?,
    val isPlaying: Boolean,
    val track: Track?,
    val progressMs: Long,
)

interface SpotifyCatalog {
    suspend fun searchAlbums(query: String): List<AlbumSummary>
    suspend fun album(id: String): Album
}

interface SpotifyPlayer {
    suspend fun devices(): List<Device>

    /** Zwraca null, gdy Spotify nigdzie nie jest aktywne. */
    suspend fun state(): PlaybackState?
    suspend fun play(deviceId: String, trackUris: List<String>, positionMs: Long)
    suspend fun resume(deviceId: String)
    suspend fun pause(deviceId: String)
    suspend fun seek(deviceId: String, positionMs: Long)
    suspend fun setVolume(deviceId: String, percent: Int)
}

sealed class SpotifyException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NoNetwork(cause: Throwable) : SpotifyException("Brak połączenia ze Spotify", cause)

    /** Brak tokenu, token cofnięty albo wygasły po 180 dniach. Potrzebne ponowne logowanie. */
    class LoginRequired : SpotifyException("Wymagane logowanie do Spotify")
    class PremiumRequired : SpotifyException("Konto nie ma Spotify Premium")
    class DeviceUnavailable : SpotifyException("Urządzenie Spotify jest niedostępne")

    /** Chwilowy limit zapytań. */
    class RateLimited(val retryAfterSeconds: Long) : SpotifyException("Za dużo zapytań do Spotify")

    /** Wyczerpany limit konta deweloperskiego. Nie ponawiać automatycznie. */
    class QuotaExceeded(val retryAfterSeconds: Long) : SpotifyException("Wyczerpany limit API Spotify")
    class Http(val status: Int, message: String) : SpotifyException("Spotify: HTTP $status $message")
}
