package er.codes.saltyvote.auth.model

data class UserDto(
    val id: String,
    val email: String,
    val username: String,
)

data class UserDetailDto(
    val id: String,
    val email: String,
    val username: String,
    val admin: Boolean,
)
