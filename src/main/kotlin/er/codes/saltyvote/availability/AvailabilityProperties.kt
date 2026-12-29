package er.codes.saltyvote.availability

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component

/**
 * Settings of the availability check. Switched off, globally or per site, means no requests and no dots.
 */
@Component
@ConfigurationProperties(prefix = "availability")
class AvailabilityProperties {
    var enabled: Boolean = true

    /** Values of [AvailabilityChecker.site] */
    var disabledSites: Set<String> = emptySet()
    var airbnb = Airbnb()

    /**
     * Airbnb's calendar and price queries are undocumented. All values can change there at any time, so they can be
     * replaced without a code change.
     */
    class Airbnb {
        var calendarOperationId: String = "5243dc1d86e9862e69b2dde8ca0dbe7ae8e19134baa8d9272064cb5e183d93bd"

        /** Empty switches off only the price check */
        var priceOperationId: String = "dd6194802b0b46e031bb011b401ca00809ba59c87d378c63cea551c93f72adc3"

        // The public key of the website, contained in every page
        var apiKey: String = "d306zoyjsyarp7ifhu67rjxn52tv0t20"
    }
}
