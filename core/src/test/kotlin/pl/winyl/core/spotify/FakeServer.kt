package pl.winyl.core.spotify

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.Executors
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

class Request(val method: String, val target: String, val headers: Map<String, String>, val body: String) {
    val line get() = "$method $target"
    val authorization get() = headers["Authorization"]
    val form get() = body.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
}

class Response(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

class FakeServer(private val handler: (Request) -> Response) : AutoCloseable {
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    val lines get() = requests.map { it.line }
    val url get() = "http://127.0.0.1:${server.address.port}"

    private val executor = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = this@FakeServer.executor
        createContext("/") { exchange ->
            val request = Request(
                exchange.requestMethod,
                exchange.requestURI.toASCIIString(),
                exchange.requestHeaders.mapValues { it.value.joinToString() },
                exchange.requestBody.readBytes().decodeToString(),
            )
            requests += request
            val response = handler(request)
            response.headers.forEach(exchange.responseHeaders::set)
            val bytes = response.body.toByteArray()
            exchange.sendResponseHeaders(response.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }
}

class MemoryStore(@Volatile var tokens: Tokens? = null) : TokenStore {
    override fun load() = tokens
    override fun save(tokens: Tokens) {
        this.tokens = tokens
    }

    override fun clear() {
        tokens = null
    }
}

fun closedPortUrl(): String = "http://127.0.0.1:" + ServerSocket(0).use { it.localPort }

inline fun <reified T : Throwable> assertFails(block: () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        assertTrue("oczekiwano ${T::class.java.name}, jest $e", e is T)
        return e as T
    }
    fail("oczekiwano ${T::class.java.name}")
    throw AssertionError()
}
