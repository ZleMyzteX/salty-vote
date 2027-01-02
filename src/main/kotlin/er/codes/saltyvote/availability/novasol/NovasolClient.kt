package er.codes.saltyvote.availability.novasol

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.scrape.scrapers.ListingPage
import er.codes.saltyvote.scrape.scrapers.ListingPageClient
import er.codes.saltyvote.scrape.scrapers.NovasolUrl
import er.codes.saltyvote.scrape.scrapers.StayGuests
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

/** Outcome of [NovasolClient.saleability] */
sealed interface NovasolSaleability {
    /**
     * The stay can be booked
     *
     * @param price in EUR for the whole stay, null if the answer has none that can be used
     */
    data class Saleable(
        val price: BigDecimal?,
    ) : NovasolSaleability

    /** The stay cannot be booked. The answer does not tell why. */
    data object NotSaleable : NovasolSaleability

    /** Novasol knows no house with this code */
    data object UnknownHouse : NovasolSaleability

    /** Any other answer, including blocks */
    data class Failed(
        val page: ListingPage,
    ) : NovasolSaleability
}

/** Outcome of [NovasolClient.calendar] */
sealed interface NovasolCalendar {
    /** The possible arrival days and how many nights are free from each */
    data class Starts(
        val freeNights: Map<LocalDate, Int>,
    ) : NovasolCalendar

    /** Any other answer, including blocks */
    data class Failed(
        val page: ListingPage,
    ) : NovasolCalendar
}

/**
 * Sends the two queries that Novasol's own listing page sends. They are undocumented and can change at any time.
 *
 * Always asks for the international sales market, whose prices are in EUR.
 */
@Component
class NovasolClient(
    private val pageClient: ListingPageClient,
) {
    private val log = KotlinLogging.logger { }
    private val objectMapper = ObjectMapper()

    /** @throws IOException if there is no complete answer */
    fun saleability(
        code: String,
        checkIn: LocalDate,
        nights: Int,
        guests: StayGuests,
    ): NovasolSaleability {
        val page =
            fetch(
                "saleability?propertyCode=$code&date=$checkIn&lengthOfStay=$nights&salesMarket=$SALES_MARKET" +
                    "&adults=${guests.adults}&children=${guests.children}&pets=${guests.pets}",
            )
        if (!NovasolUrl.matches(page.url)) return NovasolSaleability.Failed(page)

        return when (page.status) {
            200 -> {
                val data = json(page).path("data")
                val saleable = data.path("isSaleable")
                when {
                    !saleable.isBoolean -> NovasolSaleability.Failed(page)
                    saleable.booleanValue() -> NovasolSaleability.Saleable(price(data, code))
                    // Its price does not mean that the stay can be had for it
                    else -> NovasolSaleability.NotSaleable
                }
            }

            400 -> {
                NovasolSaleability.NotSaleable
            }

            // A 404 without the API's own error means that the query has moved, not that the house is gone
            404 -> {
                if (json(page).path("error").isArray) {
                    NovasolSaleability.UnknownHouse
                } else {
                    NovasolSaleability.Failed(page)
                }
            }

            else -> {
                NovasolSaleability.Failed(page)
            }
        }
    }

    /** @throws IOException if there is no complete answer */
    fun calendar(
        code: String,
        adults: Int,
    ): NovasolCalendar {
        val page =
            fetch(
                "search/calendar/start-date?propertyCode=$code&adults=$adults&salesMarket=$SALES_MARKET&brand=novasol",
            )
        if (!NovasolUrl.matches(page.url) || page.status != 200) return NovasolCalendar.Failed(page)

        val json = json(page)
        if (!json.isObject) return NovasolCalendar.Failed(page)
        val starts =
            json.properties().associate { (key, value) ->
                // An entry that cannot be read could be the one that says the stay is free
                val date = runCatching { LocalDate.parse(key) }.getOrNull()
                val nights = value.path("maxLengthOfStay").takeIf { it.isInt && it.intValue() >= 0 }?.intValue()
                if (date == null || nights == null) return NovasolCalendar.Failed(page)
                date to nights
            }
        return NovasolCalendar.Starts(starts)
    }

    private fun fetch(query: String) =
        pageClient.fetch("https://www.novasol.com/api/pdp/$query", mapOf("Accept" to "application/json"))

    // An answer that is not JSON has no fields
    private fun json(page: ListingPage): JsonNode =
        runCatching { objectMapper.readTree(page.body) }.getOrNull() ?: objectMapper.missingNode()

    private fun price(
        data: JsonNode,
        code: String,
    ): BigDecimal? {
        val currency = data.path("currency").asText()
        val price = data.path("price").takeIf { it.isNumber }?.decimalValue()
        if (currency != "EUR" || price == null || price.signum() <= 0) {
            log.warn { "No usable price for Novasol house $code: ${data.path("price")} in '$currency'" }
            return null
        }
        return price
    }

    private companion object {
        const val SALES_MARKET = "999"
    }
}
