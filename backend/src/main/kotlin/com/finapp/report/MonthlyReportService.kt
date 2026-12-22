package com.finapp.report

import com.finapp.common.FinanceCalculations
import com.finapp.common.NotFoundException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.UUID
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service

@Service
class MonthlyReportService(private val jdbcClient: JdbcClient) {
    fun getMonthlyReport(userId: UUID, month: String?, accountId: UUID?): MonthlyReportResponse {
        val yearMonth = FinanceCalculations.parseMonthOrCurrent(month)
        if (accountId != null && !accountExistsForUser(userId, accountId)) {
            throw NotFoundException("Счёт не найден")
        }

        val startDate = yearMonth.atDay(1)
        val endDate = yearMonth.atEndOfMonth()

        val rawRows = fetchCategoryAggregates(userId, accountId, startDate, endDate)
        val expenseRows = rawRows.filter { it.type == TYPE_EXPENSE }
        val incomeRows = rawRows.filter { it.type == TYPE_INCOME }

        val totalIncome = sumAmounts(incomeRows)
        val totalExpense = fetchTotalExpense(userId, accountId, startDate, endDate)
        val netCashflow = totalIncome.subtract(totalExpense).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        val transfersTotal = fetchTransfersTotal(userId, accountId, startDate, endDate)

        val computeBudgetProgress = accountId == null
        return MonthlyReportResponse(
            month = yearMonth.toString(),
            accountId = accountId,
            totalIncome = totalIncome,
            totalExpense = totalExpense,
            netCashflow = netCashflow,
            transfersTotal = transfersTotal,
            expenseBreakdown = toBreakdownDtos(expenseRows, totalExpense, computeBudgetProgress),
            incomeBreakdown = toBreakdownDtos(incomeRows, totalIncome, computeBudgetProgress = false)
        )
    }

    private fun accountExistsForUser(userId: UUID, accountId: UUID): Boolean = jdbcClient
        .sql("SELECT EXISTS(SELECT 1 FROM accounts WHERE id = :accountId AND user_id = :userId)")
        .param("accountId", accountId)
        .param("userId", userId)
        .query(Boolean::class.java)
        .single()

    private fun fetchCategoryAggregates(
        userId: UUID,
        accountId: UUID?,
        startDate: LocalDate,
        endDate: LocalDate
    ): List<CategoryAggregateRow> {
        val accountClause = if (accountId != null) "AND t.account_id = :accountId" else ""
        val sql =
            """
            SELECT category_id, category_name, type, color, icon, monthly_limit, SUM(amount) AS amount
            FROM (
                SELECT c.id AS category_id, c.name AS category_name, c.type, c.color, c.icon,
                       c.monthly_limit, t.amount AS amount
                FROM transactions t
                JOIN categories c ON c.id = t.category_id AND c.user_id = t.user_id
                WHERE t.user_id = :userId AND t.type = 'INCOME'
                  AND t.occurred_on BETWEEN :startDate AND :endDate
                  $accountClause
                UNION ALL
                SELECT c.id AS category_id, c.name AS category_name, c.type, c.color, c.icon,
                       c.monthly_limit, ea.amount AS amount
                FROM transactions t
                JOIN expense_allocations ea ON ea.transaction_id = t.id
                JOIN categories c ON c.id = ea.category_id AND c.user_id = t.user_id
                WHERE t.user_id = :userId AND t.type = 'EXPENSE'
                  AND t.occurred_on BETWEEN :startDate AND :endDate
                  $accountClause
            ) category_amounts
            GROUP BY category_id, category_name, type, color, icon, monthly_limit
            ORDER BY SUM(amount) DESC, category_name ASC
            """.trimIndent()

        val spec =
            jdbcClient
                .sql(sql)
                .param("userId", userId)
                .param("startDate", startDate)
                .param("endDate", endDate)
        val boundSpec = if (accountId != null) spec.param("accountId", accountId) else spec

        return boundSpec
            .query { rs, _ ->
                CategoryAggregateRow(
                    categoryId = rs.getObject("category_id", UUID::class.java),
                    categoryName = rs.getString("category_name"),
                    type = rs.getString("type"),
                    color = rs.getString("color"),
                    icon = rs.getString("icon"),
                    monthlyLimit = rs.getBigDecimal("monthly_limit")?.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                    amount = rs.getBigDecimal("amount").setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                )
            }
            .list()
    }

