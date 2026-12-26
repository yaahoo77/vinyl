package pl.winyl.core.spotify

import java.net.URLDecoder
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.winyl.core.AlbumSummary
import pl.winyl.core.Device
import pl.winyl.core.SpotifyException
import pl.winyl.core.Track

class SpotifyApiTest {
    private var respond: (Request) -> Response = { Response(204) }
    private val server = FakeServer { respond(it) }
    private val refreshes = java.util.concurrent.atomic.AtomicInteger()
    private val accounts = FakeServer {
        Response(200, """{"access_token":"token-${refreshes.incrementAndGet()}","expires_in":3600}""")
    }
    private val store = MemoryStore(Tokens("token-0", "refresh", Long.MAX_VALUE))
    private val api = api()

    private fun api(url: String = server.url, timeoutMs: Int = 30_000) =
        SpotifyApi(SpotifyAuth("klient", store, accounts.url), url, timeoutMs)

    private fun error(status: Int, message: String, reason: String? = null) =
        """{"error":{"status":$status,"message":"$message"${reason?.let { ""","reason":"$it"""" }.orEmpty()}}}"""

    @After
    fun tearDown() {
        server.close()
        accounts.close()
    }

    @Test
    fun `wyszukiwanie mapuje albumy`() = runBlocking {
        respond = {
            Response(
                200,
                """{"albums":{"items":[
                    {"id":"a1","uri":"spotify:album:a1","name":"Nowe sytuacje","total_tracks":9,"release_date":"1983-05",
                     "artists":[{"name":"Republika"},{"name":"Gość"}],
                     "images":[{"url":"https://i/640","width":640,"height":640},{"url":"https://i/64","width":null,"height":null}]},
                    {"id":"a2","name":"Bez okładki","total_tracks":1,"release_date":"","artists":[{"name":"X"}],"images":[]}
                ]}}""",
            )
        }
        assertEquals(
            listOf(
                AlbumSummary("a1", "Nowe sytuacje", "Republika, Gość", "1983", "https://i/640", 9),
                AlbumSummary("a2", "Bez okładki", "X", null, null, 1),
            ),
            api.searchAlbums("nowe sytuacje"),
        )
        assertEquals("GET /v1/search?q=nowe%20sytuacje&type=album&limit=10", server.lines.single())
        assertEquals("Bearer token-0", server.requests.single().authorization)
    }

    @Test
    fun `wyszukiwanie koduje polskie znaki i znaki specjalne`() = runBlocking {
        respond = { Response(200, """{"albums":{"items":[]}}""") }
        val query = "Zażółć gęślą jaźń & AC/DC + 100% \"live\" #1? 🎸"
        api.searchAlbums("  $query ")
        val target = server.requests.single().target
        assertEquals(query, URLDecoder.decode(target.substringAfter("q=").substringBefore("&type"), "UTF-8"))
        assertTrue(target, target.contains("%20%2B%20") && target.endsWith("&type=album&limit=10"))
    }

    @Test
    fun `puste zapytanie bez sieci, dlugie przyciete do 250 znakow`() = runBlocking {
        respond = { Response(200, """{"albums":{"items":[]}}""") }
        assertEquals(emptyList<AlbumSummary>(), api.searchAlbums("   "))
        assertTrue(server.requests.isEmpty())
        api.searchAlbums("a".repeat(300))
        assertEquals("a".repeat(250), server.requests.single().target.substringAfter("q=").substringBefore('&'))
    }

    private fun trackJson(disc: Int, number: Int) =
        """{"type":"track","uri":"spotify:track:$disc-$number","name":"Utwór $disc/$number","duration_ms":${number * 1000},"disc_number":$disc,"track_number":$number}"""

    private fun albumJson(tracks: List<String>, next: String?) =
        """{"id":"a1","uri":"spotify:album:a1","name":"Długi","release_date":"1999","artists":[{"name":"X"}],"images":[],
            "tracks":{"items":$tracks,"next":${next?.let { "\"$it\"" }}}}"""

