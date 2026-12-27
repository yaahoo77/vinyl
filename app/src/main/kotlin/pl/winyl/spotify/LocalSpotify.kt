package pl.winyl.spotify

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.types.Repeat
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.Journal
import pl.winyl.core.Track
import pl.winyl.core.spotify.SpotifyAuth

/** Co naprawdę robi Spotify na tym telefonie. */
data class LocalState(
    val track: Track?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val isShuffling: Boolean,
    val isRepeating: Boolean,
)

/** Aplikacja Spotify na tym telefonie, sterowana bez otwierania jej na ekranie. */
interface LocalSpotify {
    /** Głośność multimediów telefonu. */
    var volumePercent: Int

    /**
     * Budzi ją w tle. False, gdy się nie udało. [askUser]: Spotify może zapytać o zgodę na sterowanie, ale tylko
     * wtedy, gdy samo jest na ekranie.
     */
    suspend fun wake(askUser: Boolean = false): Boolean

    /** Przenosi granie na ten telefon. */
    suspend fun becomeActive()
    suspend fun playAlbum(albumUri: String, trackIndex: Int)
    suspend fun playTrack(trackUri: String)
    suspend fun resume()
    suspend fun pause()
    suspend fun seekTo(positionMs: Long)
    suspend fun disableShuffle()
    suspend fun disableRepeat()

    /** Null, gdy nie ma połączenia. */
    suspend fun state(): LocalState?

    /** Bez tego Spotify nie mogłoby zasnąć. */
    fun release()
}

/** App Remote, czyli biblioteka Spotify do sterowania aplikacją na tym samym telefonie. Działa w wątku głównym. */
class AppRemote(private val app: Context, private val clientId: String) : LocalSpotify {
    private val audio = app.getSystemService(AudioManager::class.java)
    private val connecting = Mutex()
    private var remote: SpotifyAppRemote? = null
    private val mutableProblem = MutableStateFlow<String?>(null)
    private var failedAtMs: Long? = null

    /** Dlaczego ostatnie budzenie się nie udało. */
    val problem: StateFlow<String?> = mutableProblem.asStateFlow()

    override var volumePercent: Int
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        set(percent) {
            val steps = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            // Najniższy stopień jeszcze słychać, a zero wyłączyłoby Spotify bez śladu na ekranie.
            val step = (percent * steps / 100.0).roundToInt().coerceAtLeast(if (percent > 0) 1 else 0)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        }

    override suspend fun wake(askUser: Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        // Dwa połączenia naraz trzymałyby Spotify włączone aż do zamknięcia aplikacji.
        connecting.withLock {
            when {
                remote?.isConnected == true -> true
                // Każda próba to kilka sekund ciszy, a przyczyna rzadko mija sama.
                !askUser && failedAtMs.let { it != null && SystemClock.elapsedRealtime() - it < RETRY_MS } -> false
                else -> connect(askUser)
            }
        }
    }

    private suspend fun connect(askUser: Boolean): Boolean {
        disconnect()
        val params = ConnectionParams.Builder(clientId)
            .setRedirectUri(SpotifyAuth.REDIRECT_URI)
            .showAuthView(askUser)
            .build()
        val failure = withTimeoutOrNull(if (askUser) ASK_LIMIT_MS else CONNECT_LIMIT_MS) {
            suspendCancellableCoroutine { waiting ->
                SpotifyAppRemote.connect(app, params, object : Connector.ConnectionListener {
                    override fun onConnected(connected: SpotifyAppRemote) {
                        if (waiting.isActive) {
                            remote = connected
                            waiting.resume("")
                        } else {
                            SpotifyAppRemote.disconnect(connected)
                        }
                    }

                    override fun onFailure(error: Throwable) {
                        Journal.add("połączenie: ${error.javaClass.simpleName} ${error.message}")
                        if (waiting.isActive) waiting.resume(error.javaClass.simpleName)
                    }
                })
            }
        } ?: "brak odpowiedzi"
        Journal.add("budzenie Spotify${if (askUser) " z pytaniem o zgodę" else ""}: ${failure.ifEmpty { "ok" }}")
        failedAtMs = if (failure.isEmpty()) null else SystemClock.elapsedRealtime()
        mutableProblem.value = failure.ifEmpty { null }
        return failure.isEmpty()
    }

    override suspend fun becomeActive() {
        ask("na ten telefon") { it.connectApi.connectSwitchToLocalDevice() }
    }

    override suspend fun playAlbum(albumUri: String, trackIndex: Int) {
        ask("graj $albumUri nr $trackIndex") { it.playerApi.skipToIndex(albumUri, trackIndex) }
    }

    override suspend fun playTrack(trackUri: String) {
        ask("graj $trackUri") { it.playerApi.play(trackUri) }
    }

    override suspend fun resume() {
        ask("wznów") { it.playerApi.resume() }
    }

    override suspend fun pause() {
        ask("pauza") { it.playerApi.pause() }
    }

    override suspend fun seekTo(positionMs: Long) {
        ask("przewiń na $positionMs") { it.playerApi.seekTo(positionMs) }
    }

    override suspend fun disableShuffle() {
        ask("bez losowania") { it.playerApi.setShuffle(false) }
    }

    override suspend fun disableRepeat() {
        ask("bez powtarzania") { it.playerApi.setRepeat(Repeat.OFF) }
    }

    override suspend fun state(): LocalState? {
        val state = ask(null) { it.playerApi.playerState } ?: return null
        return LocalState(
            track = state.track?.let { Track(it.uri, it.name, it.duration) },
            isPlaying = !state.isPaused,
            positionMs = state.playbackPosition,
            isShuffling = state.playbackOptions.isShuffling,
            isRepeating = state.playbackOptions.repeatMode != Repeat.OFF,
        )
    }

    override fun release() {
        disconnect()
        failedAtMs = null
    }

    private fun disconnect() {
        remote?.let(SpotifyAppRemote::disconnect)
        remote = null
    }

    /** Null przy braku połączenia i po błędzie: o tym, czy się udało, i tak rozstrzyga następny odczyt stanu. */
    private suspend fun <T> ask(label: String?, request: (SpotifyAppRemote) -> CallResult<T>): T? =
        withContext(Dispatchers.Main.immediate) {
            val connected = remote?.takeIf { it.isConnected }
            if (connected == null) {
                Journal.add("${label ?: "stan"}: brak połączenia")
                return@withContext null
            }
            var failure = "brak odpowiedzi"
            val answer = withTimeoutOrNull(ANSWER_LIMIT_MS) {
                suspendCancellableCoroutine { waiting ->
                    request(connected)
                        .setResultCallback { if (waiting.isActive) waiting.resume(it) }
                        .setErrorCallback {
                            failure = "${it.javaClass.simpleName} ${it.message}"
                            if (waiting.isActive) waiting.resume(null)
                        }
                }
            }
            if (answer == null || label != null) Journal.add("${label ?: "stan"}: ${if (answer == null) failure else "ok"}")
            answer
        }

    private companion object {
        const val CONNECT_LIMIT_MS = 8_000L
        const val ASK_LIMIT_MS = 30_000L
        const val RETRY_MS = 60_000L
        const val ANSWER_LIMIT_MS = 5_000L
    }
}
