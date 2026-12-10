package er.codes.saltyvote.location

import er.codes.saltyvote.location.geo.GeoPoint
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component

/**
 * Where travel estimates start from and which public services compute them.
 * The base URLs exist so the server can move to a self-hosted OSRM or another Nominatim without a code change.
 */
@Component
@ConfigurationProperties(prefix = "travel")
class TravelProperties {
    var origin = Origin()
    var geocoding = Geocoding()
    var routing = Routing()
    var http = Http()

    class Origin {
        var name: String = "Vienna"
        var latitude: Double = 48.2082
        var longitude: Double = 16.3738

        fun point() = GeoPoint(latitude, longitude)
    }

    class Geocoding {
        var baseUrl: String = "https://nominatim.openstreetmap.org"
    }

    class Routing {
        var provider: String = "osrm"
        var baseUrl: String = "https://router.project-osrm.org"
    }

    class Http {
        // Nominatim's usage policy requires an identifying agent, never a browser string
        var userAgent: String = "salty-vote/0.0.1 (+https://vote.saltybots.com)"
    }
}
