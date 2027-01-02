package er.codes.saltyvote.scrape.scrapers

import java.net.URI
import java.net.URLDecoder

// Shared reading of listing links and their query parameters

private val GUEST_COUNT = Regex("""\d{1,2}""")

// Far above any group that shares one listing here. More is a typo
private const val MAX_GUEST_COUNT = 50

/** The link as a URI, or null if it is no web link to a host that [host] matches */
internal fun parseLink(
    url: String,
    host: Regex,
): URI? =
    runCatching { URI(url.trim()) }
        .getOrNull()
        ?.takeIf { it.scheme?.lowercase() in setOf("http", "https") }
        ?.takeIf { uri -> uri.host?.lowercase()?.let(host::matches) == true }

/** The first value of the parameter, null if the query does not contain it */
internal fun queryParameter(
    rawQuery: String,
    name: String,
): String? =
    rawQuery
        .split('&')
        .firstOrNull { it.substringBefore('=') == name }
        ?.let { URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8) }

/** 0 if the parameter is missing, invalid or absurd */
internal fun guestCount(
    rawQuery: String,
    name: String,
): Int =
    queryParameter(rawQuery, name)
        ?.takeIf(GUEST_COUNT::matches)
        ?.toInt()
        ?.takeIf { it <= MAX_GUEST_COUNT }
        ?: 0