    @Test
    fun `dlugi album pobierany stronami i ulozony wedlug plyt`() = runBlocking {
        val all = (1..60).map { trackJson(2, it) } + (1..60).map { trackJson(1, it) }
        respond = { request ->
            val offset = request.target.substringAfter("offset=", "").toIntOrNull()
            val from = offset ?: 0
            val next = if (from + 50 < all.size) "https://api.spotify.com/next" else null
            val page = all.subList(from, minOf(from + 50, all.size))
            Response(
                200,
                if (offset == null) albumJson(page, next)
                else """{"items":$page,"next":${next?.let { "\"$it\"" }}}""",
            )
        }
        val album = api.album("a1")
        assertEquals(
            listOf(
                "GET /v1/albums/a1",
                "GET /v1/albums/a1/tracks?limit=50&offset=50",
                "GET /v1/albums/a1/tracks?limit=50&offset=100",
            ),
            server.lines,
        )
        val expected = (1..2).flatMap { disc -> (1..60).map { "spotify:track:$disc-$it" } }
        assertEquals(expected, album.tracks.map { it.uri })
        assertEquals("spotify:album:a1", album.uri)
        assertEquals("1999", album.year)
        assertEquals(Track("spotify:track:1-2", "Utwór 1/2", 2000), album.tracks[1])
    }

