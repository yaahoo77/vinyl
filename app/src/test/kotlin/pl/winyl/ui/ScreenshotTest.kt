package pl.winyl.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Zapisuje zrzuty do obejrzenia; sam sprawdza tylko, że ekrany się rysują. */
abstract class Screenshots(private val size: String) {
    private class Shot(val name: String, val screen: @Composable () -> Unit)

    @get:Rule
    val compose = createComposeRule()

    private val directory = File(System.getProperty("screenshots") ?: "build/screenshots")
    private var shot by mutableStateOf(Shot("") {})

    @Before
    fun setUp() {
        Mocks.installCovers(ApplicationProvider.getApplicationContext<Context>())
        directory.mkdirs()
        compose.setContent {
            WinylTheme {
                Box(Modifier.fillMaxSize().background(WinylColors.Background)) {
                    // Bez klucza kolejny zrzut odziedziczyłby stan poprzedniego, np. wybraną zakładkę.
                    key(shot.name) { shot.screen() }
                }
            }
        }
    }

    private fun shoot(name: String, screen: @Composable () -> Unit) {
        shot = Shot(name, screen)
        save(name)
    }

    private fun save(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        compose.waitForIdle()
        // captureToImage czeka na klatkę okna, której Robolectric nie rysuje.
        val view = (node.fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnIdle { view.draw(Canvas(bitmap)) }
        File(directory, "${size}_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun WithBars(
        tab: Tab,
        player: PlayerUi? = null,
        micBar: @Composable () -> Unit = {},
        screen: @Composable (Modifier) -> Unit,
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Column {
                    micBar()
                    if (player != null) MiniPlayer(player, onOpen = {}, onPause = {}, onResume = {})
                    BottomBar(tab, onSelect = {})
                }
            },
        ) { padding -> screen(Modifier.padding(padding)) }
    }

