package er.codes.saltyvote.availability.airbnb

import com.fasterxml.jackson.databind.JsonNode
import er.codes.saltyvote.availability.AvailabilityProperties
import er.codes.saltyvote.scrape.scrapers.ListingPage
import er.codes.saltyvote.scrape.scrapers.ListingPageClient
import er.codes.saltyvote.scrape.scrapers.StayDates
import er.codes.saltyvote.scrape.scrapers.StayGuests
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.IOException
import java.math.BigDecimal

/** Outcome of [AirbnbPriceClient.fetch] */
sealed interface AirbnbPriceResult {
    /**
     * The stay can be booked
     *
     * @param total in EUR including taxes and fees, null if it could not be read
     */
    data class Bookable(
        val total: BigDecimal?,
    ) : AirbnbPriceResult

    /** The stay cannot be booked. The answer does not reliably tell why. */
    data object NotBookable : AirbnbPriceResult

    /** Airbnb does not answer for this listing, for example because it does not exist */
    data object PermissionDenied : AirbnbPriceResult

    /** No price query is possible: it is switched off, or its operation id is no longer valid */
    data object Off : AirbnbPriceResult

    /** Any other answer, including blocks */
    data class Failed(
        val page: ListingPage,
    ) : AirbnbPriceResult
}

/**
 * Asks whether a stay can be booked and what it costs, with the query that fills the booking box of Airbnb's own
 * listing page. It is undocumented and can change at any time.
 */
@Component
class AirbnbPriceClient(
    pageClient: ListingPageClient,
    private val properties: AvailabilityProperties,
) {
    private val log = KotlinLogging.logger { }
    private val query =
        AirbnbPersistedQuery(pageClient, "StaysPdpBookItQuery") {
            log.error {
                "Airbnb no longer knows the price query. There are no prices until " +
                    "availability.airbnb.price-operation-id is updated and the application restarted"
            }
        }

    /**
     * @param guests null if unknown, the price is then for one adult
     * @throws IOException if there is no complete answer
     */
    fun fetch(
        roomId: String,
        dates: StayDates,
        guests: StayGuests?,
    ): AirbnbPriceResult {
        val airbnb = properties.airbnb
        if (airbnb.priceOperationId.isBlank()) return AirbnbPriceResult.Off

        val variables = variables(roomId, dates, guests ?: StayGuests(adults = 1))
        return when (val result = query.send(airbnb.priceOperationId, airbnb.apiKey, variables)) {
            is AirbnbQueryResult.Answer -> {
                val bookIt = result.json.at("/data/node/pdpPresentation/bookIt")
                val available = bookIt.at("/availability/isAvailable")
                when {
                    !available.isBoolean -> AirbnbPriceResult.Failed(result.page)
                    available.booleanValue() -> AirbnbPriceResult.Bookable(total(bookIt, roomId))
                    else -> AirbnbPriceResult.NotBookable
                }
            }

            AirbnbQueryResult.PermissionDenied -> AirbnbPriceResult.PermissionDenied

            AirbnbQueryResult.OutdatedOperation -> AirbnbPriceResult.Off

            is AirbnbQueryResult.Failed -> AirbnbPriceResult.Failed(result.page)
        }
    }

    /**
     * The exact total, or else the headline, which is the same amount in whole euros.
     *
     * The headline also counts if there is an exact total that cannot be read, or several different ones. It is not
     * derived from them: Airbnb states it separately, and it has to pass the same strict parser.
     */
    private fun total(
        bookIt: JsonNode,
        roomId: String,
    ): BigDecimal? {
        val exact =
            bookIt
                .at("/productItemDetail/explanationData/priceDetails")
                .flatMap { it.path("items") }
                .filter { it.path("__typename").asText() == "HighlightExplanationLineItem" }
                .map { it.path("priceString").asText() }
                .distinct()
        val headline = bookIt.at("/structuredDisplayPrice/primaryLine/price").asText()

        val total = exact.singleOrNull()?.let(::parseEuros) ?: parseEuros(headline)
        if (total == null) {
            log.warn { "No readable price for Airbnb room $roomId: exact totals $exact, headline '$headline'" }
        }
        return total
    }

    private fun variables(
        roomId: String,
        dates: StayDates,
        guests: StayGuests,
    ): Map<String, Any?> =
        mapOf(
            "id" to AirbnbPersistedQuery.listingId(roomId),
            "dateRange" to mapOf("startDate" to dates.checkIn.toString(), "endDate" to dates.checkOut.toString()),
            "guestCounts" to
                mapOf(
                    "numberOfAdults" to guests.adults,
                    "numberOfChildren" to guests.children,
                    // Not verified, named like the two above
                    "numberOfInfants" to guests.infants,
                    "numberOfPets" to guests.pets,
                ).filterValues { it > 0 },
            // The part of the page that contains availability and price
            "includePdpMigrationBookItSidebarFragment" to true,
            "includePdpMigrationBookItCalendarSheetFragment" to false,
            "includePdpMigrationBookItFloatingFooterFragment" to false,
            "includePdpMigrationBookItNavFragment" to false,
            "includeGalleryBookItCtaFragment" to false,
            "includeGalleryBookItCalendarSheetFragment" to false,
            "includeOverviewMerchandisingTipsFragment" to false,
            "includeStaysPdpPriceHeatmapFragment" to false,
            "logEntityPricingViewEvent" to false,
            "p3ImpressionId" to "",
            "targetPromotion" to null,
            "priceHeatmapDateRange" to null,
            "selectedCancellationPolicyId" to null,
            "causeId" to null,
            "selectedGuestOptionId" to null,
            "selectedBookableOptionId" to null,
            "federatedSearchId" to null,
            "interactionType" to null,
        )

    private companion object {
        // Up to 999,999.99, which also fits into the database. Anything unusual is no price rather than a wrong one
        val EUROS = Regex("""€([1-9]\d{0,2}(?:,\d{3})?(?:\.\d{2})?)""")

        fun parseEuros(text: String): BigDecimal? =
            EUROS.matchEntire(text)?.let { BigDecimal(it.groupValues[1].replace(",", "")) }
    }
}
