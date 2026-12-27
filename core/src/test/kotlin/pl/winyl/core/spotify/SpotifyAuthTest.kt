package pl.winyl.core.spotify

import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.SpotifyException

class SpotifyAuthTest {
    private val nowMs = 1_000_000_000L
    private val valid = Tokens("access-old", "refresh-old", nowMs + 3_600_000)
    private val expired = Tokens("access-old", "refresh-old", nowMs - 1)
    private val login = PendingLogin(state = "stan", verifier = "weryfikator")
    private val rotated = """{"access_token":"access-new","token_type":"Bearer","expires_in":3600,"refresh_token":"refresh-new"}"""
    private val notRotated = """{"access_token":"access-new","token_type":"Bearer","expires_in":3600}"""

    private var respond: (Request) -> Response = { Response(200, rotated) }
    private val server = FakeServer { respond(it) }
    private val store = MemoryStore()

    private fun auth(url: String = server.url, timeoutMs: Int = 5_000) =
        SpotifyAuth("klient", store, url, timeoutMs) { nowMs }

    @After
    fun tearDown() = server.close()

    @Test
    fun `wyzwanie PKCE zgodne z RFC 7636 dodatek B`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            SpotifyAuth.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `adres logowania ma wszystkie parametry`() {
        val url = SpotifyAuth("klient", store).authorizeUrl(login)
        assertEquals(
            "https://accounts.spotify.com/authorize?client_id=klient&response_type=code" +
                "&redirect_uri=winyl-spotify%3A%2F%2Fcallback&state=stan" +
                "&scope=user-read-playback-state%20user-modify-playback-state%20app-remote-control" +
                "&code_challenge_method=S256&code_challenge=" + SpotifyAuth.codeChallenge("weryfikator"),
            url,
        )
        assertFalse(url.contains("weryfikator"))
        URI(url)
    }

    @Test
    fun `nowe logowanie ma losowy state i poprawny verifier`() {
        val first = auth().newLogin()
        val second = auth().newLogin()
        assertTrue(first.verifier.matches(Regex("[A-Za-z0-9._~-]{43,128}")))
        assertNotEquals(first.verifier, second.verifier)
        assertNotEquals(first.state, second.state)
    }

    @Test
    fun `logowanie konczy sie po odtworzeniu danych w nowym procesie`() = runBlocking {
        val started = auth().newLogin()
        val restored = PendingLogin(started.state, started.verifier)
        auth().finishLogin("winyl-spotify://callback?code=kod%2B1&state=${started.state}", restored)

        assertEquals(Tokens("access-new", "refresh-new", nowMs + 3_600_000), store.tokens)
        val request = server.requests.single()
        assertEquals("POST /api/token", request.line)
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-type"])
        assertNull(request.authorization)
        assertEquals(
            mapOf(
                "client_id" to "klient",
                "grant_type" to "authorization_code",
                "code" to "kod%2B1",
                "redirect_uri" to "winyl-spotify%3A%2F%2Fcallback",
                "code_verifier" to started.verifier,
            ),
            request.form,
        )
    }

    @Test
    fun `zly albo brakujacy state nie wymienia kodu`() = runBlocking {
        listOf(
            "winyl-spotify://callback?code=kod&state=inny",
            "winyl-spotify://callback?code=kod",
            "winyl-spotify://callback?error=access_denied",
            "winyl-spotify://callback?code=kod&state=%zz",
            "winyl-spotify://callback",
        ).forEach { url ->
            val error = assertFails<LoginFailed> { auth().finishLogin(url, login) }
            assertEquals(url, LoginFailed.Reason.STATE_MISMATCH, error.reason)
        }
        assertTrue(server.requests.isEmpty())
        assertNull(store.tokens)
    }

