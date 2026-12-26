package pl.winyl.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import pl.winyl.Graph
import pl.winyl.playback.PlayRequest

private const val START = "start"
private const val COLLECTION = "collection"
private const val ADD = "add"
private const val ALBUM = "album/{id}"
private const val SIDES = "sides/{id}"
private const val PLAYER = "player"
private const val SETTINGS = "settings"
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
    val play = rememberPlay(player, openPlayer)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (tab != null) {
                Column {
                    playerUi?.let { MiniPlayer(it, openPlayer, player.playback::pause, player.playback::resume) }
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
                ui?.let {
                    SettingsScreen(
                        ui = it,
                        onBack = nav::back,
                        onLogin = login,
                        onLogout = model::logout,
                        onDevice = model::setDevice,
                        onRefreshDevices = model::refreshDevices,
                        onVolume = model::setVolume,
                    )
                }
            }
        }
    }
}

/** Bez zgody na powiadomienia słuchanie też działa, tylko bez przycisku Stop w powiadomieniu. */
@Composable
private fun rememberPlay(player: PlayerModel, openPlayer: () -> Unit): (PlayRequest) -> Unit {
    if (Build.VERSION.SDK_INT < 33) return { player.play(it, openPlayer) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        player.awaitingPermission?.let { player.play(it, openPlayer) }
        player.awaitingPermission = null
    }
    return { request ->
        player.awaitingPermission = request
        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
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