    @Composable
    private fun WithLargeFont(screen: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.6f)) { screen() }
    }

    @Composable
    private fun Start(ui: StartUi?, player: PlayerUi? = null, micBar: @Composable () -> Unit = {}) =
        WithBars(Tab.START, player, micBar) { modifier ->
            StartScreen(
                ui,
                onListen = {},
                onLogin = {},
                onSettings = {},
                onAdd = {},
                onCollection = {},
                onAlbum = {},
                modifier = modifier,
            )
        }

    @Composable
    private fun Listen(ui: ListenUi) {
        ListenScreen(
            ui,
            onStop = {},
            onAgain = {},
            onAdd = {},
            onCollection = {},
            onAlbum = {},
            onOpenAppSettings = {},
        )
    }

    @Composable
    private fun Learn(ui: LearnUi) {
        LearnScreen(
            ui,
            onBack = {},
            onStart = {},
            onFinish = {},
            onCancel = {},
            onNextSide = {},
            onBoundaries = {},
            onOpenAppSettings = {},
        )
    }

    @Composable
    private fun Learn(state: LearnState) = Learn(Mocks.learn.copy(state = state))

    @Composable
    private fun Boundaries(ui: BoundariesUi) {
        BoundariesScreen(ui, onBack = {}, onMove = { _, _ -> }, onReset = {}, onSave = {})
    }

    @Composable
    private fun Collection(ui: CollectionUi?, player: PlayerUi? = null) = WithBars(Tab.COLLECTION, player) { modifier ->
        CollectionScreen(ui, onAdd = {}, onAlbum = {}, modifier = modifier)
    }

    @Composable
    private fun Search(ui: SearchUi, player: PlayerUi? = null) = WithBars(Tab.ADD, player) { modifier ->
        SearchScreen(ui, LoginUi(false), onQuery = {}, onSearch = {}, onPick = {}, onLogin = {}, modifier = modifier)
    }

    @Composable
    private fun Album(ui: AlbumUi?) {
        AlbumScreen(
            ui,
            onBack = {},
            onPlay = { _, _ -> },
            onLearn = {},
            onBoundaries = {},
            onEditSides = {},
            onDelete = {},
            onOpenInSpotify = {},
        )
    }

    @Composable
    private fun Sides(ui: SidesUi) {
        SidesScreen(ui, LoginUi(false), onBack = {}, onAssign = { _, _ -> }, onSave = {}, onRetry = {}, onLogin = {})
    }

    @Composable
    private fun Player(ui: PlayerUi) {
        PlayerScreen(
            ui,
            LoginUi(false),
            onClose = {},
            onPause = {},
            onResume = {},
            onEnd = {},
            onSync = {},
            onWrongRecord = {},
            onAdd = {},
            onNextSide = {},
            onRetry = {},
            onLogin = {},
            onOpenInSpotify = {},
        )
    }

    @Composable
    private fun Settings(ui: SettingsUi) {
        SettingsScreen(
            ui,
            onBack = {},
            onLogin = {},
            onLogout = {},
            onDevice = {},
            onRefreshDevices = {},
            onVolume = {},
            onExport = {},
            onImport = {},
            onCopyJournal = {},
        )
    }

    @Test
    fun startScreen() {
        val loggedOut = StartUi(LoginUi(false), recent = emptyList(), albums = emptyList(), canListen = false)
        val full = StartUi(LoginUi(true), recent = Mocks.albums.takeLast(3), albums = Mocks.albums, canListen = true)
        val notLearned = Mocks.albums.map { it.copy(learnedSides = emptyList()) }
        shoot("start_ladowanie") { Start(null) }
        shoot("start_niezalogowany") { Start(loggedOut) }
        shoot("start_konczenie-logowania") { Start(loggedOut.copy(login = LoginUi(false, isFinishing = true))) }
        shoot("start_odmowa") { Start(loggedOut.copy(login = LoginUi(false, problem = Problem.LoginDenied))) }
        shoot("start_pusta-kolekcja") { Start(loggedOut.copy(login = LoginUi(isLoggedIn = true))) }
        shoot("start_bez-nauki") { Start(full.copy(recent = emptyList(), albums = notLearned, canListen = false)) }
        shoot("start_kolekcja") { Start(full) }
        shoot("start_gra") { Start(full, Mocks.player) }
        shoot("start_duza-czcionka") { WithLargeFont { Start(full, Mocks.player) } }
    }

    @Test
    fun listenScreen() {
        val long = Mocks.longAlbum
        shoot("sluchaj_przygotowanie") { Listen(ListenUi.Preparing) }
        shoot("sluchaj_bez-spotify") { Listen(ListenUi.SpotifyFailed(Problem.SpotifyMissing)) }
        shoot("sluchaj_czeka") { Listen(ListenUi.Waiting) }
        shoot("sluchaj_rozpoznaje") { Listen(ListenUi.Listening) }
        shoot("sluchaj_nieznana") { Listen(ListenUi.Unknown) }
        shoot("sluchaj_nie-slychac") { Listen(ListenUi.NothingHeard) }
        shoot("sluchaj_tylko-strona") { Listen(Mocks.sideOnly) }
        shoot("sluchaj_tylko-strona-dlugi-tytul") {
            Listen(ListenUi.SideOnly(long.id, long.title, long.artist, long.coverUrl, side = 'B'))
        }
        shoot("sluchaj_brak-zgody") { Listen(ListenUi.Failed(MicProblem.DENIED)) }
        shoot("sluchaj_mikrofon-zajety") { Listen(ListenUi.Failed(MicProblem.BUSY)) }
        shoot("sluchaj_duza-czcionka") { WithLargeFont { Listen(ListenUi.Unknown) } }
    }

    @Test
    fun learnScreen() {
        val expectedMs = Mocks.learn.expectedMs
        val almostDone = LearnState.Learning(heardMs = expectedMs * 95 / 100, isSilent = false)
        shoot("nauka_gotowa") { Learn(LearnState.Ready) }
        shoot("nauka_przygotowanie") { Learn(LearnState.Preparing) }
        shoot("nauka_czeka") { Learn(LearnState.Waiting) }
        shoot("nauka_trwa") { Learn(LearnState.Learning(heardMs = 492_000, isSilent = false)) }
        shoot("nauka_cisza") { Learn(LearnState.Learning(heardMs = 487_000, isSilent = true)) }
        shoot("nauka_koncowka") { Learn(almostDone) }
        shoot("nauka_nauczona") { Learn(LearnState.Learned) }
        shoot("nauka_nauczona-ostatnia") { Learn(Mocks.learn.copy(state = LearnState.Learned, nextSide = null)) }
        shoot("nauka_przerwana") { Learn(LearnState.Interrupted(heardMs = 492_000)) }
        shoot("nauka_nie-slychac") { Learn(LearnState.NothingHeard) }
        shoot("nauka_brak-zgody") { Learn(LearnState.Failed(MicProblem.DENIED)) }
        shoot("nauka_mikrofon-zajety") { Learn(LearnState.Failed(MicProblem.BUSY)) }
        shoot("nauka_dlugi-tytul") {
            val album = Mocks.longAlbum
            Learn(Mocks.learn.copy(title = album.title, artist = album.artist, coverUrl = album.coverUrl))
        }
        shoot("nauka_duza-czcionka") { WithLargeFont { Learn(almostDone) } }
    }

    /** Osobno z tego samego powodu co [deleteDialog]. */
    @Test
    fun cancelLearningDialog() {
        shot = Shot("przerywanie") { Learn(LearnState.Learning(heardMs = 492_000, isSilent = false)) }
        compose.onNodeWithText("Przerwij").performClick()
        save("nauka_przerywanie", compose.onNode(isDialog()))
    }

    @Test
    fun boundariesScreen() {
        val tracks = Mocks.longSidePlan.sides[0].tracks
        val startsMs = tracks.runningFold(0L) { startMs, track -> startMs + track.durationMs }
        val long = BoundariesUi(
            title = Mocks.longAlbum.title,
            side = 'A',
            tracks = tracks.mapIndexed { index, track ->
                BoundaryItem(track.title, startsMs[index], minMs = 0, maxMs = startsMs.last())
            },
        )
        shoot("granice") { Boundaries(Mocks.boundaries) }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Przywróć wyliczone"))
        save("granice_dol")
        shoot("granice_dlugie-tytuly") { Boundaries(long) }
        shoot("granice_duza-czcionka") { WithLargeFont { Boundaries(long) } }
    }

    @Test
    fun microphoneBar() {
        val ui = StartUi(LoginUi(true), recent = emptyList(), albums = Mocks.albums, canListen = true)
        shoot("pasek-mikrofonu_nauka") {
            Start(ui, micBar = { MicBar(Mocks.album.title, "Uczę się strony A", onOpen = {}, onStop = {}) })
        }
        shoot("pasek-mikrofonu_dlugi-tytul") {
            Start(ui, micBar = { MicBar(Mocks.longAlbum.title, "Uczę się strony A", onOpen = {}, onStop = {}) })
        }
    }

    @Test
    fun collectionScreen() {
        val full = CollectionUi(Mocks.albums, Mocks.history)
        shoot("kolekcja_plyty") { Collection(full, Mocks.player.copy(status = PlayerStatus.PAUSED)) }
        compose.onNodeWithText("Historia").performClick()
        save("kolekcja_historia")
        compose.onNodeWithText("Wykonawcy").performClick()
        save("kolekcja_wykonawcy")
        compose.onNodeWithText("Kwartet Latarników").performClick()
        save("kolekcja_wykonawca")

        shoot("kolekcja_pusta") { Collection(CollectionUi(emptyList(), emptyList())) }
        compose.onNodeWithText("Historia").performClick()
        save("kolekcja_pusta-historia")
    }

    @Test
    fun searchScreen() {
        shoot("dodaj_start") { Search(SearchUi("", SearchState.Idle)) }
        shoot("dodaj_ladowanie") { Search(SearchUi("semafor", SearchState.Loading)) }
        shoot("dodaj_wyniki") { Search(SearchUi("semafor", Mocks.searchResults), Mocks.player) }
        shoot("dodaj_brak-wynikow") { Search(SearchUi("sefamor", SearchState.Results(emptyList(), emptySet()))) }
        shoot("dodaj_brak-sieci") { Search(SearchUi("semafor", SearchState.Failed(Problem.NoNetwork))) }
        shoot("dodaj_niezalogowany") { Search(SearchUi("semafor", SearchState.Failed(Problem.LoginRequired))) }
    }

    @Test
    fun albumScreen() {
        val long = AlbumUi(
            album = Mocks.longAlbum,
            sides = Mocks.longSidePlan.sides,
            playCount = 22,
            playingUri = null,
            learnedSides = setOf('A', 'B'),
        )
        shoot("plyta_gra") { Album(Mocks.albumUi.copy(playingUri = Mocks.albumUi.sides[0].tracks[1].uri)) }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Usuń z kolekcji"))
        save("plyta_dol")
        shoot("plyta_bez-nauki") { Album(Mocks.albumUi.copy(learnedSides = emptySet())) }
        shoot("plyta_dlugie-tytuly") { Album(long) }
        shoot("plyta_duza-czcionka") { WithLargeFont { Album(long) } }
    }

    /** Osobno, bo okno dialogowe ma własny korzeń i nie wchodzi do zrzutu ekranu pod nim. */
    @Test
    fun deleteDialog() {
        shot = Shot("usuwanie") { Album(Mocks.albumUi) }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Usuń z kolekcji"))
        compose.onNodeWithText("Usuń z kolekcji").performClick()
        save("plyta_usuwanie", compose.onNode(isDialog()))
    }

    @Test
    fun sidesScreen() {
        val ready = SidesUi.Ready(Mocks.album, Mocks.plan, isNew = true)
        shoot("strony_nowa") { Sides(ready) }
        shoot("strony_zapisywanie") { Sides(ready.copy(isSaving = true)) }
        shoot("strony_dluga-strona") { Sides(SidesUi.Ready(Mocks.longAlbum, Mocks.longSidePlan, isNew = false)) }
        shoot("strony_ladowanie") { Sides(SidesUi.Loading) }
        shoot("strony_brak-sieci") { Sides(SidesUi.Failed(Problem.NoNetwork)) }
    }

    @Test
    fun playerScreen() {
        val playing = Mocks.player
        val long = playing.copy(
            trackTitle = Mocks.longAlbum.tracks[2].title,
            artist = Mocks.longAlbum.artist,
            albumTitle = Mocks.longAlbum.title,
            coverUrl = Mocks.longAlbum.coverUrl,
        )
        shoot("odtwarzacz_gra") { Player(playing) }
        shoot("odtwarzacz_gra-brak-sieci") { Player(playing.copy(problem = Problem.NoNetwork)) }
        shoot("odtwarzacz_pauza") { Player(playing.copy(status = PlayerStatus.PAUSED)) }
        shoot("odtwarzacz_otwieranie-spotify") { Player(playing.copy(status = PlayerStatus.OPENING_SPOTIFY)) }
        shoot("odtwarzacz_koniec-strony") {
            Player(playing.copy(status = PlayerStatus.SIDE_FINISHED, nextSide = 'B'))
        }
        shoot("odtwarzacz_zatrzymano") { Player(playing.copy(status = PlayerStatus.STOPPED_IN_SPOTIFY)) }
        shoot("odtwarzacz_bez-premium") {
            Player(playing.copy(status = PlayerStatus.FAILED, problem = Problem.PremiumRequired))
        }
        shoot("odtwarzacz_niezalogowany") {
            Player(playing.copy(status = PlayerStatus.FAILED, problem = Problem.LoginRequired))
        }
        shoot("odtwarzacz_nauczona-recznie") { Player(playing.copy(canListen = true)) }
        shoot("odtwarzacz_dlugie-tytuly") { Player(long) }
        shoot("odtwarzacz_duza-czcionka") { WithLargeFont { Player(long.copy(follow = FollowUi.TOGETHER)) } }
    }

    @Test
    fun followedPlayer() {
        val paused = Mocks.player.copy(status = PlayerStatus.PAUSED)
        shoot("pilnowanie_razem") { Player(Mocks.player.copy(follow = FollowUi.TOGETHER)) }
        shoot("pilnowanie_sprawdzanie") { Player(paused.copy(follow = FollowUi.CHECKING)) }
        shoot("pilnowanie_cisza") { Player(paused.copy(follow = FollowUi.WAITING)) }
        shoot("pilnowanie_koniec-strony") {
            Player(paused.copy(status = PlayerStatus.SIDE_FINISHED, nextSide = 'B', follow = FollowUi.WAITING))
        }
        shoot("pilnowanie_niepewne-miejsce") { Player(paused.copy(follow = FollowUi.PLACE_UNKNOWN)) }
        shoot("pilnowanie_nieznana") { Player(paused.copy(follow = FollowUi.RECORD_UNKNOWN)) }
        shoot("pilnowanie_mikrofon-zajety") { Player(paused.copy(follow = FollowUi.MIC_BUSY)) }
        shoot("pilnowanie_brak-urzadzenia") {
            val problem = Problem.DeviceUnavailable
            Player(paused.copy(status = PlayerStatus.FAILED, problem = problem, follow = FollowUi.HELD))
        }
    }

    @Test
    fun miniPlayer() {
        val ui = StartUi(LoginUi(true), recent = emptyList(), albums = Mocks.albums, canListen = true)
        val player = Mocks.player
        shoot("mini_brak-sieci") { Start(ui, player.copy(problem = Problem.NoNetwork)) }
        shoot("mini_koniec-strony") { Start(ui, player.copy(status = PlayerStatus.SIDE_FINISHED, nextSide = 'B')) }
        shoot("mini_cisza") { Start(ui, player.copy(status = PlayerStatus.PAUSED, follow = FollowUi.WAITING)) }
        shoot("mini_otwieranie-spotify") { Start(ui, player.copy(status = PlayerStatus.OPENING_SPOTIFY)) }
    }

    @Test
    fun settingsScreen() {
        val ui = Mocks.settings
        shoot("ustawienia_polaczono") { Settings(ui) }
        shoot("ustawienia_niepolaczono") { Settings(ui.copy(login = LoginUi(isLoggedIn = false))) }
        shoot("ustawienia_urzadzenie-niedostepne") {
            Settings(ui.copy(selectedDevice = DeviceItem("kuchnia", "Radio w kuchni")))
        }
        shoot("ustawienia_ladowanie-urzadzen") {
            Settings(ui.copy(otherDevices = emptyList(), isLoadingDevices = true))
        }
        shoot("ustawienia_brak-sieci") {
            Settings(ui.copy(otherDevices = emptyList(), devicesProblem = Problem.NoNetwork))
        }
    }

    @Test
    fun settingsBackup() {
        val states = mapOf(
            "ustawienia_kopia" to BackupUi.Idle,
            "ustawienia_kopia-trwa" to BackupUi.Working,
            "ustawienia_eksport-gotowy" to BackupUi.Exported(albumCount = 6),
            "ustawienia_import-gotowy" to BackupUi.Imported(albumCount = 1),
            "ustawienia_blad-pliku" to BackupUi.FileFailed,
            "ustawienia_uszkodzony-plik" to BackupUi.Damaged,
        )
        states.forEach { (name, backup) -> shootBackup(name) { Settings(Mocks.settings.copy(backup = backup)) } }
        shootBackup("ustawienia_kopia-duza-czcionka") {
            WithLargeFont { Settings(Mocks.settings.copy(backup = BackupUi.Damaged)) }
        }
    }

    /** Kopia kolekcji jest na dole ekranu i na małym telefonie trzeba do niej przewinąć. */
    private fun shootBackup(name: String, screen: @Composable () -> Unit) {
        shot = Shot(name, screen)
        compose.onNodeWithText("Importuj").performScrollTo()
        save(name)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class SmallPhoneScreenshotTest : Screenshots("360x640")

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class LargePhoneScreenshotTest : Screenshots("412x915")