    @Test
    fun `odmowa i inne bledy przekierowania`() = runBlocking {
        mapOf(
            "error=access_denied&state=stan" to LoginFailed.Reason.DENIED,
            "error=server_error&state=stan" to LoginFailed.Reason.REJECTED,
            "state=stan" to LoginFailed.Reason.REJECTED,
        ).forEach { (query, reason) ->
            val error = assertFails<LoginFailed> { auth().finishLogin("winyl-spotify://callback?$query", login) }
            assertEquals(query, reason, error.reason)
        }
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `odrzucony kod nie rusza dotychczasowych tokenow`() = runBlocking {
        store.tokens = valid
        respond = { Response(400, """{"error":"invalid_grant","error_description":"Authorization code expired"}""") }
        val error = assertFails<LoginFailed> {
            auth().finishLogin("winyl-spotify://callback?code=kod&state=stan", login)
        }
        assertEquals(LoginFailed.Reason.REJECTED, error.reason)
        assertEquals(valid, store.tokens)
    }

    @Test
    fun `wazny token nie wymaga sieci`() = runBlocking {
        store.tokens = valid
        assertEquals("access-old", auth().accessToken())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `brak tokenow wymaga logowania`() = runBlocking {
        assertFails<SpotifyException.LoginRequired> { auth().accessToken() }
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `token odswiezany z zapasem i refresh token rotowany`() = runBlocking {
        store.tokens = valid.copy(expiresAtMs = nowMs + 30_000)
        assertEquals("access-new", auth().accessToken())
        assertEquals(Tokens("access-new", "refresh-new", nowMs + 3_600_000), store.tokens)
        assertEquals(
            mapOf("client_id" to "klient", "grant_type" to "refresh_token", "refresh_token" to "refresh-old"),
            server.requests.single().form,
        )
        assertNull(server.requests.single().authorization)
    }

    @Test
    fun `bez rotacji zostaje stary refresh token`() = runBlocking {
        store.tokens = expired
        respond = { Response(200, notRotated) }
        assertEquals("access-new", auth().accessToken())
        assertEquals(Tokens("access-new", "refresh-old", nowMs + 3_600_000), store.tokens)
    }

    @Test
    fun `invalid_grant czysci tokeny`() = runBlocking {
        store.tokens = expired
        respond = { Response(400, """{"error":"invalid_grant","error_description":"Refresh token revoked"}""") }
        assertFails<SpotifyException.LoginRequired> { auth().accessToken() }
        assertNull(store.tokens)
    }

    @Test
    fun `invalid_client, 5xx, 429 i zla tresc nie czyszcza tokenow`() = runBlocking {
        store.tokens = expired
        for (status in listOf(400, 401)) {
            respond = { Response(status, """{"error":"invalid_client"}""") }
            assertEquals(status, assertFails<SpotifyException.Http> { auth().accessToken() }.status)
        }

        respond = { Response(503, "<html>awaria</html>") }
        assertEquals(503, assertFails<SpotifyException.Http> { auth().accessToken() }.status)

        respond = { Response(429, """{"error":"rate_limited"}""", mapOf("Retry-After" to "7")) }
        assertEquals(7, assertFails<SpotifyException.RateLimited> { auth().accessToken() }.retryAfterSeconds)

        respond = { Response(200, """{"access_token":"tajne-abc" "refresh_token":"tajne-def"}""") }
        val malformed = assertFails<SpotifyException.Http> { auth().accessToken() }
        assertFalse(malformed.stackTraceToString().contains("tajne"))

        assertEquals("5xx i 429 nie są ponawiane dla POST", 5, server.requests.size)
        assertEquals(expired, store.tokens)
    }

    @Test
    fun `brak sieci nie czysci tokenow`() = runBlocking {
        store.tokens = expired
        assertFails<SpotifyException.NoNetwork> { auth(url = closedPortUrl()).accessToken() }
        assertEquals(expired, store.tokens)
    }

    @Test
    fun `zerwane polaczenie nie wysyla odswiezenia drugi raz`() = runBlocking {
        store.tokens = expired
        val connections = AtomicInteger()
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { socket ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        socket.accept().use {
                            connections.incrementAndGet()
                            it.getInputStream().read(ByteArray(8192))
                        }
                    }
                }
            }
            assertFails<SpotifyException.NoNetwork> {
                auth(url = "http://127.0.0.1:${socket.localPort}").accessToken()
            }
        }
        assertEquals(1, connections.get())
        assertEquals(expired, store.tokens)
    }

    @Test
    fun `rownolegle wywolania daja jedno odswiezenie`() = runBlocking {
        store.tokens = expired
        respond = {
            Thread.sleep(100)
            Response(200, rotated)
        }
        val auth = auth()
        val results = List(10) { async(Dispatchers.Default) { auth.accessToken() } }.awaitAll()
        assertEquals(List(10) { "access-new" }, results)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `odrzucony token odswiezany raz dla wielu wywolan`() = runBlocking {
        store.tokens = valid
        val auth = auth()
        val results = List(10) { async(Dispatchers.Default) { auth.accessToken(rejected = "access-old") } }.awaitAll()
        assertEquals(List(10) { "access-new" }, results)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `anulowanie w trakcie odswiezania nie gubi nowego tokenu`() = runBlocking {
        store.tokens = expired
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        respond = {
            received.countDown()
            release.await()
            Response(200, rotated)
        }
        val auth = auth()
        val job = launch(Dispatchers.Default) { auth.accessToken() }
        received.await()
        withTimeout(1_000) { job.cancelAndJoin() }
        release.countDown()

        assertEquals("access-new", auth.accessToken())
        assertEquals("refresh-new", store.tokens?.refreshToken)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `wylogowanie w trakcie odswiezania zostawia pusty magazyn`() = runBlocking {
        store.tokens = expired
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        respond = {
            received.countDown()
            release.await()
            Response(200, rotated)
        }
        val auth = auth()
        val token = async(Dispatchers.Default) { auth.accessToken() }
        received.await()
        val logout = launch(Dispatchers.Default) { auth.logout() }
        release.countDown()
        token.await()
        logout.join()
        assertNull(store.tokens)
    }

    @Test
    fun `toString nie ujawnia sekretow`() {
        val tokens = Tokens("tajny-access", "tajny-refresh", 5)
        assertFalse(tokens.toString().contains("tajny"))
        assertFalse(PendingLogin("tajny-state", "tajny-verifier").toString().contains("tajny"))
    }
}