    @Test
    fun `krotki album to jedno zapytanie`() = runBlocking {
        respond = { Response(200, albumJson(listOf(trackJson(1, 1)), null)) }
        assertEquals(1, api.album("a1").tracks.size)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `album nieznaleziony to zwykly blad HTTP`() = runBlocking {
        respond = { Response(404, error(404, "Resource not found")) }
        val error = assertFails<SpotifyException.Http> { api.album("a1") }
        assertEquals(404, error.status)
        assertEquals("Spotify: HTTP 404 Resource not found", error.message)
    }

    @Test
    fun `urzadzenia bez identyfikatora sa pomijane`() = runBlocking {
        respond = {
            Response(
                200,
                """{"devices":[
                    {"id":"d1","name":"Głośnik","type":"Speaker","is_active":true,"is_restricted":false,"volume_percent":40,"supports_volume":true},
                    {"id":"d2","name":"TV","type":"TV","is_active":false,"is_restricted":true,"volume_percent":null,"supports_volume":false},
                    {"id":null,"name":"?","type":"Speaker","is_active":false,"is_restricted":true,"volume_percent":null,"supports_volume":false}
                ]}""",
            )
        }
        assertEquals(
            listOf(
                Device("d1", "Głośnik", "Speaker", true, false, 40, true),
                Device("d2", "TV", "TV", false, true, null, false),
            ),
            api.devices(),
        )
        assertEquals("GET /v1/me/player/devices", server.lines.single())
    }

    @Test
    fun `stan odtwarzania z utworem`() = runBlocking {
        respond = {
            Response(
                200,
                """{"device":{"id":"d1","name":"Tel","type":"Smartphone","is_active":true,"is_restricted":false,"volume_percent":100,"supports_volume":true},
                    "is_playing":true,"progress_ms":1234,"currently_playing_type":"track","item":${trackJson(1, 3)}}""",
            )
        }
        val state = api.state()!!
        assertEquals("d1", state.device?.id)
        assertTrue(state.isPlaying)
        assertEquals(1234, state.progressMs)
        assertEquals(Track("spotify:track:1-3", "Utwór 1/3", 3000), state.track)
        assertEquals("GET /v1/me/player", server.lines.single())
    }

    @Test
    fun `stan odtwarzania mowi o losowaniu i powtarzaniu`() = runBlocking {
        fun state(fields: String) = Response(200, """{"is_playing":false,"item":null$fields}""")
        val expected = mapOf(
            ""","shuffle_state":true,"repeat_state":"off"""" to (true to false),
            ""","shuffle_state":false,"repeat_state":"context"""" to (false to true),
            ""","shuffle_state":false,"repeat_state":"track"""" to (false to true),
            "" to (false to false),
        )
        for ((fields, flags) in expected) {
            respond = { state(fields) }
            val state = api.state()!!
            assertEquals(fields, flags, state.isShuffling to state.isRepeating)
        }
    }

    @Test
    fun `stan bez utworu, z odcinkiem i brak aktywnego Spotify`() = runBlocking {
        respond = { Response(200, """{"device":{"id":null},"is_playing":true,"progress_ms":null,"currently_playing_type":"ad","item":null}""") }
        val ad = api.state()!!
        assertNull(ad.track)
        assertNull(ad.device)
        assertEquals(0, ad.progressMs)

        respond = {
            Response(200, """{"is_playing":true,"item":{"type":"episode","uri":"spotify:episode:e","name":"O","duration_ms":1}}""")
        }
        assertNull(api.state()!!.track)

        respond = { Response(204) }
        assertNull(api.state())
    }

    @Test
    fun `polecenia maja dokladne metody, sciezki i tresc`() = runBlocking {
        api.play("d 1", listOf("spotify:track:a", "spotify:track:b"), 1500)
        api.resume("d1")
        api.pause("d1")
        api.seek("d1", 60_000)
        api.setVolume("d1", 35)
        api.disableShuffle("d 1")
        api.disableRepeat("d1")
        assertEquals(
            listOf(
                "PUT /v1/me/player/play?device_id=d%201",
                "PUT /v1/me/player/play?device_id=d1",
                "PUT /v1/me/player/pause?device_id=d1",
                "PUT /v1/me/player/seek?position_ms=60000&device_id=d1",
                "PUT /v1/me/player/volume?volume_percent=35&device_id=d1",
                "PUT /v1/me/player/shuffle?state=false&device_id=d%201",
                "PUT /v1/me/player/repeat?state=off&device_id=d1",
            ),
            server.lines,
        )
        assertEquals(
            Json.parseToJsonElement("""{"uris":["spotify:track:a","spotify:track:b"],"position_ms":1500}"""),
            Json.parseToJsonElement(server.requests[0].body),
        )
        assertEquals(listOf("{}", "", "", "", "", ""), server.requests.drop(1).map { it.body })
        server.requests.forEach {
            assertEquals("application/json", it.headers["Content-type"])
            assertEquals(it.body.toByteArray().size.toString(), it.headers["Content-length"])
        }
    }

    @Test
    fun `401 odswieza token i ponawia raz`() = runBlocking {
        respond = {
            if (it.authorization == "Bearer token-0") Response(401, error(401, "The access token expired"))
            else Response(204)
        }
        api.play("d1", listOf("spotify:track:a"), 0)
        assertEquals(listOf("Bearer token-0", "Bearer token-1"), server.requests.map { it.authorization })
        assertEquals(server.requests[0].body, server.requests[1].body)
        assertEquals(1, refreshes.get())
        assertEquals(Tokens("token-1", "refresh", store.tokens!!.expiresAtMs), store.tokens)
    }

    @Test
    fun `401 dwa razy wymaga logowania`() = runBlocking {
        respond = { Response(401, error(401, "Invalid access token")) }
        assertFails<SpotifyException.LoginRequired> { api.devices() }
        assertEquals(2, server.requests.size)
        assertEquals(1, refreshes.get())
    }

    @Test
    fun `rownolegle 401 daja jedno odswiezenie`() = runBlocking {
        respond = {
            if (it.authorization == "Bearer token-0") Response(401, error(401, "The access token expired"))
            else Response(200, """{"devices":[]}""")
        }
        List(10) { async(Dispatchers.Default) { api.devices() } }.awaitAll()
        assertEquals(1, refreshes.get())
    }

    @Test
    fun `brak Premium i inne 403`() = runBlocking {
        respond = { Response(403, error(403, "Player command failed: Premium required", "PREMIUM_REQUIRED")) }
        assertFails<SpotifyException.PremiumRequired> { api.pause("d1") }

        respond = { Response(403, error(403, "Player command failed: Restriction violated", "UNKNOWN")) }
        val restricted = assertFails<SpotifyException.Http> { api.pause("d1") }
        assertEquals("Spotify: HTTP 403 Player command failed: Restriction violated", restricted.message)
        assertEquals("UNKNOWN", restricted.reason)

        respond = { Response(403, error(403, "Insufficient client scope")) }
        val withoutReason = assertFails<SpotifyException.Http> { api.pause("d1") }
        assertEquals(403, withoutReason.status)
        assertNull(withoutReason.reason)
    }

    @Test
    fun `urzadzenie niedostepne`() = runBlocking {
        listOf(
            Response(404, error(404, "Player command failed: No active device found", "NO_ACTIVE_DEVICE")),
            Response(404, error(404, "Device not found")),
            Response(403, error(403, "Player command failed", "DEVICE_NOT_CONTROLLABLE")),
        ).forEach { response ->
            respond = { response }
            assertFails<SpotifyException.DeviceUnavailable> { api.resume("d1") }
        }
    }

    @Test
    fun `chwilowy limit i limit konta bez ponawiania`() = runBlocking {
        respond = { Response(429, error(429, "Too many requests"), mapOf("Retry-After" to "12")) }
        assertEquals(12, assertFails<SpotifyException.RateLimited> { api.state() }.retryAfterSeconds)

        respond = { Response(429, error(429, "Too many requests", "QUOTA_EXCEEDED"), mapOf("Retry-After" to "86400")) }
        assertEquals(86_400, assertFails<SpotifyException.QuotaExceeded> { api.state() }.retryAfterSeconds)

        respond = { Response(429) }
        assertEquals(1, assertFails<SpotifyException.RateLimited> { api.state() }.retryAfterSeconds)
        assertEquals(3, server.requests.size)
    }

    @Test
    fun `5xx ponawiane tylko dla GET`() = runBlocking {
        respond = { if (server.requests.size < 3) Response(502, "<html>") else Response(200, """{"devices":[]}""") }
        assertEquals(emptyList<Device>(), api.devices())
        assertEquals(3, server.requests.size)

        respond = { Response(503) }
        assertEquals(503, assertFails<SpotifyException.Http> { api.devices() }.status)
        assertEquals(6, server.requests.size)

        assertEquals(503, assertFails<SpotifyException.Http> { api.pause("d1") }.status)
        assertEquals(7, server.requests.size)
    }

    @Test
    fun `utrata sieci`() = runBlocking {
        assertFails<SpotifyException.NoNetwork> { api(url = closedPortUrl()).state() }

        val release = CountDownLatch(1)
        respond = {
            release.await()
            Response(204)
        }
        assertFails<SpotifyException.NoNetwork> { api(timeoutMs = 200).state() }
        release.countDown()
    }

    @Test
    fun `nieoczekiwana tresc to SpotifyException`() = runBlocking {
        for (body in listOf("<html>portal</html>", "[]", "{}", """{"devices":[{"id":"d1"}]}""", """{"devices":[1]}""")) {
            respond = { Response(200, body) }
            assertEquals(body, 200, assertFails<SpotifyException.Http> { api.devices() }.status)
        }
    }

    @Test
    fun `anulowanie przerywa trwajace zapytanie`() = runBlocking {
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        respond = {
            received.countDown()
            release.await()
            Response(204)
        }
        val job = launch(Dispatchers.Default) { api.state() }
        received.await()
        withTimeout(2_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
        assertEquals("zapytanie nie może zostać powtórzone", 1, server.requests.size)
        release.countDown()
    }
}
