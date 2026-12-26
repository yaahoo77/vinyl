package pl.winyl.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private enum class Section(val title: String) { ALBUMS("Płyty"), ARTISTS("Wykonawcy"), HISTORY("Historia") }

private val listPadding = PaddingValues(top = 8.dp, bottom = 16.dp)

@Composable
fun CollectionScreen(
    ui: CollectionUi?,
    onAdd: () -> Unit,
    onAlbum: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable { mutableStateOf(Section.ALBUMS) }
    var artist by rememberSaveable { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxSize().statusBarsPadding().padding(top = 8.dp)) {
        ScreenTitle("Kolekcja", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        SectionTabs(
            selected = section,
            onSelect = {
                section = it
                artist = null
            },
        )
        if (ui != null) {
            when (section) {
                Section.ALBUMS -> Albums(ui.albums, onAdd, onAlbum)
                Section.ARTISTS -> Artists(ui.albums, artist, onArtist = { artist = it }, onAlbum)
                Section.HISTORY -> History(ui.history, onAlbum)
            }
        }
    }
}

@Composable
private fun SectionTabs(selected: Section, onSelect: (Section) -> Unit) {
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Section.entries.forEach { section ->
            val isSelected = section == selected
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(section) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = section.title,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (isSelected) WinylColors.Text else WinylColors.Surface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    color = if (isSelected) Color.Black else WinylColors.TextSecondary,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}

@Composable
private fun Albums(albums: List<AlbumItem>, onAdd: () -> Unit, onAlbum: (String) -> Unit) {
    if (albums.isEmpty()) {
        Message("Nie masz jeszcze żadnej płyty.") { PrimaryButton("Dodaj płytę", onAdd) }
    } else {
        LazyColumn(contentPadding = listPadding) {
            items(albums) { album -> AlbumRow(album, listOf(album.artist, countsText(album)), onAlbum) }
        }
    }
}

@Composable
private fun Artists(
    albums: List<AlbumItem>,
    selected: String?,
    onArtist: (String?) -> Unit,
    onAlbum: (String) -> Unit,
) {
    val byArtist = albums.groupBy { it.artist }
    // Wykonawca znika z listy razem z ostatnią płytą, a wybór mógł zostać z wcześniej.
    val selectedAlbums = selected?.let { byArtist[it] }
    val artistsPosition = rememberLazyListState()
    BackHandler(enabled = selectedAlbums != null) { onArtist(null) }

    when {
        albums.isEmpty() -> Message("Wykonawcy pojawią się po dodaniu płyty.")
        selected != null && selectedAlbums != null -> Column {
            BackHeader(selected, onBack = { onArtist(null) })
            LazyColumn(contentPadding = listPadding) {
                items(selectedAlbums) { album ->
                    AlbumRow(album, listOfNotNull(album.year, countsText(album)), onAlbum)
                }
            }
        }
        else -> LazyColumn(state = artistsPosition, contentPadding = listPadding) {
            items(byArtist.toList()) { (artist, artistAlbums) ->
                CoverRow(
                    coverUrl = artistAlbums.first().coverUrl,
                    title = artist,
                    lines = listOf(albumsText(artistAlbums.size)),
                    onClick = { onArtist(artist) },
                    coverShape = CircleShape,
                )
            }
        }
    }
}

@Composable
private fun History(history: List<HistoryItem>, onAlbum: (String) -> Unit) {
    if (history.isEmpty()) {
        Message("Tu pojawią się odsłuchane strony płyt.")
    } else {
        LazyColumn(contentPadding = listPadding) {
            items(history) { item ->
                CoverRow(
                    coverUrl = item.coverUrl,
                    title = item.title,
                    lines = listOf("Strona ${item.side}", playedAtText(item.playedAtMs)),
                    onClick = { onAlbum(item.albumId) },
                )
            }
        }
    }
}

@Composable
private fun AlbumRow(album: AlbumItem, lines: List<String>, onAlbum: (String) -> Unit) {
    CoverRow(album.coverUrl, album.title, lines, onClick = { onAlbum(album.id) })
}

private fun countsText(album: AlbumItem) = "${sidesText(album.sideCount)}, ${playsText(album.playCount)}"
