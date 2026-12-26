package pl.winyl.data

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pl.winyl.core.session.SavedVolume
import pl.winyl.core.session.VolumeMemory
import pl.winyl.ui.DeviceItem

class Settings(private val prefs: SharedPreferences) {
    private val mutableVolume = MutableStateFlow(prefs.getInt(VOLUME, DEFAULT_VOLUME))
    private val mutableDevice = MutableStateFlow(readDevice())

    /** Głośność Spotify na czas sesji. */
    val volumePercent: StateFlow<Int> = mutableVolume.asStateFlow()

    /** Null: ten telefon. */
    val device: StateFlow<DeviceItem?> = mutableDevice.asStateFlow()

    fun setVolume(percent: Int) {
        prefs.edit { putInt(VOLUME, percent) }
        mutableVolume.value = percent
    }

    fun setDevice(device: DeviceItem?) {
        prefs.edit {
            putString(DEVICE_ID, device?.id)
            putString(DEVICE_NAME, device?.name)
        }
        mutableDevice.value = device
    }

    private fun readDevice(): DeviceItem? {
        val id = prefs.getString(DEVICE_ID, null) ?: return null
        return DeviceItem(id, prefs.getString(DEVICE_NAME, null) ?: id)
    }

    private companion object {
        const val VOLUME = "volume"
        const val DEVICE_ID = "device_id"
        const val DEVICE_NAME = "device_name"
        const val DEFAULT_VOLUME = 20
    }
}

/** Zapis jest synchroniczny (commit), bo musi być na dysku, zanim Spotify dostanie polecenie ściszenia. */
class PrefsVolumeMemory(private val prefs: SharedPreferences) : VolumeMemory {
    override fun load(): SavedVolume? {
        val deviceId = prefs.getString(DEVICE_ID, null) ?: return null
        return SavedVolume(deviceId, prefs.getInt(PREVIOUS, 0), prefs.getInt(LOWERED, 0))
    }

    override fun save(volume: SavedVolume?) = prefs.edit(commit = true) {
        clear()
        if (volume != null) {
            putString(DEVICE_ID, volume.deviceId)
            putInt(PREVIOUS, volume.previousPercent)
            putInt(LOWERED, volume.loweredPercent)
        }
    }

    private companion object {
        const val DEVICE_ID = "device_id"
        const val PREVIOUS = "previous"
        const val LOWERED = "lowered"
    }
}
