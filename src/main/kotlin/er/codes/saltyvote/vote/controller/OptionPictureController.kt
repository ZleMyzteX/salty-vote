package er.codes.saltyvote.vote.controller

import er.codes.saltyvote.auth.model.UserEntity
import er.codes.saltyvote.vote.service.OptionPictureService
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/** Uploaded cover pictures. They are read where the fetched ones are, see [EnrichedVoteController] */
@RestController
@RequestMapping("/api/v1/votes/{voteId}/options/{optionId}/picture")
class OptionPictureController(
    private val optionPictureService: OptionPictureService,
) {
    /** Replaces a previous upload */
    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun uploadOptionPicture(
        @PathVariable voteId: Long,
        @PathVariable optionId: Long,
        @RequestPart file: MultipartFile,
        @AuthenticationPrincipal user: UserEntity,
    ): ResponseEntity<Unit> {
        optionPictureService.save(voteId, optionId, file.bytes, user.id)
        return ResponseEntity.noContent().build()
    }

    /** Brings back the fetched picture, if there is one */
    @DeleteMapping
    fun deleteOptionPicture(
        @PathVariable voteId: Long,
        @PathVariable optionId: Long,
        @AuthenticationPrincipal user: UserEntity,
    ): ResponseEntity<Unit> {
        optionPictureService.delete(voteId, optionId, user.id)
        return ResponseEntity.noContent().build()
    }
}