    private fun fetchTotalExpense(
        userId: UUID,
        accountId: UUID?,
        startDate: LocalDate,
        endDate: LocalDate
    ): BigDecimal {
        val accountClause = if (accountId != null) "AND account_id = :accountId" else ""
        val spec = jdbcClient
            .sql(
                """
                SELECT COALESCE(SUM(amount), 0.00)
                FROM transactions
                WHERE user_id = :userId AND type = 'EXPENSE'
                  AND occurred_on BETWEEN :startDate AND :endDate
                  $accountClause
                """.trimIndent()
            )
            .param("userId", userId)
            .param("startDate", startDate)
            .param("endDate", endDate)
        val boundSpec = if (accountId != null) spec.param("accountId", accountId) else spec
        return boundSpec.query(BigDecimal::class.java).single().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
    }

    private fun fetchTransfersTotal(
        userId: UUID,
        accountId: UUID?,
        startDate: LocalDate,
        endDate: LocalDate
    ): BigDecimal {
        val accountClause =
            if (accountId != null) {
                "AND (t.account_id = :accountId OR t.target_account_id = :accountId)"
            } else {
                ""
            }
        val sql =
            """
            SELECT COALESCE(SUM(t.amount), 0.00)
            FROM transactions t
            WHERE t.user_id = :userId
              AND t.type = 'TRANSFER'
              AND t.occurred_on BETWEEN :startDate AND :endDate
              $accountClause
            """.trimIndent()
        val spec =
            jdbcClient
                .sql(sql)
                .param("userId", userId)
                .param("startDate", startDate)
                .param("endDate", endDate)
        val boundSpec = if (accountId != null) spec.param("accountId", accountId) else spec
        return boundSpec.query(BigDecimal::class.java).single().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
    }

    private fun sumAmounts(rows: List<CategoryAggregateRow>): BigDecimal = rows
        .fold(BigDecimal.ZERO) { acc, row -> acc.add(row.amount) }
        .setScale(MONEY_SCALE, RoundingMode.HALF_UP)

    private fun toBreakdownDtos(
        rows: List<CategoryAggregateRow>,
        totalByType: BigDecimal,
        computeBudgetProgress: Boolean
    ): List<CategoryBreakdownDto> = rows.map { row ->
        val budgetPercentUsed =
            if (computeBudgetProgress && row.monthlyLimit != null) {
                FinanceCalculations.percent(row.amount, row.monthlyLimit)
            } else {
                null
            }
        CategoryBreakdownDto(
            categoryId = row.categoryId,
            categoryName = row.categoryName,
            color = row.color,
            icon = row.icon,
            amount = row.amount,
            sharePercent = FinanceCalculations.percent(row.amount, totalByType),
            monthlyLimit = row.monthlyLimit,
            budgetPercentUsed = budgetPercentUsed
        )
    }

    private data class CategoryAggregateRow(
        val categoryId: UUID,
        val categoryName: String,
        val type: String,
        val color: String,
        val icon: String,
        val monthlyLimit: BigDecimal?,
        val amount: BigDecimal
    )

    companion object {
        private const val MONEY_SCALE = 2
        private const val TYPE_EXPENSE = "EXPENSE"
        private const val TYPE_INCOME = "INCOME"
    }
}

data class CategoryBreakdownDto(
    val categoryId: UUID,
    val categoryName: String,
    val color: String,
    val icon: String,
    val amount: BigDecimal,
    val sharePercent: Double,
    val monthlyLimit: BigDecimal?,
    val budgetPercentUsed: Double?
)

data class MonthlyReportResponse(
    val month: String,
    val accountId: UUID?,
    val totalIncome: BigDecimal,
    val totalExpense: BigDecimal,
    val netCashflow: BigDecimal,
    val transfersTotal: BigDecimal,
    val expenseBreakdown: List<CategoryBreakdownDto>,
    val incomeBreakdown: List<CategoryBreakdownDto>
)
