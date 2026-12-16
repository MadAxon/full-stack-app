package com.finapp.csvimport

import com.finapp.transaction.TransactionType
import java.util.Locale
import java.util.UUID
import org.springframework.stereotype.Component

data class CategoryMatchResult(val categoryId: UUID, val autoCategorized: Boolean)

@Component
class CategoryAutoMatcher {
    fun match(
        type: TransactionType,
        description: String,
        orderedRules: List<OrderedRuleRow>,
        fallbacks: FallbackCategories
    ): CategoryMatchResult {
        val descriptionLower = description.lowercase(Locale.ROOT)
        val matchedRule =
            orderedRules.firstOrNull { rule ->
                rule.direction == type && descriptionLower.contains(rule.keyword.lowercase(Locale.ROOT))
            }
        if (matchedRule != null) {
            return CategoryMatchResult(categoryId = matchedRule.categoryId, autoCategorized = true)
        }
        val fallbackId =
            when (type) {
                TransactionType.EXPENSE -> fallbacks.expenseCategoryId
                TransactionType.INCOME -> fallbacks.incomeCategoryId
                TransactionType.TRANSFER -> error("Transfers are not supported in CSV auto-categorization")
            }
        return CategoryMatchResult(categoryId = fallbackId, autoCategorized = false)
    }
}
