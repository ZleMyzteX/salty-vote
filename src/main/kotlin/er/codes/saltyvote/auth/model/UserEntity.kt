package er.codes.saltyvote.auth.model

import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority
import java.util.UUID

data class UserEntity(
    val id: UUID,
    val email: String,
    val username: String,
    val admin: Boolean,
) {
    fun toDto() =
        UserDto(
            id = id.toString(),
            email = email,
            username = username,
        )

    fun toDetailDto() =
        UserDetailDto(
            id = id.toString(),
            email = email,
            username = username,
            admin = admin,
        )

    fun getAuthorities(): Collection<GrantedAuthority> {
        val authorities = mutableListOf<GrantedAuthority>(SimpleGrantedAuthority("ROLE_USER"))
        if (admin) {
            authorities.add(SimpleGrantedAuthority("ROLE_ADMIN"))
        }
        return authorities
    }
}
