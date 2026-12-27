package pl.winyl.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.winyl.Graph
import pl.winyl.core.SpotifyException
import pl.winyl.spotify.toProblem

class SettingsModel(private val graph: Graph) : ViewModel() {
    private data class Devices(
        val others: List<DeviceItem> = emptyList(),
        val isLoading: Boolean = false,
        val problem: Problem? = null,
    )

    private val devices = MutableStateFlow(Devices())
    private var loading: Job? = null

    val ui: StateFlow<SettingsUi?> = combine(
        graph.login.state,
        graph.settings.device,
        graph.settings.volumePercent,
        combine(devices, graph.localSpotify.problem, ::Pair),
        graph.backup.state,
    ) { login, device, volume, (devices, wakeProblem), backup ->
        SettingsUi(login, device, devices.others, devices.isLoading, devices.problem, wakeProblem, volume, backup)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            graph.login.state.map { it.isLoggedIn }.distinctUntilChanged().collect { isLoggedIn ->
                if (isLoggedIn) refreshDevices() else devices.value = Devices()
            }
        }
    }

    fun refreshDevices() {
        loading?.cancel()
        devices.value = devices.value.copy(isLoading = true, problem = null)
        loading = viewModelScope.launch {
            devices.value = try {
                val all = graph.spotify.devices()
                val phone = graph.finder.thisPhone(all)
                Devices(all.filter { it.id != phone?.id && !it.isRestricted }.map { DeviceItem(it.id, it.name) })
            } catch (e: SpotifyException) {
                devices.value.copy(isLoading = false, problem = e.toProblem())
            }
        }
    }

    fun setDevice(device: DeviceItem?) = graph.settings.setDevice(device)

    fun setVolume(percent: Int) {
        graph.settings.setVolume(percent)
        graph.playback.setVolume(percent)
    }

    fun logout() = graph.logout()

    fun exportTo(file: Uri) = graph.backup.exportTo(file)

    fun importFrom(file: Uri) = graph.backup.importFrom(file)

    override fun onCleared() = graph.backup.forgetResult()
}
