package pl.winyl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private val MOVES_S = listOf(-5, -1, 1, 5)

@Composable
fun BoundariesScreen(
    ui: BoundariesUi,
    onBack: () -> Unit,
    onMove: (trackIndex: Int, deltaMs: Long) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FullScreen(modifier) {
        BackHeader("Początki utworów", onBack)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
            item { BoundariesIntro(ui.title, ui.side) }
            itemsIndexed(ui.tracks) { trackIndex, track ->
                BoundaryRow(track, onMove = { deltaMs -> onMove(trackIndex, deltaMs) })
            }
            // Tekst przycisku ma 12 dp własnego odstępu, więc z 4 dp stoi równo z tytułami.
            item { QuietButton("Przywróć wyliczone", onReset, Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) }
        }
        PrimaryButton("Zapisz", onSave, Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding())
    }
}

@Composable
private fun BoundariesIntro(title: String, side: Char) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("Strona $side", color = WinylColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = "Popraw, jeśli Spotify zaczyna w złym miejscu utworu. " +
                "Gdy Spotify wyprzedza płytę, ustaw późniejszy początek.",
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun BoundaryRow(track: BoundaryItem, onMove: (deltaMs: Long) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = track.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(timeText(track.startMs), style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MOVES_S.forEach { move ->
                val deltaMs = move * 1_000L
                val description = "${track.title}, ${abs(move)} s ${if (move < 0) "wcześniej" else "później"}"
                NeutralButton(
                    text = if (move < 0) "$move s" else "+$move s",
                    onClick = { onMove(deltaMs) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = description },
                    enabled = track.startMs + deltaMs in track.minMs..track.maxMs,
                    contentPadding = PaddingValues(0.dp),
                )
            }
        }
    }
}
