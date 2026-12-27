package pl.winyl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun StartScreen(
    ui: StartUi?,
    onListen: () -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
    onAdd: () -> Unit,
    onCollection: () -> Unit,
    onAlbum: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(top = 8.dp, bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScreenTitle("Winyl", Modifier.weight(1f))
            IconButton(onClick = onSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Ustawienia")
            }
        }
        if (ui != null) {
            when {
                !ui.login.isLoggedIn -> LoginPrompt(ui.login, onLogin)
                ui.albums.isEmpty() -> Message("Nie masz jeszcze żadnej płyty.") {
                    PrimaryButton("Dodaj pierwszą płytę", onAdd, Modifier.fillMaxWidth())
                }
                ui.canListen -> PrimaryButton(
                    text = "Słuchaj",
                    onClick = onListen,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 72.dp),
                    textStyle = MaterialTheme.typography.titleLarge,
                )
                else -> ManualChoice(onCollection)
            }
            AlbumShelf("Ostatnio grane", ui.recent, onAlbum)
            AlbumShelf("Twoje płyty", ui.albums, onAlbum)
        }
    }
}

@Composable
private fun LoginPrompt(login: LoginUi, onLogin: () -> Unit) {
    Message("Połącz konto Spotify Premium, żeby dodawać płyty i puszczać je z tej aplikacji.") {
        LoginButton(login, onLogin, Modifier.fillMaxWidth())
        if (login.problem != null) {
            Text(problemText(login.problem), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ManualChoice(onCollection: () -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PrimaryButton("Wybierz płytę", onCollection, Modifier.fillMaxWidth())
        Text(
            text = "Gdy nauczysz aplikację strony płyty, rozpozna ją sama. Naukę zaczniesz na ekranie płyty.",
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun AlbumShelf(title: String, albums: List<AlbumItem>, onAlbum: (String) -> Unit) {
    if (albums.isEmpty()) return
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionTitle(title, Modifier.padding(horizontal = 16.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(albums) { album -> AlbumTile(album, onClick = { onAlbum(album.id) }) }
        }
    }
}

@Composable
private fun AlbumTile(album: AlbumItem, onClick: () -> Unit) {
    Column(Modifier.width(136.dp).clickable(onClick = onClick)) {
        Cover(album.coverUrl, Modifier.size(136.dp))
        Text(
            text = album.title,
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = album.artist,
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
