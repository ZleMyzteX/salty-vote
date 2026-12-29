package er.codes.saltyvote.availability

import org.springframework.stereotype.Service

/**
 * Checks a listing as soon as someone enters its link, outside the irregular schedule of [AvailabilityCheckService].
 */
@Service
class ListingCheckService {
    /**
     * Never throws because of the link or the website: every outcome is a regular answer.
     *
     * A placeholder for now, which sends no requests, so that the UI can already be built against the endpoint.
     */
    fun check(link: String): ListingCheckDto = ListingCheckDto(ListingCheckOutcome.NOT_NOW)
}
