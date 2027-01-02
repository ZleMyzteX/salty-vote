package er.codes.saltyvote.config

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.server.ResponseStatusException

@ControllerAdvice
class GlobalExceptionHandler {
    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgumentException(ex: IllegalArgumentException): ResponseEntity<String> =
        ResponseEntity(ex.message, HttpStatus.BAD_REQUEST)

    @ExceptionHandler(IllegalStateException::class)
    fun handleIllegalStateException(ex: IllegalStateException): ResponseEntity<String> =
        ResponseEntity("Invalid operation", HttpStatus.CONFLICT)

    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDeniedException(ex: AccessDeniedException): ResponseEntity<String> =
        ResponseEntity("Access Denied", HttpStatus.FORBIDDEN)

    // Must be declared explicitly, otherwise the RuntimeException handler below turns it into a 500
    @ExceptionHandler(ResponseStatusException::class)
    fun handleResponseStatusException(ex: ResponseStatusException): ResponseEntity<Map<String, String?>> =
        ResponseEntity(mapOf("message" to ex.reason), ex.statusCode)

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleTooLargeUpload(ex: MaxUploadSizeExceededException): ResponseEntity<Map<String, String?>> =
        ResponseEntity(mapOf("message" to "The file is too large"), HttpStatus.PAYLOAD_TOO_LARGE)

    @ExceptionHandler(RuntimeException::class)
    fun handleRuntimeException(ex: RuntimeException): ResponseEntity<String> =
        ResponseEntity("Internal Serval Error", HttpStatus.INTERNAL_SERVER_ERROR)
}
