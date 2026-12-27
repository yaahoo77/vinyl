package pl.winyl

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings.Global
import androidx.core.content.ContextCompat
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.core.session.SessionRunner
import pl.winyl.core.spotify.SpotifyApi
import pl.winyl.core.spotify.SpotifyAuth
import pl.winyl.data.Backup
import pl.winyl.data.Library
import pl.winyl.data.PrefsVolumeMemory
import pl.winyl.data.Settings
import pl.winyl.data.WinylDb
import pl.winyl.listening.Listener
import pl.winyl.listening.microphone
import pl.winyl.playback.Playback
import pl.winyl.spotify.DeviceFinder
import pl.winyl.spotify.AppRemote
import pl.winyl.spotify.EncryptedTokenStore
import pl.winyl.spotify.Login
import pl.winyl.spotify.PhonePlayer

class WinylApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        val spotify = try {
            packageManager.getPackageInfo("com.spotify.music", 0).versionName
        } catch (_: PackageManager.NameNotFoundException) {
            "brak"
        }
        Journal.add("Winyl ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.SDK_INT}, ${Build.MODEL}, Spotify $spotify")
    }
}

val Context.graph: Graph get() = (applicationContext as WinylApp).graph

/** Obiekty żyjące tyle co proces. [SpotifyAuth] musi być jeden, bo pilnuje rotacji tokenów. */
class Graph(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tokens = EncryptedTokenStore(prefs("tokens"))
    private val auth = SpotifyAuth(BuildConfig.SPOTIFY_CLIENT_ID, tokens)

    val spotify = SpotifyApi(auth)
    val localSpotify = AppRemote(app, BuildConfig.SPOTIFY_CLIENT_ID)
    val login = Login(auth, prefs("login"), scope, tokens.isLoggedIn)
    val settings = Settings(prefs("settings"))
    val library = Library(Room.databaseBuilder(app, WinylDb::class.java, "winyl.db").build())
    val backup = Backup(scope, library, app.contentResolver)
    val finder = DeviceFinder(spotify, ::phoneNames, localSpotify, ::openSpotify)
    private val player = PhonePlayer(
        api = spotify,
        local = localSpotify,
        isThisPhone = { settings.device.value == null },
        album = { playback.album },
        nowMs = SystemClock::elapsedRealtime,
    )
    val playback: Playback = Playback(
        scope = scope,
        runner = SessionRunner(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            player = player,
            volumeMemory = PrefsVolumeMemory(prefs("lowered_volume")),
            nowMs = SystemClock::elapsedRealtime,
            onSideListened = library::addPlay,
        ),
        player = player,
        finder = finder,
        settings = settings,
        nowMs = SystemClock::elapsedRealtime,
        findRecord = { albumId -> library.records.first().find { it.album.id == albumId } },
        // Włączony mikrofon ma już tę usługę, a przy zgaszonym ekranie Android nie pozwoliłby uruchomić jej ponownie.
        startService = { if (!listener.isMicOn.value) SessionService.start(app) },
        isFollowed = { listener.following.value != null },
    )
    val listener: Listener = Listener(
        scope = scope,
        library = library,
        playback = playback,
        sound = { microphone(app, SystemClock::elapsedRealtime) },
        hasPermission = {
            ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        },
        startService = { SessionService.start(app) },
        nowMs = SystemClock::elapsedRealtime,
    )

    init {
        scope.launch {
            combine(playback.isBusy, listener.isMicOn) { isBusy, isMicOn -> isBusy || isMicOn }
                .distinctUntilChanged().collect { isInUse -> if (!isInUse) localSpotify.release() }
        }
    }

    /** Bez tokenów nie da się już zatrzymać muzyki ani oddać głośności, więc kasujemy je dopiero po sprzątaniu. */
    fun logout() {
        scope.launch {
            listener.stop()
            playback.end()
            withTimeoutOrNull(LOGOUT_LIMIT_MS) { playback.isBusy.first { !it } }
            login.logout()
        }
    }

    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Spotify nazywa telefon jego nazwą z ustawień albo modelem. */
    private fun phoneNames(): List<String> = listOfNotNull(
        Global.getString(app.contentResolver, Global.DEVICE_NAME),
        Build.MODEL,
        "${Build.MANUFACTURER} ${Build.MODEL}",
    )

    private fun openSpotify(): Boolean {
        val intent = app.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE) ?: return false
        app.startActivity(intent)
        return true
    }

    private companion object {
        const val SPOTIFY_PACKAGE = "com.spotify.music"
        const val LOGOUT_LIMIT_MS = 15_000L
    }
}
