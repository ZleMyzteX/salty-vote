package er.codes.saltyvote.location.controller

import er.codes.saltyvote.auth.model.UserEntity
import er.codes.saltyvote.location.TravelProperties
import er.codes.saltyvote.location.geocoding.Geocoder
import er.codes.saltyvote.location.geocoding.GeocodingUnavailableException
import er.codes.saltyvote.location.model.GeocodeResultDto
import er.codes.saltyvote.location.model.MapOptionDto
import er.codes.saltyvote.location.model.OptionLocationDto
import er.codes.saltyvote.location.model.SetLocationDto
import er.codes.saltyvote.location.model.TravelOriginDto
import er.codes.saltyvote.location.service.LocationService
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/api/v1")
class LocationController(
    private val locationService: LocationService,
    private val geocoder: Geocoder,
    private val properties: TravelProperties,
) {
    @GetMapping("/votes/{voteId}/options/{optionId}/location")
    fun getOptionLocation(
        @PathVariable voteId: Long,
        @PathVariable optionId: Long,
    ): ResponseEntity<OptionLocationDto> = ResponseEntity.ok(locationService.getLocation(voteId, optionId))

    @PutMapping("/votes/{voteId}/options/{optionId}/location")
    fun setOptionLocation(
        @PathVariable voteId: Long,
        @PathVariable optionId: Long,
        @RequestBody request: SetLocationDto,
        @AuthenticationPrincipal user: UserEntity,
    ): ResponseEntity<OptionLocationDto> =
        ResponseEntity.ok(locationService.setLocation(voteId, optionId, request, user.id))

    @DeleteMapping("/votes/{voteId}/options/{optionId}/location")
    fun deleteOptionLocation(
        @PathVariable voteId: Long,
        @PathVariable optionId: Long,
        @AuthenticationPrincipal user: UserEntity,
    ): ResponseEntity<Unit> {
        locationService.deleteLocation(voteId, optionId, user.id)
        return ResponseEntity.noContent().build()
    }

    /**
     * Place search for the location editor. Proxied so that one place enforces Nominatim's usage policy.
     */
    @GetMapping("/geocode")
    fun geocode(
        @RequestParam q: String,
    ): ResponseEntity<List<GeocodeResultDto>> {
        val query = q.trim()
        if (query.length !in 2..200) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Search must be between 2 and 200 characters")
        }
        val results =
            try {
                geocoder.search(query)
            } catch (e: GeocodingUnavailableException) {
                throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Search temporarily unavailable")
            }
        return ResponseEntity.ok(
            results.map { GeocodeResultDto(it.displayName, it.latitude, it.longitude, it.city, it.countryCode) },
        )
    }

    @GetMapping("/travel/origin")
    fun getTravelOrigin(): ResponseEntity<TravelOriginDto> =
        ResponseEntity.ok(
            properties.origin.let { TravelOriginDto(it.name, it.latitude, it.longitude) },
        )

    @GetMapping("/map/options")
    fun getMapOptions(): ResponseEntity<List<MapOptionDto>> = ResponseEntity.ok(locationService.getMapOptions())
}
