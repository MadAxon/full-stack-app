package com.finapp.category

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

enum class CategoryType {
    INCOME,
    EXPENSE
}

@Table("categories")
data class CategoryEntity(
    @Id
    val id: UUID,
    val userId: UUID,
    val name: String,
    val type: CategoryType,
    val color: String,
    val icon: String,
    val isSystem: Boolean = false,
    val monthlyLimit: BigDecimal? = null,
    val createdAt: Instant = Instant.now()
)
