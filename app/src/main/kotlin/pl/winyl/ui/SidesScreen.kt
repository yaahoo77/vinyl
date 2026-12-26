package pl.winyl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pl.winyl.core.Album
import pl.winyl.core.Track
import pl.winyl.core.session.SidePlan

private const val LONG_SIDE_MS = 30 * 60_000L

@Composable
fun SidesScreen(
    ui: SidesUi,
    login: LoginUi,
    onBack: () -> Unit,
    onAssign: (trackIndex: Int, letter: Char) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FullScreen(modifier) {
        BackHeader("Podział na strony", onBack)
        when (ui) {
            SidesUi.Loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            is SidesUi.Failed -> ProblemMessage(ui.problem, login, onRetry, onLogin)
            is SidesUi.Ready -> {
                SideEditor(ui.album, ui.plan, isEnabled = !ui.isSaving, onAssign, Modifier.weight(1f))
                PrimaryButton(
                    text = when {
                        ui.isSaving -> "Zapisuję"
                        ui.isNew -> "Dodaj do kolekcji"
                        else -> "Zapisz podział"
                    },
                    onClick = onSave,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(),
                    enabled = !ui.isSaving,
                )
            }
        }
    }
}

/** Lista bez kluczy: z kluczami przewijałaby się za przeniesionym utworem. */
@Composable
private fun SideEditor(
    album: Album,
    plan: SidePlan,
    isEnabled: Boolean,
    onAssign: (trackIndex: Int, letter: Char) -> Unit,
    modifier: Modifier,
) {
    val letters = plan.letters.distinct().sorted()
    LazyColumn(modifier, contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
        item { AlbumIntro(album) }
        letters.forEach { letter ->
            val trackIndices = plan.letters.indices.filter { plan.letters[it] == letter }
            // Jedyny utwór ostatniej strony po przeniesieniu wróciłby na tę samą literę.
            val hasNext = letter < letters.last() || (trackIndices.size > 1 && letter < 'Z')
            item { SideSummary(letter, trackIndices.sumOf { plan.tracks[it].durationMs }) }
            items(trackIndices) { trackIndex ->
                MovableTrack(
                    track = plan.tracks[trackIndex],
                    previous = if (letter > 'A') letter - 1 else null,
                    next = if (hasNext) letter + 1 else null,
                    isEnabled = isEnabled,
                    onMove = { target -> onAssign(trackIndex, target) },
                )
            }
        }
    }
}

@Composable
private fun AlbumIntro(album: Album) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(album.coverUrl, Modifier.size(64.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.titleMedium,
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
        Text(
            text = "Ustaw utwory tak, jak na Twojej płycie. Strzałki przenoszą utwór na sąsiednią stronę.",
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun SideSummary(letter: Char, durationMs: Long) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Strona $letter", Modifier.weight(1f))
            Text(
                text = timeText(durationMs),
                color = WinylColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (durationMs > LONG_SIDE_MS) {
            Text(
                text = "Ponad 30 min to dużo jak na jedną stronę. Sprawdź podział.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun MovableTrack(
    track: Track,
    previous: Char?,
    next: Char?,
    isEnabled: Boolean,
    onMove: (Char) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                text = track.title,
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
        MoveButton(Icons.Filled.KeyboardArrowUp, previous, isEnabled, onMove)
        MoveButton(Icons.Filled.KeyboardArrowDown, next, isEnabled, onMove)
    }
}

/** Gdy nie ma dokąd przenieść, zostaje puste miejsce, żeby strzałki były w równych kolumnach. */
@Composable
private fun MoveButton(icon: ImageVector, target: Char?, isEnabled: Boolean, onMove: (Char) -> Unit) {
    Box(Modifier.size(48.dp)) {
        if (target != null) {
            IconButton(onClick = { onMove(target) }, enabled = isEnabled) {
                Icon(icon, contentDescription = "Przenieś na stronę $target")
            }
        }
    }
}
