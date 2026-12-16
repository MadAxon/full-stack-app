package com.finapp.auth

import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Date
import java.util.UUID
import javax.crypto.SecretKey
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service

@Service
class JwtService(
    @Value("\${finapp.jwt.secret}")
    secret: String,
    @Value("\${finapp.jwt.expiration-seconds:86400}")
    val expirationSeconds: Long
) {
    private val signingKey: SecretKey =
        Keys.hmacShaKeyFor(secret.toByteArray(StandardCharsets.UTF_8))

    fun generateToken(user: UserEntity): String {
        val now = Instant.now()
        val expiresAt = now.plusSeconds(expirationSeconds)
        return Jwts.builder()
            .subject(user.id.toString())
            .claim("username", user.username)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiresAt))
            .signWith(signingKey, Jwts.SIG.HS256)
            .compact()
    }

    fun extractUserId(token: String): UUID {
        val claims =
            Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .payload
        return UUID.fromString(claims.subject)
    }
}
