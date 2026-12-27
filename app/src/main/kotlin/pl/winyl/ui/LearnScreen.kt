package pl.winyl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Wcześniej „Strona się skończyła” byłoby najpewniej pomyłką i zepsułoby naukę. */
private const val FINISH_FROM_PERCENT = 80

@Composable
fun LearnScreen(
    ui: LearnUi,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    onNextSide: () -> Unit,
    onBoundaries: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FullScreen(modifier) {
        BackHeader("Nauka płyty", onBack)
        val step = Modifier.weight(1f)
        val header = @Composable { SideToLearn(ui) }
        when (val state = ui.state) {
            LearnState.Ready -> Ready(ui.expectedMs, onStart, step, header)
            LearnState.Preparing -> Step(
                title = "Zatrzymuję Spotify",
                details = listOf("Nie opuszczaj jeszcze igły."),
                modifier = step,
                isWorking = true,
                header = header,
            ) {
                NeutralButton("Przerwij", onCancel, Modifier.fillMaxWidth())
            }
            LearnState.Waiting -> Step(
                title = "Opuść igłę na początek strony",
                details = listOf("Nauka zacznie się sama, gdy zagra muzyka."),
                modifier = step,
                isWorking = true,
                header = header,
            ) {
                NeutralButton("Przerwij", onCancel, Modifier.fillMaxWidth())
            }
            is LearnState.Learning -> Learning(state, ui.expectedMs, onFinish, onCancel, step, header)
            LearnState.Learned -> Learned(ui, onBack, onNextSide, onBoundaries, step, header)
            is LearnState.Interrupted -> Step(
                title = "Nauka przerwana",
                details = listOf(
                    "Usłyszano ${timeText(state.heardMs)} z ${timeText(ui.expectedMs)}. Nic nie zapisano.",
                ),
                modifier = step,
                header = header,
            ) {
                PrimaryButton("Zacznij od nowa", onStart, Modifier.fillMaxWidth())
            }
            LearnState.NothingHeard -> NothingHeardStep(step, header) {
                PrimaryButton("Spróbuj ponownie", onStart, Modifier.fillMaxWidth())
            }
            is LearnState.Failed -> MicProblemStep(state.problem, onStart, onOpenAppSettings, step, header)
        }
    }
}

@Composable
private fun SideToLearn(ui: LearnUi) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(ui.coverUrl, Modifier.size(96.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = ui.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = ui.artist,
                color = WinylColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("Strona ${ui.side}", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Ready(expectedMs: Long, onStart: () -> Unit, modifier: Modifier, header: @Composable () -> Unit) {
    Step(
        title = "Zanim zaczniesz",
        details = listOf("Potrwa to ${aboutMinutesText(expectedMs)}. Spotify będzie w tym czasie milczeć."),
        modifier = modifier,
        header = header,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "1. Połóż telefon blisko głośnika.",
                    "2. Dotknij „Zacznij”.",
                    "3. Opuść igłę na początek strony.",
                ).forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }
        },
    ) {
        PrimaryButton("Zacznij", onStart, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Learning(
    state: LearnState.Learning,
    expectedMs: Long,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
    header: @Composable () -> Unit,
) {
    var isConfirmingCancel by rememberSaveable { mutableStateOf(false) }

    Step(
        title = if (state.isSilent) "Cisza" else "Uczę się",
        details = listOf("Ekran można zgasić. Po wyjściu z tego widoku nauka trwa dalej w tle."),
        modifier = modifier,
        isWorking = true,
        header = header,
        content = { TimeProgress(state.heardMs, expectedMs) },
    ) {
        if (state.heardMs * 100 >= expectedMs * FINISH_FROM_PERCENT) {
            NeutralButton("Strona się skończyła", onFinish, Modifier.fillMaxWidth())
        }
        QuietButton("Przerwij", { isConfirmingCancel = true }, Modifier.fillMaxWidth())
    }

    if (isConfirmingCancel) {
        ConfirmDialog(
            title = "Przerwać naukę?",
            text = "Nic się nie zapisze. Naukę tej strony trzeba będzie zacząć od nowa.",
            confirmText = "Przerwij naukę",
            onConfirm = onCancel,
            onDismiss = { isConfirmingCancel = false },
            dismissText = "Ucz dalej",
        )
    }
}

@Composable
private fun Learned(
    ui: LearnUi,
    onDone: () -> Unit,
    onNextSide: () -> Unit,
    onBoundaries: () -> Unit,
    modifier: Modifier,
    header: @Composable () -> Unit,
) {
    Step(
        title = "Strona ${ui.side} nauczona",
        details = listOf("Początki utworów wyliczono z ciszy na płycie i czasów na Spotify. Możesz je poprawić."),
        modifier = modifier,
        header = header,
    ) {
        if (ui.nextSide != null) {
            PrimaryButton("Naucz stronę ${ui.nextSide}", onNextSide, Modifier.fillMaxWidth())
            NeutralButton("Popraw początki utworów", onBoundaries, Modifier.fillMaxWidth())
            NeutralButton("Gotowe", onDone, Modifier.fillMaxWidth())
        } else {
            PrimaryButton("Gotowe", onDone, Modifier.fillMaxWidth())
            NeutralButton("Popraw początki utworów", onBoundaries, Modifier.fillMaxWidth())
        }
    }
}
