package er.codes.saltyvote.scrape.scrapers

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Local stand-in for a listing website. Paths without an answer get a 500, so an unexpected request cannot pass for a result.
 */
class ListingTestServer : AutoCloseable {
    data class Request(
        val uri: URI,
        val headers: Map<String, String>,
    )

    val requests = CopyOnWriteArrayList<Request>()
    private val answers = mutableMapOf<String, (HttpExchange) -> Unit>()
    private val executor = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)

    val port: Int get() = server.address.port

    init {
        server.executor = executor
        server.createContext("/") { exchange ->
            requests +=
                Request(
                    exchange.requestURI,
                    exchange.requestHeaders.entries.associate {
                        it.key.lowercase() to
                            it.value.first()
                    },
                )
            exchange.use { (answers[exchange.requestURI.path] ?: { respond(it, 500, "") })(it) }
        }
        server.start()
    }

    fun client(timeout: Duration = Duration.ofSeconds(5)) = ListingPageClient(URI("http://127.0.0.1:$port"), timeout)

    fun on(
        path: String,
        status: Int = 200,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
    ) = onExchange(path) { exchange ->
        headers.forEach(exchange.responseHeaders::add)
        respond(exchange, status, body)
    }

    fun onExchange(
        path: String,
        answer: (HttpExchange) -> Unit,
    ) {
        answers[path] = answer
    }

    /** The answer arrives long after the timeout of the client */
    fun hang(path: String) = onExchange(path) { runCatching { Thread.sleep(10_000) } }

    /** Status and headers arrive, but never the announced body */
    fun stallBody(
        path: String,
        status: Int,
    ) = onExchange(path) {
        it.sendResponseHeaders(status, 100)
        it.responseBody.flush()
        runCatching { Thread.sleep(10_000) }
    }

    private fun respond(
        exchange: HttpExchange,
        status: Int,
        body: String,
    ) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.putIfAbsent("Content-Type", listOf("text/html; charset=utf-8"))
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        const val LISTING_PAGE =
            """<html><head><title>Villa</title><script type="application/ld+json">
            {"@type":"VacationRental","name":"Villa Floris","image":["https://img.invalid/1.jpeg"]}
            </script></head></html>"""
    }
}
