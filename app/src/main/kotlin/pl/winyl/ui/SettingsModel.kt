package pl.winyl.ui

import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.winyl.Graph
import pl.winyl.core.SpotifyException
import pl.winyl.core.archive.ArchiveDamaged
import pl.winyl.spotify.toProblem

class SettingsModel(private val graph: Graph) : ViewModel() {
    private data class Devices(
        val others: List<DeviceItem> = emptyList(),
        val isLoading: Boolean = false,
        val problem: Problem? = null,
    )

    private val devices = MutableStateFlow(Devices())
    private var loading: Job? = null
    private val backup = MutableStateFlow<BackupUi>(BackupUi.Idle)

    val ui: StateFlow<SettingsUi?> = combine(
        graph.login.state,
        graph.settings.device,
        graph.settings.volumePercent,
        devices,
        backup,
    ) { login, device, volume, devices, backup ->
        SettingsUi(login, device, devices.others, devices.isLoading, devices.problem, volume, backup)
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

    fun exportTo(file: Uri) = useFile {
        var isDone = false
        try {
            val out = graph.resolver.openOutputStream(file, "wt") ?: throw IOException()
            BackupUi.Exported(out.use { graph.library.exportTo(it) }).also { isDone = true }
        } finally {
            // Przerwany zapis zostawia plik, który wygląda jak cała kopia.
            if (!isDone) runCatching { DocumentsContract.deleteDocument(graph.resolver, file) }
        }
    }

    fun importFrom(file: Uri) = useFile {
        val input = graph.resolver.openInputStream(file) ?: throw IOException()
        BackupUi.Imported(input.use { graph.library.importFrom(it) })
    }

    private fun useFile(action: suspend () -> BackupUi) {
        if (backup.value == BackupUi.Working) return
        backup.value = BackupUi.Working
        viewModelScope.launch {
            backup.value = try {
                withContext(Dispatchers.IO) { action() }
            } catch (_: ArchiveDamaged) {
                BackupUi.Damaged
            } catch (_: IOException) {
                BackupUi.FileFailed
            } catch (_: IllegalArgumentException) {
                // Danych tej kolekcji nie dałoby się potem odczytać, np. Spotify podało utwór o długości 0.
                BackupUi.FileFailed
            }
        }
    }
}
