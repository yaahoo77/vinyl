package pl.winyl.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.Graph
import pl.winyl.playback.PlayRequest

private const val START = "start"
private const val COLLECTION = "collection"
private const val ADD = "add"
private const val ALBUM = "album/{id}"
private const val SIDES = "sides/{id}"
private const val PLAYER = "player"
private const val SETTINGS = "settings"
private const val LISTEN = "listen"
private const val LEARN = "learn/{id}/{side}"
private const val BOUNDARIES = "boundaries/{id}/{side}"
private const val FADE_MS = 150

private val Tab.route: String
    get() = when (this) {
        Tab.START -> START
        Tab.COLLECTION -> COLLECTION
        Tab.ADD -> ADD
    }

@Composable
fun Navigation(graph: Graph) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val library = viewModel { LibraryModel(graph) }
    val player = viewModel { PlayerModel(graph) }
    val playerUi by player.ui.collectAsStateWithLifecycle()
    val loginUi by player.login.collectAsStateWithLifecycle()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val tab = Tab.entries.find { it.route == route }

    val login = { graph.login.start(context) }
    val openPlayer = { nav.navigate(PLAYER) { launchSingleTop = true } }
    val withPermission = rememberPermissions(player)
    val play = { request: PlayRequest -> withPermission(emptyList()) { player.play(request, openPlayer) } }
    val openListen = { nav.navigate(LISTEN) { launchSingleTop = true } }
    val listen = {
        withPermission(listOf(Manifest.permission.RECORD_AUDIO)) {
            graph.listener.listen()
            openListen()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (tab != null) {
                Column {
                    val isMicOn by graph.listener.isMicOn.collectAsStateWithLifecycle()
                    val learning by graph.listener.learning.collectAsStateWithLifecycle()
                    if (isMicOn) {
                        val openMic = {
                            learning?.let { nav.open("learn/${it.album.id}/${it.side.letter}") } ?: openListen()
                        }
                        MicBar(
                            title = learning?.album?.title ?: "Słucham płyty",
                            details = learning?.let { "Uczę się strony ${it.side.letter}" } ?: "Rozpoznaję",
                            onOpen = openMic,
                            // Przypadkowe dotknięcie nie może skasować kilkunastu minut nauki: potwierdza się ją na ekranie.
                            onStop = { if (learning != null) openMic() else graph.listener.stop() },
                        )
                    } else {
                        playerUi?.let { MiniPlayer(it, openPlayer, player.playback::pause, player.playback::resume) }
                    }
                    BottomBar(tab, nav::openTab)
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = START,
            modifier = Modifier.padding(padding),
            enterTransition = { fadeIn(tween(FADE_MS)) },
            exitTransition = { fadeOut(tween(FADE_MS)) },
        ) {
            composable(START) {
                val ui by library.start.collectAsStateWithLifecycle()
                StartScreen(
                    ui = ui,
                    onListen = listen,
                    onLogin = login,
                    onSettings = { nav.open(SETTINGS) },
                    onAdd = { nav.openTab(Tab.ADD) },
                    onCollection = { nav.openTab(Tab.COLLECTION) },
                    onAlbum = nav::openAlbum,
                )
            }
            composable(COLLECTION) {
                val ui by library.collection.collectAsStateWithLifecycle()
                CollectionScreen(ui, onAdd = { nav.openTab(Tab.ADD) }, onAlbum = nav::openAlbum)
            }
            composable(ADD) {
                val model = viewModel { SearchModel(graph) }
                val state by model.state.collectAsStateWithLifecycle()
                SearchScreen(
                    ui = SearchUi(model.query, state),
                    login = loginUi,
                    onQuery = { model.query = it },
                    onSearch = model::search,
                    onPick = { album ->
                        val isOwned = (state as? SearchState.Results)?.owned?.contains(album.id) == true
                        if (isOwned) nav.openAlbum(album.id) else nav.open("sides/${album.id}")
                    },
                    onLogin = login,
                )
            }
            composable(ALBUM) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                val ui by remember(id) { library.album(id) }.collectAsStateWithLifecycle(null)
                AlbumScreen(
                    ui = ui,
                    onBack = nav::back,
                    onPlay = { side, track -> library.request(id, side, track)?.let(play) },
                    onLearn = { side -> ui?.sides?.get(side)?.let { nav.open("learn/$id/${it.letter}") } },
                    onBoundaries = { side -> ui?.sides?.get(side)?.let { nav.open("boundaries/$id/${it.letter}") } },
                    onEditSides = { nav.open("sides/$id") },
                    onDelete = {
                        nav.back()
                        library.delete(id)
                    },
                    onOpenInSpotify = { context.openInSpotify(id) },
                )
            }
            composable(SIDES) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                val model = viewModel { SidesModel(graph, id) }
                val ui by model.ui.collectAsStateWithLifecycle()
                val isNew = (ui as? SidesUi.Ready)?.isNew == true
                SidesScreen(
                    ui = ui,
                    login = loginUi,
                    onBack = nav::back,
                    onAssign = model::assign,
                    onSave = {
                        model.save {
                            if (isNew) nav.navigate("album/$id") { popUpTo(SIDES) { inclusive = true } } else nav.back()
                        }
                    },
                    onRetry = model::load,
                    onLogin = login,
                )
            }
            composable(LISTEN) {
                val ui by graph.listener.listening.collectAsStateWithLifecycle()
                val stop = {
                    graph.listener.stop()
                    nav.back()
                }
                // Najpierw zamknięcie, bo inaczej powrót na Start odtworzyłby ten ekran razem z nim.
                val leaveTo = { tab: Tab ->
                    graph.listener.stop()
                    nav.popBackStack(LISTEN, inclusive = true)
                    nav.openTab(tab)
                }
                BackHandler(onBack = stop)
                val shown = ui
                if (shown == null) {
                    // Rozpoznana płyta za chwilę zacznie grać; bez niej nie ma tu czego pokazać.
                    LaunchedEffect(Unit) {
                        withTimeoutOrNull(1_000) { player.ui.first { it != null } }?.let {
                            nav.navigate(PLAYER) { popUpTo(LISTEN) { inclusive = true } }
                        } ?: nav.popBackStack(LISTEN, inclusive = true)
                    }
                } else {
                    ListenScreen(
                        ui = shown,
                        onStop = stop,
                        onAgain = listen,
                        onAdd = { leaveTo(Tab.ADD) },
                        onCollection = { leaveTo(Tab.COLLECTION) },
                        onAlbum = { id ->
                            graph.listener.stop()
                            nav.navigate("album/$id") { popUpTo(LISTEN) { inclusive = true } }
                        },
                        onOpenAppSettings = context::openAppSettings,
                    )
                }
            }
            composable(LEARN) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                val side = entry.arguments?.getString("side").orEmpty().first()
                val model = viewModel { LearnModel(graph, id, side) }
                val ui by model.ui.collectAsStateWithLifecycle()
                val close = {
                    model.close()
                    nav.back()
                }
                BackHandler(onBack = close)
                ui?.let { learn ->
                    LearnScreen(
                        ui = learn,
                        onBack = close,
                        onStart = { withPermission(listOf(Manifest.permission.RECORD_AUDIO), model::start) },
                        onFinish = model::finishSide,
                        onCancel = model::cancel,
                        onNextSide = {
                            model.close()
                            nav.navigate("learn/$id/${learn.nextSide}") { popUpTo(LEARN) { inclusive = true } }
                        },
                        onBoundaries = { nav.open("boundaries/$id/$side") },
                        onOpenAppSettings = context::openAppSettings,
                    )
                }
            }
            composable(BOUNDARIES) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                val side = entry.arguments?.getString("side").orEmpty().first()
                val model = viewModel { BoundariesModel(graph, id, side) }
                val ui by model.ui.collectAsStateWithLifecycle()
                ui?.let {
                    BoundariesScreen(
                        ui = it,
                        onBack = nav::back,
                        onMove = model::move,
                        onReset = model::reset,
                        onSave = { model.save(nav::back) },
                    )
                }
            }
            composable(PLAYER) {
                val ui = playerUi
                if (ui == null) {
                    LaunchedEffect(Unit) { nav.popBackStack(PLAYER, inclusive = true) }
                } else {
                    PlayerScreen(
                        ui = ui,
                        login = loginUi,
                        onClose = nav::back,
                        onPause = player.playback::pause,
                        onResume = player.playback::resume,
                        onEnd = player.playback::end,
                        onNextSide = player.playback::playNextSide,
                        onRetry = player.playback::retry,
                        onLogin = login,
                        onOpenInSpotify = { player.albumId?.let(context::openInSpotify) },
                    )
                }
            }
            composable(SETTINGS) {
                val model = viewModel { SettingsModel(graph) }
                val ui by model.ui.collectAsStateWithLifecycle()
                val saveFile = rememberLauncherForActivityResult(CreateDocument("application/zip")) { file ->
                    file?.let(model::exportTo)
                }
                val openFile = rememberLauncherForActivityResult(OpenDocument()) { file ->
                    file?.let(model::importFrom)
                }
                ui?.let {
                    SettingsScreen(
                        ui = it,
                        onBack = nav::back,
                        onLogin = login,
                        onLogout = model::logout,
                        onDevice = model::setDevice,
                        onRefreshDevices = model::refreshDevices,
                        onVolume = model::setVolume,
                        onExport = { saveFile.launch("winyl-kolekcja.zip") },
                        // Część menedżerów plików podaje dla ZIP ogólny typ.
                        onImport = { openFile.launch(arrayOf("application/zip", "application/octet-stream")) },
                    )
                }
            }
        }
    }
}

