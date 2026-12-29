package er.codes.saltyvote.availability

import java.time.LocalDate

/**
 * Checker for a fictional website with links like https://stub.invalid/listing/1?from=2027-07-03&to=2027-07-10.
 * No scraper handles its host either, so options with such links never cause a request.
 */
class StubAvailabilityChecker(
    override val site: String = "stub",
    override val showUnreachable: Boolean = false,
    private val host: String = "$site.invalid",
) : AvailabilityChecker {
    override fun targetOf(
        link: String,
        today: LocalDate,
    ): String? {
        if (!link.startsWith("https://$host/")) return null
        val from = Regex("""from=([\d-]+)""").find(link)?.groupValues?.get(1)
        if (from != null && LocalDate.parse(from) < today) return null
        return link.substringBefore("&tracking=")
    }

    override fun hasDates(target: String) = "from=" in target

    override fun check(target: String): CheckResult = CheckResult.Checked(AvailabilityStatus.FREE)
}
