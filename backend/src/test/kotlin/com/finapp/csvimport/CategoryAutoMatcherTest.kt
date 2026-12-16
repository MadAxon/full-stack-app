package com.finapp.csvimport

import com.finapp.transaction.TransactionType
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CategoryAutoMatcherTest {
    private val matcher = CategoryAutoMatcher()
    private val fallbackExpenseId = UUID.randomUUID()
    private val fallbackIncomeId = UUID.randomUUID()
    private val fallbacks =
        FallbackCategories(
            expenseCategoryId = fallbackExpenseId,
            incomeCategoryId = fallbackIncomeId
        )

    @Test
    fun `matches rule by priority order, case-insensitivity, and direction`() {
        val foodCatId = UUID.randomUUID()
        val cafeCatId = UUID.randomUUID()
        val transferRefundCatId = UUID.randomUUID()
        val transferOutCatId = UUID.randomUUID()

        val orderedRules =
            listOf(
                OrderedRuleRow(cafeCatId, "кофе", TransactionType.EXPENSE),
                OrderedRuleRow(foodCatId, "пятёрочка кофе", TransactionType.EXPENSE),
                OrderedRuleRow(transferRefundCatId, "перевод", TransactionType.INCOME),
                OrderedRuleRow(transferOutCatId, "перевод", TransactionType.EXPENSE)
            )

        val firstMatch = matcher.match(TransactionType.EXPENSE, "Пятёрочка Кофе", orderedRules, fallbacks)
        assertThat(firstMatch).isEqualTo(CategoryMatchResult(cafeCatId, autoCategorized = true))

        val incomeMatch = matcher.match(TransactionType.INCOME, "ПЕРЕВОД ОТ КОЛЛЕГИ", orderedRules, fallbacks)
        assertThat(incomeMatch).isEqualTo(CategoryMatchResult(transferRefundCatId, autoCategorized = true))

        val expenseMatch = matcher.match(TransactionType.EXPENSE, "Перевод другу", orderedRules, fallbacks)
        assertThat(expenseMatch).isEqualTo(CategoryMatchResult(transferOutCatId, autoCategorized = true))
    }

    @Test
    fun `falls back to system categories when no rule matches`() {
        val rules = listOf(OrderedRuleRow(UUID.randomUUID(), "такси", TransactionType.EXPENSE))

        val expenseFallback = matcher.match(TransactionType.EXPENSE, "Неизвестная трата", rules, fallbacks)
        assertThat(expenseFallback).isEqualTo(CategoryMatchResult(fallbackExpenseId, autoCategorized = false))

        val incomeFallback = matcher.match(TransactionType.INCOME, "такси бонус", rules, fallbacks)
        assertThat(incomeFallback).isEqualTo(CategoryMatchResult(fallbackIncomeId, autoCategorized = false))
    }
}
