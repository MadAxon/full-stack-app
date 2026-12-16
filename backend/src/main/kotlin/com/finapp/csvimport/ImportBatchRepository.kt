package com.finapp.csvimport

import com.finapp.transaction.TransactionEntity
import com.finapp.transaction.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Date
import java.sql.Timestamp
import java.time.LocalDate
import java.util.UUID
import org.springframework.data.jdbc.repository.query.Query
import org.springframework.data.repository.ListCrudRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

interface ImportBatchRepository : ListCrudRepository<ImportBatchEntity, UUID> {
    @Query("SELECT * FROM import_batches WHERE user_id = :userId ORDER BY created_at DESC")
    fun findAllByUserIdOrderByCreatedAtDesc(userId: UUID): List<ImportBatchEntity>
}

data class ExistingTransactionKeyRow(
    val occurredOn: LocalDate,
    val type: TransactionType,
    val amount: BigDecimal,
    val description: String
)

data class FallbackCategories(val expenseCategoryId: UUID, val incomeCategoryId: UUID)

data class OrderedRuleRow(val categoryId: UUID, val keyword: String, val direction: TransactionType)

@Repository
class CsvImportPersistenceRepository(private val jdbcClient: JdbcClient, private val jdbcTemplate: JdbcTemplate) {
    fun lockAccount(userId: UUID, accountId: UUID): Boolean = jdbcClient
        .sql("SELECT id FROM accounts WHERE id = :accountId AND user_id = :userId FOR UPDATE")
        .param("accountId", accountId)
        .param("userId", userId)
        .query(UUID::class.java)
        .optional()
        .isPresent

    fun findExistingKeysInRange(
        userId: UUID,
        accountId: UUID,
        minDate: LocalDate,
        maxDate: LocalDate
    ): List<ExistingTransactionKeyRow> = jdbcClient
        .sql(
            """
                SELECT occurred_on, type, amount, description
                FROM transactions
                WHERE user_id = :userId
                  AND account_id = :accountId
                  AND occurred_on BETWEEN :minDate AND :maxDate
                  AND type IN ('INCOME', 'EXPENSE')
            """.trimIndent()
        )
        .param("userId", userId)
        .param("accountId", accountId)
        .param("minDate", minDate)
        .param("maxDate", maxDate)
        .query { rs, _ ->
            ExistingTransactionKeyRow(
                occurredOn = rs.getDate("occurred_on").toLocalDate(),
                type = TransactionType.valueOf(rs.getString("type")),
                amount = rs.getBigDecimal("amount").setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                description = rs.getString("description")
            )
        }
        .list()

    fun findOrderedRules(userId: UUID): List<OrderedRuleRow> = jdbcClient
        .sql(
            """
                SELECT category_id, keyword, direction
                FROM category_rules
                WHERE user_id = :userId
                ORDER BY priority ASC, created_at ASC
            """.trimIndent()
        )
        .param("userId", userId)
        .query { rs, _ ->
            OrderedRuleRow(
                categoryId = rs.getObject("category_id", UUID::class.java),
                keyword = rs.getString("keyword"),
                direction = TransactionType.valueOf(rs.getString("direction"))
            )
        }
        .list()

    fun findFallbackCategories(userId: UUID): FallbackCategories {
        val rows =
            jdbcClient
                .sql(
                    """
                    SELECT id, type
                    FROM categories
                    WHERE user_id = :userId AND is_system = TRUE
                    """.trimIndent()
                )
                .param("userId", userId)
                .query { rs, _ ->
                    rs.getString("type") to rs.getObject("id", UUID::class.java)
                }
                .list()
                .toMap()

        val expenseId =
            rows["EXPENSE"]
                ?: error("System fallback category 'Прочее' not found for user $userId")
        val incomeId =
            rows["INCOME"]
                ?: error("System fallback category 'Прочие доходы' not found for user $userId")
        return FallbackCategories(expenseCategoryId = expenseId, incomeCategoryId = incomeId)
    }

    fun batchInsertTransactions(transactions: List<TransactionEntity>) {
        if (transactions.isEmpty()) {
            return
        }
        val sql =
            """
            INSERT INTO transactions (
                id, user_id, type, account_id, target_account_id, category_id,
                amount, occurred_on, description, source, import_batch_id, created_at, updated_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        jdbcTemplate.batchUpdate(sql, transactions, BATCH_SIZE) { ps, tx ->
            var idx = 1
            ps.setObject(idx++, tx.id)
            ps.setObject(idx++, tx.userId)
            ps.setString(idx++, tx.type.name)
            ps.setObject(idx++, tx.accountId)
            ps.setObject(idx++, tx.targetAccountId)
            ps.setObject(idx++, tx.categoryId)
            ps.setBigDecimal(idx++, tx.amount)
            ps.setDate(idx++, Date.valueOf(tx.occurredOn))
            ps.setString(idx++, tx.description)
            ps.setString(idx++, tx.source.name)
            ps.setObject(idx++, tx.importBatchId)
            ps.setTimestamp(idx++, Timestamp.from(tx.createdAt))
            ps.setTimestamp(idx, Timestamp.from(tx.updatedAt))
        }
    }

    fun updateAccountBalanceAndFetch(userId: UUID, accountId: UUID, delta: BigDecimal): BigDecimal {
        if (delta.compareTo(BigDecimal.ZERO) != 0) {
            jdbcClient
                .sql("UPDATE accounts SET balance = balance + :delta WHERE id = :accountId AND user_id = :userId")
                .param("delta", delta)
                .param("accountId", accountId)
                .param("userId", userId)
                .update()
        }
        return jdbcClient
            .sql("SELECT balance FROM accounts WHERE id = :accountId AND user_id = :userId")
            .param("accountId", accountId)
            .param("userId", userId)
            .query(BigDecimal::class.java)
            .single()
            .setScale(MONEY_SCALE, RoundingMode.HALF_UP)
    }

    companion object {
        private const val MONEY_SCALE = 2
        private const val BATCH_SIZE = 100
    }
}
