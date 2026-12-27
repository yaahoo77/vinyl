package pl.winyl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Liczba pozycji suwaka między 0 a 100 przy skoku co 5. */
private const val VOLUME_STEPS = 19

@Composable
fun SettingsScreen(
    ui: SettingsUi,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onDevice: (DeviceItem?) -> Unit,
    onRefreshDevices: () -> Unit,
    onVolume: (Int) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onCopyJournal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FullScreen(modifier) {
        BackHeader("Ustawienia", onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Account(ui.login, onLogin, onLogout)
            // Listę urządzeń podaje Spotify, więc bez konta nie ma z czego wybierać.
            if (ui.login.isLoggedIn) Devices(ui, onDevice, onRefreshDevices)
            Volume(ui.volumePercent, onVolume)
            Backup(ui.backup, onExport, onImport)
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("Gdy coś nie działa")
                SecondaryText("Dziennik mówi, co Winyl kazał Spotify i co z tego wyszło. Nie ma w nim haseł ani dźwięku.")
                NeutralButton("Skopiuj dziennik", onCopyJournal, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Account(login: LoginUi, onLogin: () -> Unit, onLogout: () -> Unit) {
    var isConfirmingLogout by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Konto Spotify")
        if (login.isLoggedIn) {
            SecondaryText("Połączono")
            NeutralButton("Rozłącz", onClick = { isConfirmingLogout = true })
        } else {
            SecondaryText("Bez połączenia nie da się dodawać ani puszczać płyt.")
            PrimaryButton(
                text = if (login.isFinishing) "Kończę logowanie" else "Połącz",
                onClick = onLogin,
                enabled = !login.isFinishing,
            )
        }
        if (login.problem != null) Text(problemText(login.problem), style = MaterialTheme.typography.bodyMedium)
    }

    if (isConfirmingLogout) {
        ConfirmDialog(
            title = "Rozłączyć konto Spotify?",
            text = "Żeby znowu dodawać i puszczać płyty, trzeba będzie połączyć je ponownie.",
            confirmText = "Rozłącz",
            onConfirm = onLogout,
            onDismiss = { isConfirmingLogout = false },
        )
    }
}

@Composable
private fun Devices(ui: SettingsUi, onDevice: (DeviceItem?) -> Unit, onRefresh: () -> Unit) {
    val selected = ui.selectedDevice
    val isListKnown = !ui.isLoadingDevices && ui.devicesProblem == null

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitle("Urządzenie", Modifier.weight(1f))
            if (ui.isLoadingDevices) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            } else {
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Odśwież listę urządzeń")
                }
            }
        }
        Column(Modifier.selectableGroup()) {
            DeviceRow("Ten telefon", isSelected = selected == null, onClick = { onDevice(null) })
            ui.otherDevices.forEach { device ->
                DeviceRow(device.name, isSelected = device.id == selected?.id, onClick = { onDevice(device) })
            }
            if (selected != null && ui.otherDevices.none { it.id == selected.id }) {
                DeviceRow(
                    name = selected.name,
                    isSelected = true,
                    onClick = { onDevice(selected) },
                    note = if (isListKnown) "Niedostępne" else null,
                )
            }
        }
        val hint = when {
            ui.devicesProblem != null -> problemText(ui.devicesProblem)
            selected == null && ui.wakeProblem != null ->
                "Nie mogę obudzić Spotify w tle (${ui.wakeProblem}), więc otwieram je na ekranie."
            isListKnown && ui.otherDevices.isEmpty() -> "Inne urządzenia pojawią się, gdy włączysz na nich Spotify."
            else -> null
        }
        if (hint != null) SecondaryText(hint, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Composable
private fun DeviceRow(name: String, isSelected: Boolean, onClick: () -> Unit, note: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = isSelected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) SecondaryText(note)
        }
    }
}

@Composable
private fun Volume(volumePercent: Int, onVolume: (Int) -> Unit) {
    // Zapis dopiero po puszczeniu suwaka, więc w trakcie przesuwania wartość żyje tutaj.
    var volume by remember(volumePercent) { mutableFloatStateOf(volumePercent.toFloat()) }
    val label = "${volume.roundToInt()}%"

    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Głośność podczas słuchania")
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = volume,
            onValueChange = { volume = it },
            modifier = Modifier.semantics {
                contentDescription = "Głośność podczas słuchania"
                stateDescription = label
            },
            valueRange = 0f..100f,
            steps = VOLUME_STEPS,
            onValueChangeFinished = { onVolume(volume.roundToInt()) },
            colors = SliderDefaults.colors(
                thumbColor = WinylColors.Text,
                activeTrackColor = WinylColors.Text,
                activeTickColor = Color.Transparent,
                inactiveTrackColor = WinylColors.Active,
                inactiveTickColor = Color.Transparent,
            ),
        )
        SecondaryText("Po zakończeniu wraca poprzednia głośność.")
    }
}

@Composable
private fun Backup(backup: BackupUi, onExport: () -> Unit, onImport: () -> Unit) {
    val isWorking = backup == BackupUi.Working
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Kopia kolekcji")
        SecondaryText("Plik zawiera płyty, historię odsłuchów i naukę. Logowania do Spotify w nim nie ma.")
        SecondaryText("Przy imporcie płyty z pliku zastąpią te same płyty w kolekcji.")
        // Nad przyciskami, bo pod nimi wynik pojawiałby się poza dolną krawędzią ekranu.
        backupText(backup)?.let { status ->
            Row(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isWorking) LoadingIndicator()
                Text(status, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val button = Modifier.weight(1f)
            val padding = PaddingValues(horizontal = 8.dp)
            NeutralButton("Eksportuj", onExport, button, enabled = !isWorking, contentPadding = padding)
            NeutralButton("Importuj", onImport, button, enabled = !isWorking, contentPadding = padding)
        }
    }
}

@Composable
private fun SecondaryText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = WinylColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
}
