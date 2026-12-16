package com.finapp.category

import com.finapp.common.FinanceCalculations
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service

enum class BudgetStatus {
    OK,
    WARNING,
    EXCEEDED
}

@Service
class BudgetService(private val jdbcClient: JdbcClient) {
    fun getMonthlyBudget(userId: UUID, month: String?, includeUnbudgeted: Boolean): BudgetSummaryResponse {
        val yearMonth = FinanceCalculations.parseMonthOrCurrent(month)
        val rows = fetchBudgetItems(userId, yearMonth.atDay(1), yearMonth.atEndOfMonth(), includeUnbudgeted)
        val totalLimit =
            rows
                .mapNotNull { it.monthlyLimit }
                .fold(BigDecimal.ZERO) { acc, value -> acc.add(value) }
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        val totalSpent =
            rows
                .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.spent) }
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP)

        return BudgetSummaryResponse(
            month = yearMonth.toString(),
            totalLimit = totalLimit,
            totalSpent = totalSpent,
            items = rows
        )
    }

    private fun fetchBudgetItems(
        userId: UUID,
        startDate: LocalDate,
        endDate: LocalDate,
        includeUnbudgeted: Boolean
    ): List<BudgetItemDto> = jdbcClient
        .sql(
            """
                SELECT
                    c.id AS category_id,
                    c.name AS category_name,
                    c.color,
                    c.icon,
                    c.monthly_limit,
                    COALESCE(SUM(t.amount), 0.00) AS spent
                FROM categories c
                LEFT JOIN transactions t
                    ON t.category_id = c.id
                    AND t.user_id = c.user_id
                    AND t.type = 'EXPENSE'
                    AND t.occurred_on BETWEEN :startDate AND :endDate
                WHERE c.user_id = :userId
                  AND c.type = 'EXPENSE'
                  AND (:includeUnbudgeted = TRUE OR c.monthly_limit IS NOT NULL)
                GROUP BY c.id, c.name, c.color, c.icon, c.monthly_limit
                ORDER BY c.monthly_limit IS NULL ASC, COALESCE(SUM(t.amount), 0.00) DESC, c.name ASC
            """.trimIndent()
        )
        .param("userId", userId)
        .param("startDate", startDate)
        .param("endDate", endDate)
        .param("includeUnbudgeted", includeUnbudgeted)
        .query { rs, _ ->
            val limit = rs.getBigDecimal("monthly_limit")?.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
            val spent = rs.getBigDecimal("spent").setScale(MONEY_SCALE, RoundingMode.HALF_UP)
            val remaining = limit?.subtract(spent)?.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
            val percentUsed = limit?.let { FinanceCalculations.percent(spent, it) }
            BudgetItemDto(
                categoryId = rs.getObject("category_id", UUID::class.java),
                categoryName = rs.getString("category_name"),
                color = rs.getString("color"),
                icon = rs.getString("icon"),
                monthlyLimit = limit,
                spent = spent,
                remaining = remaining,
                percentUsed = percentUsed,
                status = resolveStatus(percentUsed)
            )
        }
        .list()

    private fun resolveStatus(percentUsed: Double?): BudgetStatus = when {
        percentUsed == null -> BudgetStatus.OK
        percentUsed > EXCEEDED_THRESHOLD -> BudgetStatus.EXCEEDED
        percentUsed >= WARNING_THRESHOLD -> BudgetStatus.WARNING
        else -> BudgetStatus.OK
    }

    companion object {
        private const val MONEY_SCALE = 2
        private const val WARNING_THRESHOLD = 80.0
        private const val EXCEEDED_THRESHOLD = 100.0
    }
}

data class BudgetItemDto(
    val categoryId: UUID,
    val categoryName: String,
    val color: String,
    val icon: String,
    val monthlyLimit: BigDecimal?,
    val spent: BigDecimal,
    val remaining: BigDecimal?,
    val percentUsed: Double?,
    val status: BudgetStatus
)

data class BudgetSummaryResponse(
    val month: String,
    val totalLimit: BigDecimal,
    val totalSpent: BigDecimal,
    val items: List<BudgetItemDto>
)
