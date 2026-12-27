package pl.winyl.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
import pl.winyl.Journal
import pl.winyl.Graph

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

/** Menedżery plików nie są zgodne co do typu ZIP. */
private val ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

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
    val openListen = {
        nav.navigate(LISTEN) {
            // Odtwarzacz zamyka się sam, gdy nie ma czego pokazać, i zabrałby ze sobą ekran słuchania.
            popUpTo(PLAYER) { inclusive = true }
            launchSingleTop = true
        }
    }
    val ask = rememberPermissions(player) { wish ->
        when (wish) {
            is Wish.Play -> player.play(wish.request, openPlayer)
            is Wish.Learn -> graph.listener.learn(wish.album, wish.side)
            Wish.Listen -> {
                graph.listener.listen()
                openListen()
            }
        }
    }

    /** Czeka na potwierdzenie, że trwającą naukę można przerwać. */
    var afterLearning by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun interruptLearning(action: () -> Unit) {
        if (graph.listener.isLearning) afterLearning = action else action()
    }
    afterLearning?.let { action ->
        ConfirmDialog(
            title = "Przerwać naukę?",
            text = "Trwa nauka strony. Nic się nie zapisze i trzeba będzie zacząć ją od nowa.",
            confirmText = "Przerwij naukę",
            onConfirm = action,
            onDismiss = { afterLearning = null },
            dismissText = "Ucz dalej",
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (tab != null) {
                Column {
                    val isMicOn by graph.listener.isMicOn.collectAsStateWithLifecycle()
                    val learning by graph.listener.learning.collectAsStateWithLifecycle()
                    val learned = learning.takeIf { isMicOn }
                    if (learned != null) {
                        val openLearning = { nav.open("learn/${learned.album.id}/${learned.side.letter}") }
                        // Stop też prowadzi na ekran nauki, bo tam przerwanie trzeba potwierdzić.
                        MicBar(
                            title = learned.album.title,
                            details = "Uczę się strony ${learned.side.letter}",
                            onOpen = openLearning,
                            onStop = openLearning,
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
                    onListen = { interruptLearning { ask(Wish.Listen) } },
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
                    onPlay = { side, track ->
                        library.request(id, side, track)?.let { interruptLearning { ask(Wish.Play(it)) } }
                    },
                    onLearn = { side -> ui?.sides?.get(side)?.let { nav.open("learn/$id/${it.letter}") } },
                    onBoundaries = { side -> ui?.sides?.get(side)?.let { nav.open("boundaries/$id/${it.letter}") } },
                    onEditSides = {
                        if (graph.listener.learning.value?.album?.id != id) nav.open("sides/$id")
                        else interruptLearning {
                            graph.listener.stop()
                            nav.open("sides/$id")
                        }
                    },
                    onDelete = {
                        if (graph.listener.learning.value?.album?.id == id) graph.listener.stop()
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
                // Rozpoznana płyta mogła właśnie zacząć grać, więc trzeba zatrzymać też Spotify.
                val stop = {
                    player.end()
                    nav.back()
                }
                // Najpierw zamknięcie, bo inaczej powrót na Start odtworzyłby ten ekran razem z nim.
                val leaveTo = { tab: Tab ->
                    player.end()
                    nav.popBackStack(LISTEN, inclusive = true)
                    nav.openTab(tab)
                }
                BackHandler(onBack = stop)
                KeepScreenOn()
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
                        onAgain = { ask(Wish.Listen) },
                        onAdd = { leaveTo(Tab.ADD) },
                        onCollection = { leaveTo(Tab.COLLECTION) },
                        onAlbum = { id ->
                            player.end()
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
                        onStart = { model.wish?.let { interruptLearning { ask(it) } } },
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
                    val leaveTo = { tab: Tab ->
                        player.end()
                        nav.popBackStack(PLAYER, inclusive = true)
                        nav.openTab(tab)
                    }
                    PlayerScreen(
                        ui = ui,
                        login = loginUi,
                        onClose = nav::back,
                        onPause = player.playback::pause,
                        onResume = player.playback::resume,
                        onEnd = player::end,
                        onSync = { if (ui.follow == null) ask(Wish.Listen) else graph.listener.sync() },
                        onWrongRecord = { leaveTo(Tab.COLLECTION) },
                        onAdd = { leaveTo(Tab.ADD) },
                        onNextSide = player.playback::playNextSide,
                        onRetry = { if (ui.follow == null) player.playback.retry() else graph.listener.sync() },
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
                        onImport = {
                            interruptLearning {
                                if (graph.listener.isLearning) graph.listener.stop()
                                openFile.launch(ZIP_TYPES)
                            }
                        },
                        onCopyJournal = {
                            val clip = ClipData.newPlainText("Dziennik Winyla", Journal.text())
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                        },
                    )
                }
            }
        }
    }
}

/**
 * Pyta o zgody (zawsze także o powiadomienia, bo w nich jest przycisk Stop) i niezależnie od odpowiedzi spełnia życzenie:
 * o tym, że czegoś brakuje, mówi dopiero ekran.
 */
@Composable
private fun rememberPermissions(player: PlayerModel, fulfil: (Wish) -> Unit): (Wish) -> Unit {
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        player.awaitingPermission?.let(fulfil)
        player.awaitingPermission = null
    }
    return { wish ->
        val needed = buildList {
            if (wish !is Wish.Play) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        player.awaitingPermission = wish
        request.launch(needed.toTypedArray())
    }
}

/** Przez pierwsze sekundy użytkownik patrzy, czy płyta została poznana. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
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
