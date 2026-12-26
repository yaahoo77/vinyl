package pl.winyl

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings.Global
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import pl.winyl.core.session.SessionRunner
import pl.winyl.core.spotify.SpotifyApi
import pl.winyl.core.spotify.SpotifyAuth
import pl.winyl.data.Library
import pl.winyl.data.PrefsVolumeMemory
import pl.winyl.data.Settings
import pl.winyl.data.WinylDb
import pl.winyl.playback.Playback
import pl.winyl.playback.PlaybackService
import pl.winyl.spotify.DeviceFinder
import pl.winyl.spotify.EncryptedTokenStore
import pl.winyl.spotify.Login

class WinylApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
    }
}

val Context.graph: Graph get() = (applicationContext as WinylApp).graph

/** Obiekty żyjące tyle co proces. [SpotifyAuth] musi być jeden, bo pilnuje rotacji tokenów. */
class Graph(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tokens = EncryptedTokenStore(prefs("tokens"))
    private val auth = SpotifyAuth(BuildConfig.SPOTIFY_CLIENT_ID, tokens)

    val spotify = SpotifyApi(auth)
    val login = Login(auth, prefs("login"), scope, tokens.isLoggedIn)
    val settings = Settings(prefs("settings"))
    val library = Library(Room.databaseBuilder(app, WinylDb::class.java, "winyl.db").build().library())
    val finder = DeviceFinder(spotify, ::phoneNames, ::openSpotify)
    val playback = Playback(
        scope = scope,
        runner = SessionRunner(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            player = spotify,
            volumeMemory = PrefsVolumeMemory(prefs("lowered_volume")),
            nowMs = SystemClock::elapsedRealtime,
            onSideListened = library::addPlay,
        ),
        finder = finder,
        settings = settings,
        nowMs = SystemClock::elapsedRealtime,
        startService = { PlaybackService.start(app) },
    )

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
    }
}
