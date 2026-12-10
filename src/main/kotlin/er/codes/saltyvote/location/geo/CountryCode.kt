package er.codes.saltyvote.location.geo

object CountryCode {
    private val ALPHA_2 = Regex("[A-Za-z]{2}")

    /**
     * The ISO 3166-1 alpha-2 code in upper case, null if [value] is not one.
     */
    fun normalize(value: String?): String? = value?.trim()?.takeIf(ALPHA_2::matches)?.uppercase()
}
