package er.codes.saltyvote.availability.airbnb

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.scrape.scrapers.ListingPage
import er.codes.saltyvote.scrape.scrapers.ListingPageClient
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/** Outcome of [AirbnbPersistedQuery.send] */
internal sealed interface AirbnbQueryResult {
    /** An answer without errors. Whether it contains the expected fields is up to the caller. */
    data class Answer(
        val json: JsonNode,
        val page: ListingPage,
    ) : AirbnbQueryResult

    /** Airbnb does not answer for this listing, for example because it does not exist */
    data object PermissionDenied : AirbnbQueryResult

    /** The operation id is no longer valid */
    data object OutdatedOperation : AirbnbQueryResult

    /** Any other answer, including blocks */
    data class Failed(
        val page: ListingPage,
    ) : AirbnbQueryResult
}

/**
 * One of the undocumented queries that Airbnb's own listing page sends. Airbnb knows their text by an operation id,
 * which expires at some point.
 *
 * @param operation the name of the query
 * @param reportOutdated called once, when Airbnb no longer knows the operation id
 */
internal class AirbnbPersistedQuery(
    private val pageClient: ListingPageClient,
    private val operation: String,
    private val reportOutdated: () -> Unit,
) {
    private val objectMapper = ObjectMapper()

    // Only a new configuration helps, and that needs a restart
    private val outdated = AtomicBoolean(false)

    /**
     * Sends no request once the operation id has turned out to be outdated.
     *
     * @throws IOException if there is no complete answer
     */
    fun send(
        operationId: String,
        apiKey: String,
        variables: Map<String, Any?>,
    ): AirbnbQueryResult {
        if (outdated.get()) return AirbnbQueryResult.OutdatedOperation

        val page = pageClient.fetch(url(operationId, variables), mapOf("X-Airbnb-API-Key" to apiKey))
        // An answer that is not JSON has no fields
        val json = runCatching { objectMapper.readTree(page.body) }.getOrNull() ?: objectMapper.missingNode()

        if ("persisted_query_not_found" in json.findValuesAsText("error_type")) {
            if (outdated.compareAndSet(false, true)) reportOutdated()
            return AirbnbQueryResult.OutdatedOperation
        }
        if (page.status != 200) return AirbnbQueryResult.Failed(page)

        val errors = json.path("errors")
        return when {
            errors.any { it.path("extensions").path("errorType").asText() == "PERMISSION_DENIED" } -> {
                AirbnbQueryResult.PermissionDenied
            }

            !errors.isEmpty -> AirbnbQueryResult.Failed(page)

            else -> AirbnbQueryResult.Answer(json, page)
        }
    }

    private fun url(
        operationId: String,
        variables: Map<String, Any?>,
    ): String {
        val extensions = mapOf("persistedQuery" to mapOf("version" to 1, "sha256Hash" to operationId))
        return "https://www.airbnb.com/api/v3/$operation/$operationId?operationName=$operation&locale=en&currency=EUR" +
            "&variables=${encode(variables)}&extensions=${encode(extensions)}"
    }

    private fun encode(value: Any): String = URLEncoder.encode(objectMapper.writeValueAsString(value), Charsets.UTF_8)

    companion object {
        /** The id under which the queries know a room */
        fun listingId(roomId: String): String =
            Base64.getEncoder().encodeToString("DemandStayListing:$roomId".toByteArray())
    }
}
