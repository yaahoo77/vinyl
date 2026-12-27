package pl.winyl.spotify

import android.content.Context
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.CallResult
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.core.spotify.SpotifyAuth

/** Co naprawdę gra na tym telefonie. */
data class LocalPlace(val trackUri: String, val durationMs: Long, val positionMs: Long)

/** Aplikacja Spotify na tym telefonie, sterowana bez otwierania jej na ekranie. */
interface LocalSpotify {
    /** Budzi ją w tle. False, gdy się nie udało. Za pierwszym razem Spotify pyta użytkownika o zgodę. */
    suspend fun wake(limitMs: Long = 20_000): Boolean

    /** Przenosi granie na ten telefon. */
    suspend fun becomeActive()
    suspend fun play(trackUri: String)
    suspend fun pause()
    suspend fun seekTo(positionMs: Long)

    /** Null, gdy nic nie gra albo nie ma połączenia. */
    suspend fun place(): LocalPlace?

    /** Bez tego Spotify nie mogłoby zasnąć. */
    fun release()
}

/**
 * App Remote, czyli biblioteka Spotify do sterowania aplikacją na tym samym telefonie. Granie i tak idzie przez Web
 * API, bo tylko ono puszcza listę utworów, ale nie widzi ono telefonu, na którym Spotify śpi. Biblioteka działa
 * w wątku głównym.
 */
class AppRemote(private val app: Context, private val clientId: String) : LocalSpotify {
    private var remote: SpotifyAppRemote? = null
    private val mutableProblem = MutableStateFlow<String?>(null)

    /** Dlaczego ostatnie budzenie się nie udało. */
    val problem: StateFlow<String?> = mutableProblem.asStateFlow()

    override suspend fun wake(limitMs: Long): Boolean = withContext(Dispatchers.Main.immediate) {
        if (remote?.isConnected == true) return@withContext true
        release()
        val params = ConnectionParams.Builder(clientId)
            .setRedirectUri(SpotifyAuth.REDIRECT_URI)
            .showAuthView(true)
            .build()
        val failure = withTimeoutOrNull(limitMs) {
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
                        if (waiting.isActive) waiting.resume(error.javaClass.simpleName)
                    }
                })
            }
        } ?: "brak odpowiedzi"
        mutableProblem.value = failure.ifEmpty { null }
        failure.isEmpty()
    }

    override suspend fun becomeActive() {
        ask { it.connectApi.connectSwitchToLocalDevice() }
    }

    override suspend fun play(trackUri: String) {
        ask { it.playerApi.play(trackUri) }
    }

    override suspend fun pause() {
        ask { it.playerApi.pause() }
    }

    override suspend fun seekTo(positionMs: Long) {
        ask { it.playerApi.seekTo(positionMs) }
    }

    override suspend fun place(): LocalPlace? {
        val state = ask { it.playerApi.playerState }?.takeIf { !it.isPaused } ?: return null
        val track = state.track ?: return null
        return LocalPlace(track.uri, track.duration, state.playbackPosition)
    }

    override fun release() {
        remote?.let(SpotifyAppRemote::disconnect)
        remote = null
    }

    /** Null przy braku połączenia i po błędzie: o tym, czy się udało, i tak rozstrzyga następny odczyt. */
    private suspend fun <T> ask(request: (SpotifyAppRemote) -> CallResult<T>): T? = withContext(Dispatchers.Main.immediate) {
        val connected = remote?.takeIf { it.isConnected } ?: return@withContext null
        withTimeoutOrNull(ANSWER_LIMIT_MS) {
            suspendCancellableCoroutine { waiting ->
                request(connected)
                    .setResultCallback { if (waiting.isActive) waiting.resume(it) }
                    .setErrorCallback { if (waiting.isActive) waiting.resume(null) }
            }
        }
    }

    private companion object {
        const val ANSWER_LIMIT_MS = 5_000L
    }
}
