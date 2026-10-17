package er.codes.saltyvote.config

import er.codes.saltyvote.auth.repository.UserDao
import er.codes.saltyvote.history.model.events.UserRegisteredEvent
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class RemoteUserAuthFilter(
    private val userDao: UserDao,
    private val applicationEventPublisher: ApplicationEventPublisher,
    @Value("\${auth.dev-mode:false}") private val devMode: Boolean,
) : OncePerRequestFilter() {
    private val log = KotlinLogging.logger { }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        var username = request.getHeader("Remote-User")
        if (username == null && devMode) {
            username = request.getParameter("_user") ?: "dev"
        }
        if (username == null) {
            response.sendError(401)
            return
        }

        val groups =
            request.getHeader("Remote-Groups")?.split(",")?.map { it.trim() }
                ?: if (devMode) {
                    request.getParameter("_groups")?.split(",")?.map { it.trim() }
                        ?: listOf("family", "admins")
                } else {
                    emptyList()
                }
        val email =
            request.getHeader("Remote-Email")
                ?: if (devMode) {
                    request.getParameter("_email") ?: "$username@localhost"
                } else {
                    ""
                }
        val isAdmin = "admins" in groups

        val (user, created) = userDao.upsertFromAuthelia(username, email, isAdmin)

        if (created) {
            log.info { "New user registered via Authelia: $username" }
            applicationEventPublisher.publishEvent(UserRegisteredEvent(user))
        }

        val auth = PreAuthenticatedAuthenticationToken(user, null, user.getAuthorities())
        SecurityContextHolder.getContext().authentication = auth
        chain.doFilter(request, response)
    }

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        !request.requestURI.startsWith("/api/") || request.requestURI == "/api/dev-mode"
}
