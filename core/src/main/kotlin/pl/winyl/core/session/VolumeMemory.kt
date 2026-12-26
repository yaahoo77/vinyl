package pl.winyl.core.session

/** Urządzenie ściszone na czas sesji: przed sesją miało [previousPercent], my ustawiliśmy [loweredPercent]. */
data class SavedVolume(val deviceId: String, val previousPercent: Int, val loweredPercent: Int)

/**
 * Pamięć, która przeżywa zabicie procesu. Bez niej po ubiciu aplikacji w trakcie sesji
 * Spotify zostałoby ściszone na stałe. Metody są wołane po kolei, nigdy równolegle.
 */
interface VolumeMemory {
    fun load(): SavedVolume?
    fun save(volume: SavedVolume?)
}
