package pl.winyl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pl.winyl.R
import pl.winyl.core.Album
import pl.winyl.core.Side
import pl.winyl.core.Track

/** Powyżej tej skali czcionki tytuł strony i przyciski nie mieszczą się w jednym wierszu. */
private const val STACKED_FONT_SCALE = 1.3f

@Composable
fun AlbumScreen(
    ui: AlbumUi?,
    onBack: () -> Unit,
    onPlay: (sideIndex: Int, trackIndex: Int) -> Unit,
    onLearn: (sideIndex: Int) -> Unit,
    onBoundaries: (sideIndex: Int) -> Unit,
    onEditSides: () -> Unit,
    onDelete: () -> Unit,
    onOpenInSpotify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isConfirmingDelete by rememberSaveable { mutableStateOf(false) }

    FullScreen(modifier) {
        BackHeader("Płyta", onBack)
        if (ui != null) {
            val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 8.dp, bottom = navigationBar + 16.dp),
            ) {
                item { AlbumSummaryHeader(ui.album, ui.playCount) }
                ui.sides.forEachIndexed { sideIndex, side ->
                    item {
                        SideHeader(
                            side = side,
                            isPrimary = sideIndex == 0,
                            isLearned = side.letter in ui.learnedSides,
                            onPlay = { onPlay(sideIndex, 0) },
                            onLearn = { onLearn(sideIndex) },
                            onBoundaries = { onBoundaries(sideIndex) },
                        )
                    }
                    itemsIndexed(side.tracks) { trackIndex, track ->
                        TrackRow(
                            track = track,
                            isPlaying = track.uri == ui.playingUri,
                            onClick = { onPlay(sideIndex, trackIndex) },
                        )
                    }
                }
                item {
                    Column(Modifier.padding(top = 32.dp)) {
                        ActionRow(rememberVectorPainter(Icons.Filled.Edit), "Zmień podział stron", onEditSides)
                        ActionRow(painterResource(R.drawable.ic_open_in_new), "Otwórz w Spotify", onOpenInSpotify)
                        ActionRow(
                            icon = rememberVectorPainter(Icons.Filled.Delete),
                            text = "Usuń z kolekcji",
                            onClick = { isConfirmingDelete = true },
                        )
                    }
                }
            }
        }
    }

    if (ui != null && isConfirmingDelete) {
        ConfirmDialog(
            title = "Usunąć płytę?",
            text = "„${ui.album.title}” zniknie z kolekcji razem z historią odsłuchów i nauką tej płyty.",
            confirmText = "Usuń",
            onConfirm = onDelete,
            onDismiss = { isConfirmingDelete = false },
        )
    }
}

@Composable
private fun AlbumSummaryHeader(album: Album, playCount: Int) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(album.coverUrl, Modifier.size(136.dp), RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = album.artist,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(album.year, playsText(playCount)).joinToString(", "),
                    color = WinylColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Text(
            text = "Dotknij utworu, żeby zacząć od niego.",
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun SideHeader(
    side: Side,
    isPrimary: Boolean,
    isLearned: Boolean,
    onPlay: () -> Unit,
    onLearn: () -> Unit,
    onBoundaries: () -> Unit,
) {
    val title = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp)
    // Tekst przycisku ma 12 dp własnego odstępu, więc z 4 dp stoi równo z tytułem strony.
    val actions = Modifier.padding(horizontal = 4.dp)
    Column {
        if (LocalDensity.current.fontScale > STACKED_FONT_SCALE) {
            Column(title, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SideTitle(side, isLearned)
                PlaySideButton(isPrimary, onPlay)
            }
            Column(actions) { LearnButtons(isLearned, onLearn, onBoundaries) }
        } else {
            Row(title, verticalAlignment = Alignment.CenterVertically) {
                SideTitle(side, isLearned, Modifier.weight(1f))
                PlaySideButton(isPrimary, onPlay)
            }
            Row(actions) { LearnButtons(isLearned, onLearn, onBoundaries) }
        }
    }
}

@Composable
private fun LearnButtons(isLearned: Boolean, onLearn: () -> Unit, onBoundaries: () -> Unit) {
    val style = MaterialTheme.typography.titleSmall
    QuietButton(if (isLearned) "Naucz ponownie" else "Naucz", onLearn, textStyle = style)
    if (isLearned) QuietButton("Popraw początki", onBoundaries, textStyle = style)
}

@Composable
private fun SideTitle(side: Side, isLearned: Boolean, modifier: Modifier = Modifier) {
    Column(modifier) {
        SectionTitle("Strona ${side.letter}")
        Text(
            text = "${if (isLearned) "Nauczona" else "Bez nauki"}, ${timeText(side.durationMs)}",
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PlaySideButton(isPrimary: Boolean, onPlay: () -> Unit) {
    if (isPrimary) PrimaryButton("Puść stronę", onPlay) else NeutralButton("Puść stronę", onPlay)
}

@Composable
private fun TrackRow(track: Track, isPlaying: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { if (isPlaying) selected = true }
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = track.title,
            modifier = Modifier.weight(1f),
            color = if (isPlaying) WinylColors.Green else WinylColors.Text,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = timeText(track.durationMs),
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ActionRow(icon: Painter, text: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = WinylColors.TextSecondary)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
