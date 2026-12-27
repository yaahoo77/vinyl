package pl.winyl.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ListenScreen(
    ui: ListenUi,
    onStop: () -> Unit,
    onAgain: () -> Unit,
    onAdd: () -> Unit,
    onCollection: () -> Unit,
    onAlbum: (String) -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FullScreen(modifier) {
        BackHeader("Słuchanie", onStop)
        val step = Modifier.weight(1f)
        when (ui) {
            ListenUi.Waiting -> Step(
                title = "Opuść igłę",
                details = listOf("Czekam na muzykę. Telefon połóż blisko głośnika."),
                modifier = step,
                isWorking = true,
            ) {
                NeutralButton("Zatrzymaj", onStop, Modifier.fillMaxWidth())
            }
            ListenUi.Preparing -> Step(
                title = "Przygotowuję Spotify",
                details = listOf("Za chwilę włączę mikrofon. Jeśli otworzy się Spotify, zgódź się na sterowanie i wróć tutaj."),
                modifier = step,
                isWorking = true,
            ) {
                NeutralButton("Zatrzymaj", onStop, Modifier.fillMaxWidth())
            }
            is ListenUi.SpotifyFailed -> Step(
                title = "Nie mogę puścić Spotify",
                details = listOf(problemText(ui.problem)),
                modifier = step,
            ) {
                PrimaryButton("Spróbuj ponownie", onAgain, Modifier.fillMaxWidth())
            }
            ListenUi.Listening -> Step(
                title = "Rozpoznaję płytę",
                details = listOf("Potrwa to ok. 10-15 s."),
                modifier = step,
                isWorking = true,
            ) {
                NeutralButton("Zatrzymaj", onStop, Modifier.fillMaxWidth())
            }
            ListenUi.Unknown -> Step(
                title = "Nie znam tej płyty",
                details = listOf("Płyta z kolekcji bez nauki też jest nieznana. Możesz ją wybrać ręcznie."),
                modifier = step,
            ) {
                PrimaryButton("Dodaj do kolekcji", onAdd, Modifier.fillMaxWidth())
                NeutralButton("Wybierz ręcznie", onCollection, Modifier.fillMaxWidth())
                NeutralButton("Posłuchaj jeszcze raz", onAgain, Modifier.fillMaxWidth())
            }
            ListenUi.NothingHeard -> NothingHeardStep(step) {
                PrimaryButton("Posłuchaj jeszcze raz", onAgain, Modifier.fillMaxWidth())
                NeutralButton("Wybierz ręcznie", onCollection, Modifier.fillMaxWidth())
            }
            is ListenUi.SideOnly -> Step(
                title = "To ${ui.title}, strona ${ui.side}, ale nie wiem, które miejsce",
                details = listOf(ui.artist, "Otwórz płytę i dotknij utworu, który teraz gra."),
                modifier = step,
                titleStyle = MaterialTheme.typography.titleLarge,
                header = { Cover(ui.coverUrl, Modifier.size(136.dp), RoundedCornerShape(8.dp)) },
            ) {
                PrimaryButton("Otwórz płytę", { onAlbum(ui.albumId) }, Modifier.fillMaxWidth())
                NeutralButton("Posłuchaj jeszcze raz", onAgain, Modifier.fillMaxWidth())
            }
            is ListenUi.Failed -> MicProblemStep(ui.problem, onAgain, onOpenAppSettings, step)
        }
    }
}
