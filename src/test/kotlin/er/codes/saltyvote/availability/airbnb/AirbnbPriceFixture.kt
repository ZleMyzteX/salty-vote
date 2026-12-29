package er.codes.saltyvote.availability.airbnb

import com.fasterxml.jackson.databind.ObjectMapper

/** Airbnb's answers to the price query, reduced to the fields that were observed to matter */
object AirbnbPriceFixture {
    const val PERMISSION_DENIED =
        """{"data":{"node":null},"errors":[{"extensions":{"errorType":"PERMISSION_DENIED"}}]}"""
    const val OUTDATED = """{"error_code":400,"error_type":"persisted_query_not_found"}"""

    /**
     * A stay that can be booked
     *
     * @param totals of the highlighted lines, normally one
     * @param lines description and amount of the lines above the total
     */
    fun bookable(
        totals: List<String?>,
        headline: String?,
        lines: Map<String, String> = emptyMap(),
        isAvailable: Any? = true,
    ): String {
        val items =
            lines.map { (description, price) ->
                mapOf(
                    "__typename" to "DefaultExplanationLineItem",
                    "description" to description,
                    "priceString" to price,
                )
            }
        val highlighted = totals.map { mapOf("__typename" to "HighlightExplanationLineItem", "priceString" to it) }
        val details = listOf(items, highlighted).map { mapOf("items" to it) }
        return json(
            mapOf(
                "availability" to mapOf("isAvailable" to isAvailable, "unavailabilityReason" to null),
                "productItemDetail" to mapOf("explanationData" to mapOf("priceDetails" to details)),
                "structuredDisplayPrice" to mapOf("primaryLine" to mapOf("price" to headline)),
            ),
        )
    }

    fun notBookable(
        reason: String,
        message: String?,
    ): String =
        json(
            mapOf(
                "availability" to
                    mapOf(
                        "isAvailable" to false,
                        "unavailabilityReason" to reason,
                        "unavailabilityMessage" to message,
                    ),
                "productItemDetail" to null,
                "structuredDisplayPrice" to null,
            ),
        )

    private fun json(bookIt: Any): String =
        ObjectMapper().writeValueAsString(
            mapOf("data" to mapOf("node" to mapOf("pdpPresentation" to mapOf("bookIt" to bookIt)))),
        )
}
