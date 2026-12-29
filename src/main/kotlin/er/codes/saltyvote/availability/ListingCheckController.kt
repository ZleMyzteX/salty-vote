package er.codes.saltyvote.availability

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/listings")
class ListingCheckController(
    private val listingCheckService: ListingCheckService,
) {
    /** POST, because it can cause a request to the listing's website */
    @PostMapping("/check")
    fun checkListing(
        @RequestBody request: ListingCheckRequestDto,
    ): ResponseEntity<ListingCheckDto> = ResponseEntity.ok(listingCheckService.check(request.link))
}