/**
 * Pyta o zgody (zawsze także o powiadomienia, bo w nich jest przycisk Stop) i niezależnie od odpowiedzi woła akcję:
 * o tym, że czegoś brakuje, mówi dopiero ekran.
 */
@Composable
private fun rememberPermissions(player: PlayerModel): (needed: List<String>, action: () -> Unit) -> Unit {
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        player.awaitingPermission?.invoke()
        player.awaitingPermission = null
    }
    return { needed, action ->
        val notifications = listOf(Manifest.permission.POST_NOTIFICATIONS).filter { Build.VERSION.SDK_INT >= 33 }
        player.awaitingPermission = action
        request.launch((needed + notifications).toTypedArray())
    }
}

private fun NavHostController.openTab(tab: Tab) = navigate(tab.route) {
    popUpTo(START) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** Drugie z dwóch szybkich dotknięć trafia już w znikający ekran i nie może otworzyć ani zamknąć kolejnego. */
private val NavHostController.isSettled
    get() = currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED

private fun NavHostController.open(route: String) {
    if (isSettled) navigate(route) { launchSingleTop = true }
}

private fun NavHostController.back() {
    if (isSettled && previousBackStackEntry != null) popBackStack()
}

private fun NavHostController.openAlbum(id: String) = open("album/$id")

private fun Context.openInSpotify(albumId: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, "https://open.spotify.com/album/$albumId".toUri()))
    } catch (_: ActivityNotFoundException) {
        // Bez Spotify i bez przeglądarki nie ma czym otworzyć adresu.
    }
}

private fun Context.openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
