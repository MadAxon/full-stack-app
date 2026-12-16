package com.finapp.category

import java.time.Instant
import java.util.UUID
import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

enum class RuleDirection {
    INCOME,
    EXPENSE
}

@Table("category_rules")
data class CategoryRuleEntity(
    @Id
    val id: UUID,
    val userId: UUID,
    val categoryId: UUID,
    val keyword: String,
    val direction: RuleDirection,
    val priority: Int = DEFAULT_PRIORITY,
    val createdAt: Instant = Instant.now()
) {
    companion object {
        const val DEFAULT_PRIORITY = 100
    }
}
