package pl.winyl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import pl.winyl.R

private val MIN_COVER = 120.dp

@Composable
fun PlayerScreen(
    ui: PlayerUi,
    login: LoginUi,
    onClose: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    onNextSide: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    onOpenInSpotify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FullScreen(modifier) {
        TopBar(ui.albumTitle, onClose, onOpenInSpotify)
        BoxWithConstraints(Modifier.weight(1f).navigationBarsPadding()) {
            val viewportHeight = constraints.maxHeight
            Box(Modifier.verticalScroll(rememberScrollState())) {
                CoverWithDetails(viewportHeight, ui.coverUrl) {
                    TrackDetails(ui, login)
                    Controls(ui, login, onPause, onResume, onEnd, onNextSide, onRetry, onLogin)
                }
            }
        }
    }
}

@Composable
private fun TopBar(albumTitle: String, onClose: () -> Unit, onOpenInSpotify: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Zwiń odtwarzacz")
        }
        Text(
            text = albumTitle,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onOpenInSpotify) {
            Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = "Otwórz w Spotify")
        }
    }
}

/**
 * Okładka dostaje miejsce, które zostaje po reszcie treści, więc na niskim ekranie maleje. Gdy i to nie wystarcza
 * (duża czcionka, telefon w poziomie), układ jest wyższy od ekranu i przewija go rodzic.
 */
@Composable
private fun CoverWithDetails(viewportHeight: Int, coverUrl: String?, details: @Composable () -> Unit) {
    Layout(
        content = {
            Cover(coverUrl, shape = RoundedCornerShape(8.dp))
            Column(verticalArrangement = Arrangement.SpaceAround) { details() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val maxCover = (width - 2 * 16.dp.roundToPx()).coerceAtLeast(0)
        val minCover = MIN_COVER.roundToPx().coerceAtMost(maxCover)
        val coverSize = (viewportHeight - measurables[1].minIntrinsicHeight(width)).coerceIn(minCover, maxCover)
        val cover = measurables[0].measure(Constraints.fixed(coverSize, coverSize))
        val rest = measurables[1].measure(
            Constraints(
                minWidth = width,
                maxWidth = width,
                minHeight = (viewportHeight - coverSize).coerceAtLeast(0),
            ),
        )
        layout(width, coverSize + rest.height) {
            cover.placeRelative((width - coverSize) / 2, 0)
            rest.placeRelative(0, coverSize)
        }
    }
}

@Composable
private fun TrackDetails(ui: PlayerUi, login: LoginUi) {
    // Po zakończeniu miejsce na płycie nie jest już śledzone, więc nie pokazujemy go jako bieżącego.
    val place = if (ui.status.isOver) "" else ", utwór ${ui.trackNumber} z ${ui.trackCount}"
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Text(
            text = ui.trackTitle,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = ui.artist,
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "Strona ${ui.side}$place",
            modifier = Modifier.padding(top = 8.dp),
            color = WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!ui.status.isOver) Progress(ui.positionMs, ui.durationMs, Modifier.padding(top = 16.dp))
        Status(ui, login, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Progress(positionMs: Long, durationMs: Long, modifier: Modifier) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(WinylColors.Active)) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(WinylColors.Text))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(positionMs, durationMs).forEach { ms ->
                Text(timeText(ms), color = WinylColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun Status(ui: PlayerUi, login: LoginUi, modifier: Modifier) {
    // Kłopot w trakcie grania stoi obok stanu, a nie zamiast niego: muzyka mogła nie przerwać.
    val passingProblem = ui.problem.takeUnless { ui.status.isOver }
    Column(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            text = login.problem?.takeIf { ui.needsLogin }?.let(::problemText) ?: statusText(ui),
            color = if (ui.status == PlayerStatus.PLAYING) WinylColors.Green else WinylColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
            // Stała wysokość, żeby okładka nie zmieniała rozmiaru razem z długością komunikatu.
            minLines = if (passingProblem == null) 2 else 1,
        )
        if (passingProblem != null) {
            Text(problemText(passingProblem), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Controls(
    ui: PlayerUi,
    login: LoginUi,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    onNextSide: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.heightIn(min = 72.dp), contentAlignment = Alignment.Center) {
            when {
                ui.status.isOver -> OverAction(ui, login, onNextSide, onRetry, onLogin)
                ui.status == PlayerStatus.PLAYING || ui.status == PlayerStatus.PAUSED ->
                    PlayPauseButton(ui.status == PlayerStatus.PAUSED, onPause, onResume, size = 72.dp)
                // Przed startem nie ma jeszcze czego wstrzymać.
                else -> LoadingIndicator()
            }
        }
        QuietButton("Zakończ", onEnd)
    }
}

@Composable
private fun OverAction(
    ui: PlayerUi,
    login: LoginUi,
    onNextSide: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
) {
    when {
        ui.status == PlayerStatus.SIDE_FINISHED && ui.nextSide != null ->
            PrimaryButton("Puść stronę ${ui.nextSide}", onNextSide)
        ui.needsLogin -> LoginButton(login, onLogin)
        else -> PrimaryButton("Puść ponownie", onRetry)
    }
}
