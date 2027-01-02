package er.codes.saltyvote.scrape.scrapers

import java.time.LocalDate

/** Shortened answers of www.novasol.com, as seen on 2027-01-02 */
object NovasolFixtures {
    const val HOUSE_PAGE =
        """<html><head><title>Holiday home Labin</title><meta property="og:type" content="website">
        <script type="application/ld+json">
        {"@context":"https://schema.org","@type":"VacationRental","name":"Holiday home Labin",
         "image":["https://img.invalid/cli137.jpg","https://img.invalid/cli137-2.jpg"],
         "latitude":"45.0812","longitude":"14.1254",
         "aggregateRating":{"@type":"AggregateRating","ratingValue":4.6,"reviewCount":12}}
        </script></head><body><h1>Holiday home Labin</h1></body></html>"""

    const val MISSING_PAGE =
        """<html><head><title>Page not found</title><meta property="og:type" content="website"></head>
        <body><h1>We cannot find this page</h1><img src="https://img.invalid/404.jpg"></body></html>"""

    fun saleability(
        isSaleable: Boolean,
        price: String? = "6034",
        currency: String = "EUR",
    ) = """{"data":{"accommodationCode":"CLI137","currency":"$currency","isSaleable":$isSaleable,
        "arrivalDate":"2027-07-03","lengthOfStay":7,
        "units":[{"unitId":"CLI137-1","unitCode":"CLI137-1","numberOfPetsAllowed":0}]
        ${price?.let { ""","price":$it,"baseRentalPrice":$it""" }.orEmpty()}}}"""

    const val UNKNOWN_CODE = """{"error":[{"message":"accommodationCode not found for id ZZZ999"}]}"""

    /** Arrival days and how many nights are free from each */
    fun calendar(starts: Map<LocalDate, Int>) =
        starts.entries.joinToString(",", "{", "}") { (date, nights) -> """"$date":{"maxLengthOfStay":$nights}""" }

    /**
     * Free until 10 March, taken until 15 March, free afterwards. The arrivals are a few days apart, as in weeks
     * that are only sold from Saturday to Saturday.
     */
    val aroundBooking =
        mapOf(
            LocalDate.parse("2027-03-01") to 9,
            LocalDate.parse("2027-03-05") to 5,
            LocalDate.parse("2027-03-15") to 28,
            LocalDate.parse("2027-07-03") to 28,
        )
}
