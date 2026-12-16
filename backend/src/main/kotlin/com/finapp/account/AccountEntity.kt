package com.finapp.account

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

enum class AccountType {
    CARD,
    CASH,
    SAVINGS,
    CREDIT
}

@Table("accounts")
data class AccountEntity(
    @Id
    val id: UUID,
    val userId: UUID,
    val name: String,
    val type: AccountType,
    val balance: BigDecimal = BigDecimal.ZERO.setScale(2),
    val createdAt: Instant = Instant.now()
)
