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
    private fun WithBars(tab: Tab, player: PlayerUi? = null, screen: @Composable (Modifier) -> Unit) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Column {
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
    private fun Start(ui: StartUi?, player: PlayerUi? = null) = WithBars(Tab.START, player) { modifier ->
        StartScreen(ui, onLogin = {}, onSettings = {}, onAdd = {}, onCollection = {}, onAlbum = {}, modifier = modifier)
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
        AlbumScreen(ui, onBack = {}, onPlay = { _, _ -> }, onEditSides = {}, onDelete = {}, onOpenInSpotify = {})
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
        )
    }

    @Test
    fun startScreen() {
        val loggedOut = StartUi(LoginUi(isLoggedIn = false), recent = emptyList(), albums = emptyList())
        val full = StartUi(LoginUi(isLoggedIn = true), recent = Mocks.albums.takeLast(3), albums = Mocks.albums)
        shoot("start_ladowanie") { Start(null) }
        shoot("start_niezalogowany") { Start(loggedOut) }
        shoot("start_konczenie-logowania") { Start(loggedOut.copy(login = LoginUi(false, isFinishing = true))) }
        shoot("start_odmowa") { Start(loggedOut.copy(login = LoginUi(false, problem = Problem.LoginDenied))) }
        shoot("start_pusta-kolekcja") { Start(loggedOut.copy(login = LoginUi(isLoggedIn = true))) }
        shoot("start_kolekcja") { Start(full) }
        shoot("start_gra") { Start(full, Mocks.player) }
        shoot("start_duza-czcionka") { WithLargeFont { Start(full, Mocks.player) } }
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
        val long = AlbumUi(Mocks.longAlbum, Mocks.longSidePlan.sides, playCount = 22, playingUri = null)
        shoot("plyta_gra") { Album(Mocks.albumUi.copy(playingUri = Mocks.albumUi.sides[0].tracks[1].uri)) }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Usuń z kolekcji"))
        save("plyta_dol")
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
        shoot("odtwarzacz_dlugie-tytuly") { Player(long) }
        shoot("odtwarzacz_duza-czcionka") { WithLargeFont { Player(long) } }
    }

    @Test
    fun miniPlayer() {
        val ui = StartUi(LoginUi(isLoggedIn = true), recent = emptyList(), albums = Mocks.albums)
        val player = Mocks.player
        shoot("mini_brak-sieci") { Start(ui, player.copy(problem = Problem.NoNetwork)) }
        shoot("mini_koniec-strony") { Start(ui, player.copy(status = PlayerStatus.SIDE_FINISHED, nextSide = 'B')) }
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
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class SmallPhoneScreenshotTest : Screenshots("360x640")

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class LargePhoneScreenshotTest : Screenshots("412x915")
