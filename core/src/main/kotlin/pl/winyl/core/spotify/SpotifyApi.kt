package pl.winyl.core.spotify

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pl.winyl.core.Album
import pl.winyl.core.AlbumSummary
import pl.winyl.core.Device
import pl.winyl.core.PlaybackState
import pl.winyl.core.SpotifyCatalog
import pl.winyl.core.SpotifyException
import pl.winyl.core.SpotifyPlayer
import pl.winyl.core.Track

class SpotifyApi(
    private val auth: SpotifyAuth,
    private val apiUrl: String = "https://api.spotify.com",
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : SpotifyCatalog, SpotifyPlayer {

    override suspend fun searchAlbums(query: String): List<AlbumSummary> {
        val text = query.trim().take(MAX_QUERY_LENGTH)
        if (text.isEmpty()) return emptyList()
        return call("GET", "/v1/search?" + formEncode("q" to text, "type" to "album", "limit" to "10")).parse { json ->
            requireNotNull(json.objectOrNull("albums")).objects("items").map(::albumSummary)
        }
    }

    override suspend fun album(id: String): Album {
        val path = "/v1/albums/${urlEncode(id)}"
        val (album, firstPage) = call("GET", path).parse { json ->
            album(json) to trackPage(requireNotNull(json.objectOrNull("tracks")))
        }
        val tracks = firstPage.tracks.toMutableList()
        var hasNext = firstPage.hasNext
        while (hasNext) {
            val page = call("GET", "$path/tracks?limit=$TRACK_PAGE_SIZE&offset=${tracks.size}").parse(::trackPage)
            tracks += page.tracks
            hasNext = page.hasNext && page.tracks.isNotEmpty()
        }
        return album.copy(tracks = tracks.sortedWith(compareBy({ it.disc }, { it.number })).map { it.track })
    }

    override suspend fun devices(): List<Device> =
        call("GET", "$PLAYER_PATH/devices").parse { json -> json.objects("devices").mapNotNull(::device) }

    override suspend fun state(): PlaybackState? {
        val response = call("GET", PLAYER_PATH)
        if (response.isEmpty) return null
        return response.parse { json ->
            PlaybackState(
                device = json.objectOrNull("device")?.let(::device),
                isPlaying = json.flag("is_playing"),
                track = json.objectOrNull("item")?.takeIf { it.stringOrNull("type") == "track" }?.let(::track),
                progressMs = json.stringOrNull("progress_ms")?.toLong() ?: 0,
                isShuffling = json.flag("shuffle_state"),
                isRepeating = (json.stringOrNull("repeat_state") ?: "off") != "off",
            )
        }
    }

    override suspend fun play(deviceId: String, trackUris: List<String>, positionMs: Long) {
        val body = JsonObject(
            mapOf(
                "uris" to JsonArray(trackUris.map(::JsonPrimitive)),
                "position_ms" to JsonPrimitive(positionMs),
            ),
        )
        command("play", "device_id" to deviceId, body = body.toString())
    }

    override suspend fun resume(deviceId: String) = command("play", "device_id" to deviceId, body = "{}")

    override suspend fun pause(deviceId: String) = command("pause", "device_id" to deviceId)

    override suspend fun seek(deviceId: String, positionMs: Long) =
        command("seek", "position_ms" to positionMs.toString(), "device_id" to deviceId)

    override suspend fun setVolume(deviceId: String, percent: Int) =
        command("volume", "volume_percent" to percent.toString(), "device_id" to deviceId)

    override suspend fun disableShuffle(deviceId: String) =
        command("shuffle", "state" to "false", "device_id" to deviceId)

    override suspend fun disableRepeat(deviceId: String) =
        command("repeat", "state" to "off", "device_id" to deviceId)

    private suspend fun command(action: String, vararg params: Pair<String, String>, body: String = "") {
        call("PUT", "$PLAYER_PATH/$action?" + formEncode(*params), body)
    }

    private suspend fun call(method: String, path: String, body: String? = null): HttpResponse {
        val token = auth.accessToken()
        var response = send(method, path, body, token)
        if (response.status == 401) {
            response = send(method, path, body, auth.accessToken(rejected = token))
            if (response.status == 401) throw SpotifyException.LoginRequired()
        }
        if (!response.isSuccess) throw failure(path, response)
        return response
    }

    private suspend fun send(method: String, path: String, body: String?, token: String): HttpResponse {
        suspend fun attempt() = httpRequest(
            method = method,
            url = apiUrl + path,
            timeoutMs = timeoutMs,
            accessToken = token,
            contentType = body?.let { "application/json" },
            body = body,
        )

        var response = attempt()
        if (method == "GET") {
            for (pauseMs in RETRY_PAUSES_MS) {
                if (response.status < 500) break
                delay(pauseMs)
                response = attempt()
            }
        }
        return response
    }

    private fun failure(path: String, response: HttpResponse): SpotifyException {
        val error = response.error as? JsonObject
        val reason = error?.stringOrNull("reason")
        return when {
            response.status == 429 && reason == "QUOTA_EXCEEDED" ->
                SpotifyException.QuotaExceeded(response.retryAfterSeconds)
            response.status == 429 -> SpotifyException.RateLimited(response.retryAfterSeconds)
            reason == "PREMIUM_REQUIRED" -> SpotifyException.PremiumRequired()
            reason == "NO_ACTIVE_DEVICE" || reason == "DEVICE_NOT_CONTROLLABLE" -> SpotifyException.DeviceUnavailable()
            // Nieopisane w dokumentacji. Jedynym zasobem, którego może tu brakować, jest urządzenie.
            response.status == 404 && path.startsWith(PLAYER_PATH) -> SpotifyException.DeviceUnavailable()
            else -> SpotifyException.Http(response.status, error?.stringOrNull("message").orEmpty(), reason)
        }
    }

    private class NumberedTrack(val disc: Long, val number: Long, val track: Track)

    private class TrackPage(val tracks: List<NumberedTrack>, val hasNext: Boolean)

    private companion object {
        const val PLAYER_PATH = "/v1/me/player"
        const val MAX_QUERY_LENGTH = 250
        const val TRACK_PAGE_SIZE = 50
        val RETRY_PAUSES_MS = longArrayOf(300, 1000)

        fun albumSummary(json: JsonObject) = AlbumSummary(
            id = json.string("id"),
            title = json.string("name"),
            artist = artist(json),
            year = year(json),
            coverUrl = coverUrl(json),
            trackCount = json.long("total_tracks").toInt(),
        )

        fun album(json: JsonObject) = Album(
            id = json.string("id"),
            uri = json.string("uri"),
            title = json.string("name"),
            artist = artist(json),
            year = year(json),
            coverUrl = coverUrl(json),
            tracks = emptyList(),
        )

        fun artist(json: JsonObject) = json.objects("artists").joinToString(", ") { it.string("name") }

        fun year(json: JsonObject) = json.stringOrNull("release_date")?.take(4)?.takeIf { it.length == 4 }

        /** Okładki są posortowane od największej. */
        fun coverUrl(json: JsonObject) = json.objects("images").firstOrNull()?.string("url")

        fun trackPage(json: JsonObject) = TrackPage(
            tracks = json.objects("items").map {
                NumberedTrack(it.long("disc_number"), it.long("track_number"), track(it))
            },
            hasNext = json.stringOrNull("next") != null,
        )

        fun track(json: JsonObject) = Track(
            uri = json.string("uri"),
            title = json.string("name"),
            // Utwór niedostępny w tym kraju miewa długość 0, a z długości wyliczane są miejsca na stronie.
            durationMs = json.long("duration_ms").coerceAtLeast(1),
        )

        /** Bez identyfikatora urządzeniem nie da się sterować, więc jest pomijane. */
        fun device(json: JsonObject): Device? = json.stringOrNull("id")?.let { id ->
            Device(
                id = id,
                name = json.string("name"),
                type = json.string("type"),
                isActive = json.flag("is_active"),
                isRestricted = json.flag("is_restricted"),
                volumePercent = json.stringOrNull("volume_percent")?.toInt(),
                supportsVolume = json.flag("supports_volume"),
            )
        }
    }
}
