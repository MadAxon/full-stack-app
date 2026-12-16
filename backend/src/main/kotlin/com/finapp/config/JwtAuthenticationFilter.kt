package com.finapp.config

import com.finapp.auth.JwtService
import io.jsonwebtoken.JwtException
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class JwtAuthenticationFilter(private val jwtService: JwtService) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val authHeader = request.getHeader(HttpHeaders.AUTHORIZATION)
        if (authHeader != null) {
            if (!authHeader.startsWith(BEARER_PREFIX)) {
                request.setAttribute(AUTH_ERROR_CODE_ATTR, "INVALID_TOKEN")
                request.setAttribute(AUTH_ERROR_MESSAGE_ATTR, "Неверный формат заголовка Authorization")
            } else {
                val token = authHeader.substring(BEARER_PREFIX.length).trim()
                authenticateToken(token, request)
            }
        }
        filterChain.doFilter(request, response)
    }

    private fun authenticateToken(token: String, request: HttpServletRequest) {
        if (token.isEmpty()) {
            request.setAttribute(AUTH_ERROR_CODE_ATTR, "INVALID_TOKEN")
            request.setAttribute(AUTH_ERROR_MESSAGE_ATTR, "Невалидный или пустой токен")
            return
        }
        try {
            val userId = jwtService.extractUserId(token)
            val authentication = UsernamePasswordAuthenticationToken(userId, null, emptyList())
            authentication.details = WebAuthenticationDetailsSource().buildDetails(request)
            SecurityContextHolder.getContext().authentication = authentication
        } catch (ex: JwtException) {
            logger.debug("JWT validation failed", ex)
            SecurityContextHolder.clearContext()
            request.setAttribute(AUTH_ERROR_CODE_ATTR, "INVALID_TOKEN")
            request.setAttribute(AUTH_ERROR_MESSAGE_ATTR, "Невалидный или просроченный токен")
        } catch (ex: IllegalArgumentException) {
            logger.debug("Invalid JWT subject UUID", ex)
            SecurityContextHolder.clearContext()
            request.setAttribute(AUTH_ERROR_CODE_ATTR, "INVALID_TOKEN")
            request.setAttribute(AUTH_ERROR_MESSAGE_ATTR, "Невалидный или просроченный токен")
        }
    }

    companion object {
        private const val BEARER_PREFIX = "Bearer "
        const val AUTH_ERROR_CODE_ATTR = "finapp.auth.error.code"
        const val AUTH_ERROR_MESSAGE_ATTR = "finapp.auth.error.message"
    }
}
