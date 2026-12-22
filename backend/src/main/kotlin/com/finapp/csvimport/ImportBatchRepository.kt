package com.finapp.csvimport

import com.finapp.transaction.TransactionEntity
import com.finapp.transaction.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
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

data class TransferCandidateRow(
    val id: UUID,
    val type: TransactionType,
    val accountId: UUID,
    val amount: BigDecimal,
    val occurredOn: LocalDate,
    val description: String
)

data class ExistingTransferRow(
    val id: UUID,
    val accountId: UUID,
    val targetAccountId: UUID,
    val amount: BigDecimal,
    val description: String
)

data class FallbackCategories(val expenseCategoryId: UUID, val incomeCategoryId: UUID)

data class OrderedRuleRow(val categoryId: UUID, val keyword: String, val direction: TransactionType)

@Repository
class CsvImportPersistenceRepository(private val jdbcClient: JdbcClient, private val jdbcTemplate: JdbcTemplate) {
    fun lockUser(userId: UUID): Boolean = jdbcClient
        .sql("SELECT id FROM users WHERE id = :userId FOR UPDATE")
        .param("userId", userId)
        .query(UUID::class.java)
        .optional()
        .isPresent

    fun lockAccountsInOrder(userId: UUID, accountIds: Set<UUID>): Set<UUID> {
        if (accountIds.isEmpty()) return emptySet()
        return jdbcClient
            .sql("SELECT id FROM accounts WHERE user_id = :userId AND id IN (:accountIds) ORDER BY id FOR UPDATE")
            .param("userId", userId)
            .param("accountIds", accountIds)
            .query(UUID::class.java)
            .list()
            .toSet()
    }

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
                ORDER BY id
                FOR UPDATE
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

    fun findTransferCandidates(
        userId: UUID,
        accountId: UUID,
        oppositeType: TransactionType,
        amount: BigDecimal
    ): List<TransferCandidateRow> = jdbcClient
        .sql(
            """
                SELECT id, type, account_id, amount, occurred_on, description
                FROM transactions
                WHERE user_id = :userId
                  AND account_id <> :accountId
                  AND type = :oppositeType
                  AND source = 'CSV_IMPORT'
                  AND amount = :amount
                  AND (
                      type <> 'EXPENSE' OR
                      (SELECT COUNT(*) FROM expense_allocations ea WHERE ea.transaction_id = transactions.id) <= 1
                  )
                ORDER BY id
                FOR UPDATE
            """.trimIndent()
        )
        .param("userId", userId)
        .param("accountId", accountId)
        .param("oppositeType", oppositeType.name)
        .param("amount", amount)
        .query { rs, _ ->
            TransferCandidateRow(
                id = rs.getObject("id", UUID::class.java),
                type = TransactionType.valueOf(rs.getString("type")),
                accountId = rs.getObject("account_id", UUID::class.java),
                amount = rs.getBigDecimal("amount").setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                occurredOn = rs.getDate("occurred_on").toLocalDate(),
                description = rs.getString("description")
            )
        }
        .list()

    fun findExistingTransfersForAccount(userId: UUID, accountId: UUID): List<ExistingTransferRow> = jdbcClient
        .sql(
            """
                SELECT id, account_id, target_account_id, amount, description
                FROM transactions
                WHERE user_id = :userId
                  AND type = 'TRANSFER'
                  AND (account_id = :accountId OR target_account_id = :accountId)
                  AND source = 'CSV_IMPORT'
                ORDER BY id
                FOR UPDATE
            """.trimIndent()
        )
        .param("userId", userId)
        .param("accountId", accountId)
        .query { rs, _ ->
            ExistingTransferRow(
                id = rs.getObject("id", UUID::class.java),
                accountId = rs.getObject("account_id", UUID::class.java),
                targetAccountId = rs.getObject("target_account_id", UUID::class.java),
                amount = rs.getBigDecimal("amount").setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                description = rs.getString("description")
            )
        }
        .list()

    fun convertToTransfer(
        userId: UUID,
        candidate: TransferCandidateRow,
        fromAccountId: UUID,
        toAccountId: UUID,
        updatedAt: Instant
    ): Int {
        val updated = jdbcClient
            .sql(
                """
                UPDATE transactions
                SET type = 'TRANSFER', account_id = :fromAccountId, target_account_id = :toAccountId,
                    category_id = NULL, updated_at = :updatedAt
                WHERE id = :transactionId AND user_id = :userId
                  AND source = 'CSV_IMPORT' AND type = :candidateType
                  AND account_id = :candidateAccountId AND amount = :candidateAmount
                  AND occurred_on = :candidateOccurredOn AND description = :candidateDescription
                  AND (
                      type <> 'EXPENSE' OR
                      (SELECT COUNT(*) FROM expense_allocations ea WHERE ea.transaction_id = transactions.id) <= 1
                  )
                """.trimIndent()
            )
            .param("fromAccountId", fromAccountId)
            .param("toAccountId", toAccountId)
            .param("updatedAt", Timestamp.from(updatedAt))
            .param("transactionId", candidate.id)
            .param("userId", userId)
            .param("candidateType", candidate.type.name)
            .param("candidateAccountId", candidate.accountId)
            .param("candidateAmount", candidate.amount)
            .param("candidateOccurredOn", candidate.occurredOn)
            .param("candidateDescription", candidate.description)
            .update()
        if (updated == 1) {
            jdbcClient.sql("DELETE FROM expense_allocations WHERE transaction_id = :transactionId")
                .param("transactionId", candidate.id)
                .update()
        }
        return updated
    }

    fun adjustAccountBalance(userId: UUID, accountId: UUID, delta: BigDecimal) {
        if (delta.compareTo(BigDecimal.ZERO) != 0) {
            jdbcClient
                .sql("UPDATE accounts SET balance = balance + :delta WHERE id = :accountId AND user_id = :userId")
                .param("delta", delta)
                .param("accountId", accountId)
                .param("userId", userId)
                .update()
        }
    }

    fun fetchAccountBalance(userId: UUID, accountId: UUID): BigDecimal = jdbcClient
        .sql("SELECT balance FROM accounts WHERE id = :accountId AND user_id = :userId")
        .param("accountId", accountId)
        .param("userId", userId)
        .query(BigDecimal::class.java)
        .single()
        .setScale(MONEY_SCALE, RoundingMode.HALF_UP)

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

    fun batchInsertExpenseAllocations(transactions: List<TransactionEntity>) {
        val expenses = transactions.filter { it.type == TransactionType.EXPENSE }
        if (expenses.isEmpty()) return
        val sql = "INSERT INTO expense_allocations (id, transaction_id, category_id, amount) VALUES (?, ?, ?, ?)"
        jdbcTemplate.batchUpdate(sql, expenses, BATCH_SIZE) { ps, tx ->
            ps.setObject(EXPENSE_ALLOCATION_ID_PARAMETER, UUID.randomUUID())
            ps.setObject(EXPENSE_ALLOCATION_TRANSACTION_PARAMETER, tx.id)
            ps.setObject(EXPENSE_ALLOCATION_CATEGORY_PARAMETER, requireNotNull(tx.categoryId))
            ps.setBigDecimal(EXPENSE_ALLOCATION_AMOUNT_PARAMETER, tx.amount)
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
        private const val EXPENSE_ALLOCATION_ID_PARAMETER = 1
        private const val EXPENSE_ALLOCATION_TRANSACTION_PARAMETER = 2
        private const val EXPENSE_ALLOCATION_CATEGORY_PARAMETER = 3
        private const val EXPENSE_ALLOCATION_AMOUNT_PARAMETER = 4
    }
}
