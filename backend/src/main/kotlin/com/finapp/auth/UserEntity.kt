package com.finapp.auth

import java.time.Instant
import java.util.UUID
import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

@Table("users")
data class UserEntity(
    @Id
    val id: UUID,
    val username: String,
    val displayName: String,
    val passwordHash: String,
    val currency: String = "RUB",
    val createdAt: Instant = Instant.now()
)
