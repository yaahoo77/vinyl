package pl.winyl.core.spotify

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import pl.winyl.core.SpotifyException

internal const val DEFAULT_TIMEOUT_MS = 10_000

internal class HttpResponse(val status: Int, private val body: String, retryAfter: String?) {
    val isSuccess get() = status in 200..299
    val isEmpty get() = body.isBlank()

    /** Dokumentacja obiecuje ten nagłówek przy 429; bez niego zaleca odczekać sekundę. */
    val retryAfterSeconds = retryAfter?.trim()?.toLongOrNull() ?: 1L

    /** W Web API obiekt {status, message, reason}, w odpowiedzi serwera logowania sam kod, np. "invalid_grant". */
    val error: JsonElement? get() = runCatching { Json.parseToJsonElement(body).jsonObject["error"] }.getOrNull()

    fun <T> parse(transform: (JsonObject) -> T): T = try {
        transform(Json.parseToJsonElement(body).jsonObject)
    } catch (_: IllegalArgumentException) {
        // Bez przyczyny, bo komunikat parsera cytuje treść odpowiedzi, a w niej mogą być tokeny.
        throw SpotifyException.Http(status, "nieoczekiwana treść odpowiedzi")
    }
}

internal suspend fun httpRequest(
    method: String,
    url: String,
    timeoutMs: Int,
    accessToken: String? = null,
    contentType: String? = null,
    body: String? = null,
): HttpResponse = withContext(Dispatchers.IO) {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = timeoutMs
    connection.readTimeout = timeoutMs
    connection.instanceFollowRedirects = false
    connection.setRequestProperty("Accept", "application/json")
    accessToken?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
    contentType?.let { connection.setRequestProperty("Content-Type", it) }
    val bytes = body?.toByteArray()
    if (bytes != null) {
        connection.doOutput = true
        // Po zerwanym połączeniu HttpURLConnection sam wysyła żądanie drugi raz, chyba że treść jest
        // strumieniowana. Powtórzone odświeżenie po rotacji skończyłoby się invalid_grant.
        if (method == "POST") connection.setFixedLengthStreamingMode(bytes.size)
    }
    suspendCancellableCoroutine { continuation ->
        // Blokującego odczytu nie da się przerwać inaczej. Osobny wątek, bo anulować może
        // wątek główny Androida, na którym nie wolno dotykać sieci.
        continuation.invokeOnCancellation { Dispatchers.IO.asExecutor().execute(connection::disconnect) }
        continuation.resumeWith(runCatching { connection.exchange(bytes) { continuation.isActive } })
    }
}

private fun HttpURLConnection.exchange(body: ByteArray?, isActive: () -> Boolean): HttpResponse = try {
    connect()
    // disconnect() nie przerywa trwającego łączenia, a anulowane polecenie nie może już wyjść.
    if (!isActive()) throw CancellationException()
    if (body != null) outputStream.use { it.write(body) }
    val status = responseCode
    val stream = if (status >= 400) errorStream else inputStream
    HttpResponse(
        status = status,
        body = stream?.use { it.readBytes().decodeToString() }.orEmpty(),
        retryAfter = getHeaderField("Retry-After"),
    )
} catch (e: IOException) {
    disconnect()
    throw SpotifyException.NoNetwork(e)
}

internal fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

internal fun formEncode(vararg params: Pair<String, String>): String =
    params.joinToString("&") { (name, value) -> "$name=${urlEncode(value)}" }

internal fun JsonObject.stringOrNull(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.string(name: String): String = requireNotNull(stringOrNull(name)) { "Brak pola $name" }

internal fun JsonObject.long(name: String): Long = string(name).toLong()

internal fun JsonObject.flag(name: String): Boolean = stringOrNull(name) == "true"

internal fun JsonObject.objectOrNull(name: String): JsonObject? = this[name] as? JsonObject

internal fun JsonObject.objects(name: String): List<JsonObject> =
    requireNotNull(this[name] as? JsonArray) { "Brak listy $name" }.map { it.jsonObject }
