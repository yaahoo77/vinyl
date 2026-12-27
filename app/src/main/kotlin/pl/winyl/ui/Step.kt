package pl.winyl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/**
 * Jeden krok słuchania albo nauki: stan u góry, akcje na dole. Gdy nie mieszczą się razem (duża czcionka, telefon
 * w poziomie), przewija się całość. [content] stoi między tytułem a [details].
 */
@Composable
internal fun Step(
    title: String,
    details: List<String>,
    modifier: Modifier = Modifier,
    isMicOn: Boolean = false,
    titleStyle: TextStyle = MaterialTheme.typography.headlineMedium,
    header: @Composable () -> Unit = {},
    content: @Composable () -> Unit = {},
    actions: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.navigationBarsPadding()) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                header()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f).semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        },
                        style = titleStyle,
                    )
                    if (isMicOn) LoadingIndicator(description = "Mikrofon działa")
                }
                content()
                details.forEach { text ->
                    Text(text, color = WinylColors.TextSecondary, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                actions()
            }
        }
    }
}

@Composable
internal fun NothingHeardStep(
    modifier: Modifier,
    header: @Composable () -> Unit = {},
    actions: @Composable () -> Unit,
) {
    Step(
        title = "Nie słychać muzyki",
        details = listOf("Połóż telefon bliżej głośnika, nie zasłaniaj mikrofonu i sprawdź, czy płyta gra."),
        modifier = modifier,
        header = header,
        actions = actions,
    )
}

@Composable
internal fun MicProblemStep(
    problem: MicProblem,
    onRetry: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier,
    header: @Composable () -> Unit = {},
) {
    when (problem) {
        MicProblem.DENIED -> Step(
            title = "Brak zgody na mikrofon",
            details = listOf(
                "Aplikacja poznaje płyty po dźwięku z mikrofonu. Dźwięk nie jest nagrywany ani wysyłany, " +
                    "podczas nauki zapisywany jest tylko odcisk.",
                "Zgodę włączysz w ustawieniach aplikacji, w uprawnieniach.",
            ),
            modifier = modifier,
            header = header,
        ) {
            PrimaryButton("Otwórz ustawienia aplikacji", onOpenAppSettings, Modifier.fillMaxWidth())
            NeutralButton("Spróbuj ponownie", onRetry, Modifier.fillMaxWidth())
        }
        MicProblem.BUSY -> Step(
            title = "Mikrofonu używa inna aplikacja",
            details = listOf("Zakończ rozmowę albo nagrywanie i spróbuj ponownie."),
            modifier = modifier,
            header = header,
        ) {
            PrimaryButton("Spróbuj ponownie", onRetry, Modifier.fillMaxWidth())
        }
    }
}
