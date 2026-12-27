package pl.winyl.ui

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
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
            onSync = { calls += "zsynchronizuj" },
            onWrongRecord = { calls += "zła płyta" },
            onAdd = { calls += "dodaj" },
            onNextSide = { calls += "następna strona" },
            onRetry = { calls += "ponów" },
            onLogin = { calls += "zaloguj" },
            onOpenInSpotify = { calls += "otwórz" },
            modifier = modifier,
        )
    }

    @Composable
    private fun Listen(ui: ListenUi) {
        ListenScreen(
            ui = ui,
            onStop = { calls += "zatrzymaj" },
            onAgain = { calls += "jeszcze raz" },
            onAdd = { calls += "dodaj" },
            onCollection = { calls += "kolekcja" },
            onAlbum = { calls += "płyta $it" },
            onOpenAppSettings = { calls += "ustawienia" },
        )
    }

    @Composable
    private fun Learn(ui: LearnUi) {
        LearnScreen(
            ui = ui,
            onBack = { calls += "wstecz" },
            onStart = { calls += "zacznij" },
            onFinish = { calls += "koniec strony" },
            onCancel = { calls += "przerwij" },
            onNextSide = { calls += "następna strona" },
            onBoundaries = { calls += "początki" },
            onOpenAppSettings = { calls += "ustawienia" },
        )
    }

    @Composable
    private fun Album(ui: AlbumUi) {
        AlbumScreen(
            ui = ui,
            onBack = {},
            onPlay = { sideIndex, trackIndex -> calls += "graj $sideIndex $trackIndex" },
            onLearn = { calls += "naucz $it" },
            onBoundaries = { calls += "początki $it" },
            onEditSides = {},
            onDelete = { calls += "usuń" },
            onOpenInSpotify = {},
        )
    }

    @Composable
    private fun Settings(ui: SettingsUi) {
        SettingsScreen(
            ui = ui,
            onBack = {},
            onLogin = {},
            onLogout = {},
            onDevice = {},
            onRefreshDevices = {},
            onVolume = { calls += "głośność $it" },
            onExport = { calls += "eksport" },
            onImport = { calls += "import" },
            onCopyJournal = { calls += "dziennik" },
        )
    }

    @Test
    fun `przycisk Słuchaj jest dopiero wtedy, gdy jest co rozpoznać`() {
        var ui by mutableStateOf(StartUi(LoginUi(true), recent = emptyList(), albums = Mocks.albums, canListen = false))
        show {
            StartScreen(
                ui = ui,
                onListen = { calls += "słuchaj" },
                onLogin = {},
                onSettings = {},
                onAdd = {},
                onCollection = { calls += "kolekcja" },
                onAlbum = {},
            )
        }
        compose.onNodeWithText("Słuchaj").assertDoesNotExist()
        compose.onNodeWithText("Wybierz płytę").performClick()
        assertCalls("kolekcja")

        compose.runOnIdle { ui = ui.copy(canListen = true) }
        compose.onNodeWithText("Wybierz płytę").assertDoesNotExist()
        compose.onNodeWithText("Słuchaj").assertHeightIsAtLeast(72.dp).performClick()
        assertCalls("kolekcja", "słuchaj")
    }

    @Test
    fun `nieznaną płytę można dodać, wybrać ręcznie albo posłuchać jeszcze raz`() {
        show { Listen(ListenUi.Unknown) }
        compose.onNodeWithText("Zatrzymaj").assertDoesNotExist()
        compose.onNodeWithText("Dodaj do kolekcji").performClick()
        compose.onNodeWithText("Wybierz ręcznie").performClick()
        compose.onNodeWithText("Posłuchaj jeszcze raz").performClick()
        assertCalls("dodaj", "kolekcja", "jeszcze raz")
    }

    @Test
    fun `bez pewnego miejsca otwiera się rozpoznana płyta`() {
        show { Listen(Mocks.sideOnly) }
        compose.onNodeWithText("To Semafor, strona B, ale nie wiem, które miejsce").assertIsDisplayed()
        compose.onNodeWithText("Otwórz płytę").performClick()
        assertCalls("płyta semafor")
    }

    @Test
    fun `słuchanie zatrzymuje przycisk i strzałka wstecz`() {
        var ui by mutableStateOf<ListenUi>(ListenUi.Waiting)
        show { Listen(ui) }
        compose.onNodeWithText("Zatrzymaj").performClick()
        compose.runOnIdle { ui = ListenUi.Listening }
        compose.onNodeWithText("Zatrzymaj").performClick()
        compose.onNodeWithContentDescription("Wstecz").performClick()
        assertCalls("zatrzymaj", "zatrzymaj", "zatrzymaj")
    }

    @Test
    fun `brak zgody na mikrofon przy słuchaniu prowadzi do ustawień`() {
        var problem by mutableStateOf(MicProblem.DENIED)
        show { Listen(ListenUi.Failed(problem)) }
        compose.onNodeWithText("Otwórz ustawienia aplikacji").performClick()
        compose.onNodeWithText("Spróbuj ponownie").performClick()
        assertCalls("ustawienia", "jeszcze raz")

        compose.runOnIdle { problem = MicProblem.BUSY }
        compose.onNodeWithText("Otwórz ustawienia aplikacji").assertDoesNotExist()
        compose.onNodeWithText("Spróbuj ponownie").performClick()
        assertCalls("ustawienia", "jeszcze raz", "jeszcze raz")
    }

    @Test
    fun `brak zgody na mikrofon przy nauce prowadzi do ustawień`() {
        show { Learn(Mocks.learn.copy(state = LearnState.Failed(MicProblem.DENIED))) }
        compose.onNodeWithText("Otwórz ustawienia aplikacji").performClick()
        compose.onNodeWithText("Spróbuj ponownie").performClick()
        assertCalls("ustawienia", "zacznij")
    }

    @Test
    fun `stronę można zakończyć dopiero od 80 procent jej długości`() {
        val learn = Mocks.learn.copy(expectedMs = 1_000_000)
        var state by mutableStateOf(LearnState.Learning(heardMs = 799_999, isSilent = false))
        show { Learn(learn.copy(state = state)) }
        compose.onNodeWithText("Uczę się").assertIsDisplayed()
        compose.onNodeWithText("Strona się skończyła").assertDoesNotExist()

        compose.runOnIdle { state = LearnState.Learning(heardMs = 800_000, isSilent = true) }
        compose.onNodeWithText("Cisza").assertIsDisplayed()
        compose.onNodeWithText("Strona się skończyła").performClick()
        assertCalls("koniec strony")
    }

    @Test
    fun `przerwanie nauki wymaga potwierdzenia`() {
        show { Learn(Mocks.learn.copy(state = LearnState.Learning(heardMs = 60_000, isSilent = false))) }
        compose.onNodeWithText("Przerwij").performClick()
        compose.onNodeWithText("Ucz dalej").performClick()
        compose.onNodeWithText("Przerwij naukę").assertDoesNotExist()
        assertCalls()

        compose.onNodeWithText("Przerwij").performClick()
        compose.onNodeWithText("Przerwij naukę").performClick()
        assertCalls("przerwij")
    }

    @Test
    fun `potwierdzenie przerwania znika, gdy nauka się skończy`() {
        var state by mutableStateOf<LearnState>(LearnState.Learning(heardMs = 60_000, isSilent = false))
        show { Learn(Mocks.learn.copy(state = state)) }
        compose.onNodeWithText("Przerwij").performClick()
        compose.runOnIdle { state = LearnState.Learned }
        compose.onNodeWithText("Przerwij naukę").assertDoesNotExist()
        compose.onNodeWithText("Strona A nauczona").assertIsDisplayed()
    }

    @Test
    fun `po nauce strony można uczyć następną, a po ostatniej skończyć`() {
        var ui by mutableStateOf(Mocks.learn.copy(state = LearnState.Learned))
        show { Learn(ui) }
        compose.onNodeWithText("Naucz stronę B").performClick()
        compose.onNodeWithText("Popraw początki utworów").performClick()
        compose.onNodeWithText("Gotowe").performClick()
        assertCalls("następna strona", "początki", "wstecz")

        compose.runOnIdle { ui = ui.copy(nextSide = null) }
        compose.onNodeWithText("Naucz stronę B").assertDoesNotExist()
        compose.onNodeWithText("Gotowe").performClick()
        assertCalls("następna strona", "początki", "wstecz", "wstecz")
    }

    @Test
    fun `przy dużej czcionce do każdej akcji da się przewinąć`() {
        var isLearning by mutableStateOf(false)
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                if (isLearning) Learn(Mocks.learn.copy(state = LearnState.Learned)) else Listen(ListenUi.Unknown)
            }
        }
        listOf("Dodaj do kolekcji", "Wybierz ręcznie", "Posłuchaj jeszcze raz").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
        compose.runOnIdle { isLearning = true }
        listOf("Naucz stronę B", "Popraw początki utworów", "Gotowe").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `początki utworów przesuwają się tylko w swoich granicach`() {
        var ui by mutableStateOf(Mocks.boundaries)
        show {
            BoundariesScreen(
                ui = ui,
                onBack = {},
                onMove = { trackIndex, deltaMs ->
                    calls += "$trackIndex $deltaMs"
                    ui = ui.copy(
                        tracks = ui.tracks.mapIndexed { index, track ->
                            if (index == trackIndex) track.copy(startMs = track.startMs + deltaMs) else track
                        },
                    )
                },
                onReset = { calls += "wyliczone" },
                onSave = { calls += "zapisz" },
            )
        }
        compose.onNodeWithContentDescription("Peron czwarty, 1 s wcześniej").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Peron czwarty, 5 s później").assertIsEnabled()

        // Do dolnej granicy brakuje 3 s, więc mieszczą się trzy małe kroki, a duży żaden.
        compose.onNodeWithContentDescription("Kawa z termosu, 5 s wcześniej").assertIsNotEnabled()
        repeat(3) { compose.onNodeWithContentDescription("Kawa z termosu, 1 s wcześniej").performClick() }
        compose.onNodeWithContentDescription("Kawa z termosu, 1 s wcześniej").assertIsNotEnabled()
        compose.onNodeWithText("8:07").assertIsDisplayed()
        compose.onNodeWithContentDescription("Kawa z termosu, 5 s później").performClick()

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Przywróć wyliczone"))
        compose.onNodeWithText("Przywróć wyliczone").performClick()
        compose.onNodeWithText("Zapisz").performClick()
        assertCalls("2 -1000", "2 -1000", "2 -1000", "2 5000", "wyliczone", "zapisz")
    }

    @Test
    fun `naukę strony zaczyna się z ekranu płyty`() {
        var ui by mutableStateOf(Mocks.albumUi)
        show { Album(ui) }
        compose.onNodeWithText("Naucz ponownie").performClick()
        compose.onNodeWithText("Popraw początki").performClick()
        assertCalls("naucz 0", "początki 0")

        compose.runOnIdle { ui = ui.copy(learnedSides = setOf('B')) }
        compose.onNodeWithText("Naucz").performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Popraw początki"))
        compose.onNodeWithText("Popraw początki").performClick()
        assertCalls("naucz 0", "początki 0", "naucz 0", "początki 1")
    }

    @Test
    fun `pasek mikrofonu otwiera ekran i zatrzymuje mikrofon`() {
        show {
            MicBar(Mocks.album.title, "Uczę się strony A", onOpen = { calls += "otwórz" }, onStop = { calls += "stop" })
        }
        compose.onNodeWithText("Uczę się strony A").performClick()
        compose.onNodeWithContentDescription("Zatrzymaj mikrofon").performClick()
        assertCalls("otwórz", "stop")
    }

    @Test
    fun `podczas pracy z plikiem kopia jest zablokowana`() {
        var ui by mutableStateOf(Mocks.settings.copy(backup = BackupUi.Working))
        show { Settings(ui) }
        compose.onNodeWithText("Eksportuj").assertIsNotEnabled()
        compose.onNodeWithText("Importuj").assertIsNotEnabled()

        compose.runOnIdle { ui = ui.copy(backup = BackupUi.Imported(albumCount = 3)) }
        compose.onNodeWithText("Eksportuj").performScrollTo().performClick()
        compose.onNodeWithText("Importuj").performClick()
        compose.onNodeWithText("Wczytano 3 płyty.").assertIsDisplayed()
        assertCalls("eksport", "import")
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
    fun `odtwarzacz ma tylko swoje przyciski, bez następny i poprzedni`() {
        var ui by mutableStateOf(Mocks.player)
        show { Player(ui) }
        listOf("Zwiń odtwarzacz", "Otwórz w Spotify", "Pauza").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        compose.onNodeWithText("Zakończ").assertIsDisplayed()
        compose.onAllNodes(hasClickAction()).assertCountEquals(4)

        compose.runOnIdle { ui = ui.copy(follow = FollowUi.TOGETHER) }
        compose.onAllNodes(hasClickAction()).assertCountEquals(6)
        compose.onNodeWithText("Zsynchronizuj").performClick()
        compose.onNodeWithText("Zła płyta").performClick()
        assertCalls("zsynchronizuj", "zła płyta")
    }

    @Test
    fun `gdy płyta milczy, Spotify nie da się puścić`() {
        show { Player(Mocks.player.copy(status = PlayerStatus.PAUSED, follow = FollowUi.WAITING)) }
        compose.onNodeWithContentDescription("Wznów").assertDoesNotExist()
        compose.onNodeWithText("Zsynchronizuj").assertIsNotEnabled()
        compose.onNodeWithText("Płyta milczy. Czekam, aż znów zagra.").assertIsDisplayed()
    }

    @Test
    fun `pilnowana strona po końcu nie proponuje ręcznego puszczenia następnej`() {
        val finished = Mocks.player.copy(status = PlayerStatus.SIDE_FINISHED, nextSide = 'B')
        show { Player(finished.copy(follow = FollowUi.WAITING)) }
        compose.onNodeWithText("Puść stronę B").assertDoesNotExist()
        compose.onNodeWithText("Koniec strony A. Czekam na następną.").assertIsDisplayed()
    }

    @Test
    fun `nieznaną płytę można dodać z odtwarzacza`() {
        show { Player(Mocks.player.copy(status = PlayerStatus.PAUSED, follow = FollowUi.RECORD_UNKNOWN)) }
        compose.onNodeWithText("Dodaj do kolekcji").performClick()
        assertCalls("dodaj")
    }

    @Test
    fun `gdy Spotify nie działa, mikrofon nie zasłania przycisku`() {
        val failed = Mocks.player.copy(status = PlayerStatus.FAILED, problem = Problem.DeviceUnavailable)
        show { Player(failed.copy(follow = FollowUi.HELD)) }
        compose.onNodeWithText("Puść ponownie").performClick()
        assertCalls("ponów")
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
        var follow by mutableStateOf<FollowUi?>(null)
        show { Player(Mocks.player.copy(status = status, nextSide = 'B', follow = follow), Modifier.height(568.dp)) }
        for (state in PlayerStatus.entries) {
            for (heard in listOf(null) + FollowUi.entries) {
                compose.runOnIdle {
                    status = state
                    follow = heard
                }
                val bottom = compose.onNodeWithText("Zakończ").getUnclippedBoundsInRoot().bottom
                assertTrue("$state, $heard: $bottom", bottom <= 568.dp)
            }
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
        show { Album(Mocks.albumUi) }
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
        show { Settings(Mocks.settings) }
        compose.onNodeWithContentDescription("Głośność podczas słuchania")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
        assertCalls("głośność 45")
    }
}
