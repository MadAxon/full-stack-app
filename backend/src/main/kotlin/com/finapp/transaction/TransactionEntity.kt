package com.finapp.transaction

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

enum class TransactionType {
    INCOME,
    EXPENSE,
    TRANSFER
}

enum class TransactionSource {
    MANUAL,
    CSV_IMPORT
}

@Table("transactions")
data class TransactionEntity(
    @Id
    val id: UUID,
    val userId: UUID,
    val type: TransactionType,
    val accountId: UUID,
    val targetAccountId: UUID? = null,
    val categoryId: UUID? = null,
    val amount: BigDecimal,
    val occurredOn: LocalDate,
    val description: String = "",
    val source: TransactionSource = TransactionSource.MANUAL,
    val importBatchId: UUID? = null,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)
