package pl.winyl.ui

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.winyl.core.session.SidePlan

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class ScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    @Before
    fun setUp() = Mocks.installCovers(ApplicationProvider.getApplicationContext<Context>())

    private fun show(screen: @Composable () -> Unit) = compose.setContent { WinylTheme { screen() } }

    private fun assertCalls(vararg expected: String) = compose.runOnIdle { assertEquals(expected.toList(), calls) }

    @Composable
    private fun Player(ui: PlayerUi, modifier: Modifier = Modifier) {
        PlayerScreen(
            ui = ui,
            login = LoginUi(isLoggedIn = false),
            onClose = { calls += "zwiń" },
            onPause = { calls += "pauza" },
            onResume = { calls += "wznów" },
            onEnd = { calls += "zakończ" },
            onNextSide = { calls += "następna strona" },
            onRetry = { calls += "ponów" },
            onLogin = { calls += "zaloguj" },
            onOpenInSpotify = { calls += "otwórz" },
            modifier = modifier,
        )
    }

    @Test
    fun `przycisk pauzy zmienia się w wznowienie`() {
        var ui by mutableStateOf(Mocks.player)
        show { Player(ui) }
        compose.onNodeWithContentDescription("Wznów").assertDoesNotExist()
        compose.onNodeWithContentDescription("Pauza").performClick()
        assertCalls("pauza")

        compose.runOnIdle { ui = ui.copy(status = PlayerStatus.PAUSED) }
        compose.onNodeWithContentDescription("Pauza").assertDoesNotExist()
        compose.onNodeWithContentDescription("Wznów").performClick()
        assertCalls("pauza", "wznów")
    }

    @Test
    fun `odtwarzacz ma tylko cztery przyciski, bez następny i poprzedni`() {
        show { Player(Mocks.player) }
        listOf("Zwiń odtwarzacz", "Otwórz w Spotify", "Pauza").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        compose.onNodeWithText("Zakończ").assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(4)
    }

    @Test
    fun `przed startem nie ma czego wstrzymać`() {
        show { Player(Mocks.player.copy(status = PlayerStatus.STARTING)) }
        compose.onNodeWithContentDescription("Pauza").assertDoesNotExist()
        compose.onNodeWithContentDescription("Wznów").assertDoesNotExist()
        compose.onNodeWithText("Zakończ").performClick()
        assertCalls("zakończ")
    }

    @Test
    fun `po stronie A można puścić stronę B`() {
        show { Player(Mocks.player.copy(status = PlayerStatus.SIDE_FINISHED, nextSide = 'B')) }
        compose.onNodeWithText("Puść ponownie").assertDoesNotExist()
        compose.onNodeWithText("Puść stronę B").performClick()
        assertCalls("następna strona")
    }

    @Test
    fun `brak logowania w odtwarzaczu prowadzi do Spotify`() {
        show { Player(Mocks.player.copy(status = PlayerStatus.FAILED, problem = Problem.LoginRequired)) }
        compose.onNodeWithText("Puść ponownie").assertDoesNotExist()
        compose.onNodeWithText("Połącz ze Spotify").performClick()
        assertCalls("zaloguj")
    }

    /** 568 dp to ekran 640 dp bez paska stanu i trzech przycisków systemowych. */
    @Test
    fun `odtwarzacz mieści się na małym telefonie bez przewijania`() {
        var status by mutableStateOf(PlayerStatus.PLAYING)
        show { Player(Mocks.player.copy(status = status, nextSide = 'B'), Modifier.height(568.dp)) }
        PlayerStatus.entries.forEach {
            compose.runOnIdle { status = it }
            val bottom = compose.onNodeWithText("Zakończ").getUnclippedBoundsInRoot().bottom
            assertTrue("$it: $bottom", bottom <= 568.dp)
        }
    }

    @Test
    fun `mini-odtwarzacz po zakończeniu nie ma przycisku`() {
        var ui by mutableStateOf(Mocks.player)
        show { MiniPlayer(ui, { calls += "otwórz" }, { calls += "pauza" }, { calls += "wznów" }) }
        compose.onNodeWithContentDescription("Pauza").performClick()
        assertCalls("pauza")

        compose.runOnIdle { ui = ui.copy(status = PlayerStatus.SIDE_FINISHED) }
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNodeWithText("Koniec strony A.").performClick()
        assertCalls("pauza", "otwórz")
    }

    @Test
    fun `wyszukiwanie rusza z klawiatury, a brak logowania prowadzi do Spotify`() {
        var ui by mutableStateOf(SearchUi("", SearchState.Idle))
        show {
            SearchScreen(
                ui = ui,
                login = LoginUi(isLoggedIn = false),
                onQuery = { ui = ui.copy(query = it) },
                onSearch = { calls += "szukaj ${ui.query}" },
                onPick = {},
                onLogin = { calls += "zaloguj" },
            )
        }
        compose.onNode(hasSetTextAction()).performTextInput("semafor")
        compose.onNode(hasSetTextAction()).performImeAction()
        assertCalls("szukaj semafor")

        compose.runOnIdle { ui = ui.copy(state = SearchState.Failed(Problem.NoNetwork)) }
        compose.onNodeWithText("Połącz ze Spotify").assertDoesNotExist()
        compose.onNodeWithText("Spróbuj ponownie").performClick()
        assertCalls("szukaj semafor", "szukaj semafor")

        compose.runOnIdle { ui = ui.copy(state = SearchState.Failed(Problem.LoginRequired)) }
        compose.onNodeWithText("Połącz ze Spotify").performClick()
        assertCalls("szukaj semafor", "szukaj semafor", "zaloguj")
    }

    @Test
    fun `utwór przechodzi na sąsiednią i na nową stronę`() {
        val tracks = Mocks.album.tracks.take(3)
        var plan by mutableStateOf(SidePlan(tracks, listOf('A', 'A', 'B')))
        show {
            SidesScreen(
                ui = SidesUi.Ready(Mocks.album, plan, isNew = true),
                login = LoginUi(isLoggedIn = false),
                onBack = {},
                onAssign = { trackIndex, letter -> plan = plan.assign(trackIndex, letter) },
                onSave = {},
                onRetry = {},
                onLogin = {},
            )
        }
        // Samotnego utworu ostatniej strony nie ma dokąd przenieść dalej.
        compose.onNodeWithContentDescription("Przenieś na stronę C").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Przenieś na stronę B").assertCountEquals(2)[1].performClick()
        compose.runOnIdle { assertEquals(listOf('A', 'B', 'B'), plan.letters) }

        compose.onAllNodesWithContentDescription("Przenieś na stronę C").assertCountEquals(2)[1].performClick()
        compose.runOnIdle { assertEquals(listOf('A', 'B', 'C'), plan.letters) }
        compose.onNodeWithText("Strona C").assertIsDisplayed()
    }

    @Test
    fun `podczas zapisu nie da się zapisać drugi raz`() {
        show {
            SidesScreen(
                ui = SidesUi.Ready(Mocks.album, Mocks.plan, isNew = false, isSaving = true),
                login = LoginUi(isLoggedIn = false),
                onBack = {},
                onAssign = { _, _ -> },
                onSave = {},
                onRetry = {},
                onLogin = {},
            )
        }
        compose.onNodeWithText("Zapisuję").assertIsNotEnabled()
    }

    @Test
    fun `usunięcie płyty wymaga potwierdzenia`() {
        show {
            AlbumScreen(
                ui = Mocks.albumUi,
                onBack = {},
                onPlay = { sideIndex, trackIndex -> calls += "graj $sideIndex $trackIndex" },
                onEditSides = {},
                onDelete = { calls += "usuń" },
                onOpenInSpotify = {},
            )
        }
        compose.onNodeWithText("Kawa z termosu").performClick()
        assertCalls("graj 0 2")

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Usuń z kolekcji"))
        compose.onNodeWithText("Usuń z kolekcji").performClick()
        compose.onNodeWithText("Anuluj").performClick()
        compose.onNodeWithText("Usuń").assertDoesNotExist()
        assertCalls("graj 0 2")

        compose.onNodeWithText("Usuń z kolekcji").performClick()
        compose.onNodeWithText("Usuń").performClick()
        assertCalls("graj 0 2", "usuń")
    }

    @Test
    fun `wstecz wraca z płyt wykonawcy do listy wykonawców`() {
        lateinit var back: OnBackPressedDispatcher
        show {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            CollectionScreen(CollectionUi(Mocks.albums, Mocks.history), onAdd = {}, onAlbum = {})
        }
        compose.onNodeWithText("Wykonawcy").performClick()
        compose.onNodeWithText("2 płyty").assertIsDisplayed()
        compose.onNodeWithText("Kwartet Latarników").performClick()
        compose.onNodeWithText("Latarnie").assertIsDisplayed()
        compose.onAllNodesWithText("Mirosz Zagajny").assertCountEquals(0)

        compose.runOnUiThread { back.onBackPressed() }
        compose.onNodeWithText("Mirosz Zagajny").assertIsDisplayed()
    }

    @Test
    fun `głośność zapisuje się po przesunięciu suwaka`() {
        show {
            SettingsScreen(
                ui = Mocks.settings,
                onBack = {},
                onLogin = {},
                onLogout = {},
                onDevice = {},
                onRefreshDevices = {},
                onVolume = { calls += "głośność $it" },
            )
        }
        compose.onNodeWithContentDescription("Głośność podczas słuchania")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
        assertCalls("głośność 45")
    }
}
