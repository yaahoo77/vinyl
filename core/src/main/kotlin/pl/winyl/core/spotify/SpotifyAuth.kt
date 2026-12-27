package pl.winyl.core.spotify

import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import pl.winyl.core.SpotifyException

/**
 * Rozpoczęte logowanie. Trzeba je zapisać przed otwarciem przeglądarki, bo system może w tym czasie
 * ubić aplikację. [verifier] jest tajny do końca logowania.
 */
data class PendingLogin(val state: String, val verifier: String) {
    override fun toString() = "PendingLogin"
}

class LoginFailed(val reason: Reason, detail: String) : Exception("Logowanie do Spotify nie powiodło się: $detail") {
    enum class Reason {
        /** Użytkownik nie zgodził się na dostęp. */
        DENIED,

        /** Przekierowanie nie należy do tego logowania. Trwające logowanie nadal można dokończyć. */
        STATE_MISMATCH,

        /** Spotify odrzuciło logowanie, np. kod wygasł. Trzeba zacząć od nowa. */
        REJECTED,
    }
}

class SpotifyAuth(
    private val clientId: String,
    private val store: TokenStore,
    private val accountsUrl: String = "https://accounts.spotify.com",
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun newLogin() = PendingLogin(state = randomString(16), verifier = randomString(32))

    fun authorizeUrl(login: PendingLogin): String = "$accountsUrl/authorize?" + formEncode(
        "client_id" to clientId,
        "response_type" to "code",
        "redirect_uri" to REDIRECT_URI,
        "state" to login.state,
        "scope" to SCOPES,
        "code_challenge_method" to "S256",
        "code_challenge" to codeChallenge(login.verifier),
    )

    /** Rzuca [LoginFailed] albo, gdy Spotify nie odpowiedziało poprawnie, [SpotifyException]. */
    suspend fun finishLogin(callbackUrl: String, login: PendingLogin) {
        val params = queryParams(callbackUrl)
        if (params["state"] != login.state) {
            throw LoginFailed(LoginFailed.Reason.STATE_MISMATCH, "niezgodny state")
        }
        params["error"]?.let { error ->
            val reason = if (error == "access_denied") LoginFailed.Reason.DENIED else LoginFailed.Reason.REJECTED
            throw LoginFailed(reason, error)
        }
        val code = params["code"] ?: throw LoginFailed(LoginFailed.Reason.REJECTED, "brak kodu")
        exclusive {
            val tokens = requestTokens(
                null,
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to REDIRECT_URI,
                "code_verifier" to login.verifier,
            ) ?: throw LoginFailed(LoginFailed.Reason.REJECTED, "invalid_grant")
            store.save(tokens)
        }
    }

    /**
     * Zwraca ważny access token, w razie potrzeby odświeżony. [rejected] to token, na który API odpowiedziało 401:
     * nie zostanie zwrócony ponownie, choćby według zegara był jeszcze ważny.
     */
    suspend fun accessToken(rejected: String? = null): String = exclusive {
        val tokens = store.load() ?: throw SpotifyException.LoginRequired()
        if (tokens.accessToken != rejected && now() < tokens.expiresAtMs - EXPIRY_MARGIN_MS) {
            tokens.accessToken
        } else {
            refresh(tokens).accessToken
        }
    }

    suspend fun logout() = exclusive { store.clear() }

    private suspend fun refresh(tokens: Tokens): Tokens {
        val refreshed = requestTokens(
            tokens.refreshToken,
            "grant_type" to "refresh_token",
            "refresh_token" to tokens.refreshToken,
        )
        if (refreshed == null) {
            store.clear()
            throw SpotifyException.LoginRequired()
        }
        store.save(refreshed)
        return refreshed
    }

    /** Zwraca null przy invalid_grant. [currentRefreshToken] zostaje, jeśli odpowiedź nie zawiera nowego. */
    private suspend fun requestTokens(currentRefreshToken: String?, vararg params: Pair<String, String>): Tokens? {
        val requestedAtMs = now()
        val response = httpRequest(
            method = "POST",
            url = "$accountsUrl/api/token",
            timeoutMs = timeoutMs,
            contentType = "application/x-www-form-urlencoded",
            body = formEncode("client_id" to clientId, *params),
        )
        if (response.isSuccess) {
            return response.parse { json ->
                Tokens(
                    accessToken = json.string("access_token"),
                    refreshToken = json.stringOrNull("refresh_token") ?: requireNotNull(currentRefreshToken),
                    expiresAtMs = requestedAtMs + json.long("expires_in") * 1000,
                )
            }
        }
        val error = (response.error as? JsonPrimitive)?.contentOrNull
        return when {
            error == "invalid_grant" -> null
            response.status == 429 -> throw SpotifyException.RateLimited(response.retryAfterSeconds)
            else -> throw SpotifyException.Http(response.status, error.orEmpty())
        }
    }

    /**
     * Blok działa poza korutyną wywołującego i sam zwalnia blokadę: gdyby anulowanie przerwało odświeżanie
     * po rotacji, a przed zapisem, nowy refresh token by przepadł i trzeba by się logować od nowa.
     */
    private suspend fun <T> exclusive(block: suspend () -> T): T {
        mutex.lock()
        return scope.async {
            try {
                block()
            } finally {
                mutex.unlock()
            }
        }.await()
    }

    companion object {
        const val REDIRECT_URI = "winyl-spotify://callback"

        /**
         * Zgoda na app-remote-control musi paść tutaj. Spotify pokazuje ją też samo, ale z tła, a to nowszy Android
         * po cichu blokuje.
         */
        const val SCOPES = "user-read-playback-state user-modify-playback-state app-remote-control"

        private const val EXPIRY_MARGIN_MS = 60_000L

        internal fun codeChallenge(verifier: String): String =
            base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        private fun randomString(byteCount: Int): String =
            base64Url(ByteArray(byteCount).also(SecureRandom()::nextBytes))

        private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        private fun queryParams(url: String): Map<String, String> =
            url.substringAfter('?', "").substringBefore('#').split('&')
                .associate { it.substringBefore('=') to decode(it.substringAfter('=', "")) }

        // Adres może podesłać dowolna aplikacja, więc błędne kodowanie nie może wywrócić programu.
        private fun decode(value: String): String =
            runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}
