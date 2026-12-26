package pl.winyl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import pl.winyl.core.AlbumSummary

@Composable
fun SearchScreen(
    ui: SearchUi,
    login: LoginUi,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onPick: (AlbumSummary) -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().statusBarsPadding().padding(top = 8.dp)) {
        ScreenTitle("Dodaj płytę", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        SearchField(ui.query, onQuery, onSearch, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        when (val state = ui.state) {
            SearchState.Idle -> Message("Wpisz tytuł albumu albo wykonawcę.")
            SearchState.Loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            is SearchState.Failed -> ProblemMessage(state.problem, login, onRetry = onSearch, onLogin = onLogin)
            is SearchState.Results ->
                if (state.albums.isEmpty()) {
                    Message("Brak wyników. Sprawdź pisownię albo wpisz też wykonawcę.")
                } else {
                    Results(state, onPick)
                }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onSearch: () -> Unit, modifier: Modifier) {
    val focusManager = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier,
        placeholder = { Text("Album albo wykonawca") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Wyczyść")
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                if (query.isNotBlank()) {
                    focusManager.clearFocus()
                    onSearch()
                }
            },
        ),
        singleLine = true,
        shape = RoundedCornerShape(8.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = WinylColors.Active,
            unfocusedContainerColor = WinylColors.Active,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun Results(results: SearchState.Results, onPick: (AlbumSummary) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        items(results.albums) { album ->
            CoverRow(
                coverUrl = album.coverUrl,
                title = album.title,
                lines = listOf(
                    album.artist,
                    listOfNotNull(album.year, tracksText(album.trackCount)).joinToString(", "),
                ),
                onClick = { onPick(album) },
                note = if (album.id in results.owned) "W kolekcji" else null,
            )
        }
        item {
            Text(
                text = "Dane i okładki: Spotify",
                modifier = Modifier.padding(16.dp),
                color = WinylColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
