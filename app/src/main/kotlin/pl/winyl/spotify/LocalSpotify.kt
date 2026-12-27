package pl.winyl.spotify

import android.content.Context
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.types.Empty
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import pl.winyl.core.spotify.SpotifyAuth

/** Aplikacja Spotify na tym telefonie, sterowana bez otwierania jej na ekranie. */
interface LocalSpotify {
    /** Budzi ją w tle. False, gdy się nie udało. */
    suspend fun wake(): Boolean

    /** Przenosi granie na ten telefon. */
    suspend fun becomeActive()
    suspend fun play(trackUri: String)
    suspend fun pause()

    /** Bez tego Spotify nie mogłoby zasnąć. */
    fun release()
}

/**
 * App Remote, czyli biblioteka Spotify do sterowania aplikacją na tym samym telefonie. Granie i tak idzie przez Web
 * API, bo tylko ono puszcza listę utworów od wybranego miejsca, ale nie widzi ono telefonu, na którym Spotify śpi.
 */
class AppRemote(private val app: Context, private val clientId: String) : LocalSpotify {
    private var remote: SpotifyAppRemote? = null
    private val mutableProblem = MutableStateFlow<String?>(null)

    /** Dlaczego ostatnie budzenie się nie udało. */
    val problem: StateFlow<String?> = mutableProblem.asStateFlow()

    override suspend fun wake(): Boolean {
        if (remote?.isConnected == true) return true
        release()
        val params = ConnectionParams.Builder(clientId)
            .setRedirectUri(SpotifyAuth.REDIRECT_URI)
            .showAuthView(true)
            .build()
        val failure = withTimeoutOrNull(CONNECT_LIMIT_MS) {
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
        return failure.isEmpty()
    }

    override suspend fun becomeActive() {
        remote?.connectApi?.connectSwitchToLocalDevice()?.finish()
    }

    override suspend fun play(trackUri: String) {
        remote?.playerApi?.play(trackUri)?.finish()
    }

    override suspend fun pause() {
        remote?.playerApi?.pause()?.finish()
    }

    override fun release() {
        remote?.let(SpotifyAppRemote::disconnect)
        remote = null
    }

    /** O tym, czy się udało, i tak rozstrzyga lista urządzeń z Web API. */
    private suspend fun CallResult<Empty>.finish() {
        withTimeoutOrNull(COMMAND_LIMIT_MS) {
            suspendCancellableCoroutine { waiting ->
                setResultCallback { if (waiting.isActive) waiting.resume(Unit) }
                setErrorCallback { if (waiting.isActive) waiting.resume(Unit) }
            }
        }
    }

    private companion object {
        /** Za pierwszym razem Spotify pyta użytkownika o zgodę. */
        const val CONNECT_LIMIT_MS = 20_000L
        const val COMMAND_LIMIT_MS = 5_000L
    }
}
