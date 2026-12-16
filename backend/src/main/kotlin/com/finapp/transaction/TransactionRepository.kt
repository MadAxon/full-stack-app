package com.finapp.transaction

import java.math.BigDecimal
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID
import org.springframework.data.jdbc.repository.query.Modifying
import org.springframework.data.jdbc.repository.query.Query
import org.springframework.data.repository.ListCrudRepository
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

interface TransactionRepository : ListCrudRepository<TransactionEntity, UUID> {
    @Query("SELECT * FROM transactions WHERE id = :id AND user_id = :userId")
    fun findByIdAndUserId(id: UUID, userId: UUID): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id = :id AND user_id = :userId FOR UPDATE")
    fun findByIdAndUserIdForUpdate(id: UUID, userId: UUID): TransactionEntity?

    @Modifying
    @Query("DELETE FROM transactions WHERE id = :id AND user_id = :userId")
    fun deleteByIdAndUserId(id: UUID, userId: UUID): Int
}

data class TransactionFilter(
    val userId: UUID,
    val accountId: UUID? = null,
    val categoryId: UUID? = null,
    val type: TransactionType? = null,
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
    val search: String? = null
)

@Repository
class TransactionQueryRepository(private val jdbcClient: JdbcClient) {
    fun findPage(filter: TransactionFilter, page: Int, size: Int): TransactionPageResponse {
        val params = mutableMapOf<String, Any>("userId" to filter.userId)
        val whereClause = buildWhereClause(filter, params)

        val totalElements =
            jdbcClient
                .sql("SELECT COUNT(*) FROM transactions t WHERE $whereClause")
                .params(params)
                .query(Long::class.java)
                .single()

        if (totalElements == 0L) {
            return TransactionPageResponse(
                items = emptyList(),
                page = page,
                size = size,
                totalElements = 0L,
                totalPages = 0
            )
        }

        val items =
            jdbcClient
                .sql(
                    """
                    $SELECT_TRANSACTION_DTO
                    WHERE $whereClause
                    ORDER BY t.occurred_on DESC, t.created_at DESC
                    LIMIT :limit OFFSET :offset
                    """.trimIndent()
                )
                .params(params)
                .param("limit", size)
                .param("offset", page.toLong() * size)
                .query { rs, _ -> mapTransactionDto(rs) }
                .list()

        val totalPages = ((totalElements + size - 1) / size).toInt()
        return TransactionPageResponse(
            items = items,
            page = page,
            size = size,
            totalElements = totalElements,
            totalPages = totalPages
        )
    }

    fun findDtoByIdAndUserId(id: UUID, userId: UUID): TransactionDto? = jdbcClient
        .sql("$SELECT_TRANSACTION_DTO WHERE t.id = :id AND t.user_id = :userId")
        .param("id", id)
        .param("userId", userId)
        .query { rs, _ -> mapTransactionDto(rs) }
        .optional()
        .orElse(null)

    fun lockAccountsInOrder(userId: UUID, accountIds: Collection<UUID>): List<UUID> {
        if (accountIds.isEmpty()) {
            return emptyList()
        }
        return jdbcClient
            .sql(
                """
                SELECT id FROM accounts
                WHERE id IN (:ids) AND user_id = :userId
                ORDER BY id
                FOR UPDATE
                """.trimIndent()
            )
            .param("ids", accountIds.toList())
            .param("userId", userId)
            .query(UUID::class.java)
            .list()
    }

    fun adjustAccountBalance(accountId: UUID, userId: UUID, delta: BigDecimal): Int = jdbcClient
        .sql("UPDATE accounts SET balance = balance + :delta WHERE id = :id AND user_id = :userId")
        .param("delta", delta)
        .param("id", accountId)
        .param("userId", userId)
        .update()

    fun findCategoryTypeByIdAndUserId(categoryId: UUID, userId: UUID): String? = jdbcClient
        .sql("SELECT type FROM categories WHERE id = :id AND user_id = :userId")
        .param("id", categoryId)
        .param("userId", userId)
        .query(String::class.java)
        .optional()
        .orElse(null)

    fun updateTransaction(entity: TransactionEntity): Int = jdbcClient
        .sql(
            """
                UPDATE transactions
                SET type = :type,
                    account_id = :accountId,
                    target_account_id = :targetAccountId,
                    category_id = :categoryId,
                    amount = :amount,
                    occurred_on = :occurredOn,
                    description = :description,
                    updated_at = now()
                WHERE id = :id AND user_id = :userId
            """.trimIndent()
        )
        .param("type", entity.type.name)
        .param("accountId", entity.accountId)
        .param("targetAccountId", entity.targetAccountId)
        .param("categoryId", entity.categoryId)
        .param("amount", entity.amount)
        .param("occurredOn", entity.occurredOn)
        .param("description", entity.description)
        .param("id", entity.id)
        .param("userId", entity.userId)
        .update()

    private fun buildWhereClause(filter: TransactionFilter, params: MutableMap<String, Any>): String {
        val clauses = mutableListOf("t.user_id = :userId")
        filter.accountId?.let {
            clauses += "(t.account_id = :accountId OR t.target_account_id = :accountId)"
            params["accountId"] = it
        }
        filter.categoryId?.let {
            clauses += "t.category_id = :categoryId"
            params["categoryId"] = it
        }
        filter.type?.let {
            clauses += "t.type = :type"
            params["type"] = it.name
        }
        filter.dateFrom?.let {
            clauses += "t.occurred_on >= :dateFrom"
            params["dateFrom"] = it
        }
        filter.dateTo?.let {
            clauses += "t.occurred_on <= :dateTo"
            params["dateTo"] = it
        }
        filter.search?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val escaped = raw.lowercase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            clauses += "LOWER(t.description) LIKE :searchPattern ESCAPE '\\'"
            params["searchPattern"] = "%$escaped%"
        }
        return clauses.joinToString(" AND ")
    }

    private fun mapTransactionDto(rs: ResultSet): TransactionDto = TransactionDto(
        id = rs.getObject("id", UUID::class.java),
        type = TransactionType.valueOf(rs.getString("type")),
        accountId = rs.getObject("account_id", UUID::class.java),
        accountName = rs.getString("account_name"),
        targetAccountId = rs.getObject("target_account_id", UUID::class.java),
        targetAccountName = rs.getString("target_account_name"),
        categoryId = rs.getObject("category_id", UUID::class.java),
        categoryName = rs.getString("category_name"),
        categoryColor = rs.getString("category_color"),
        categoryIcon = rs.getString("category_icon"),
        amount = rs.getBigDecimal("amount"),
        occurredOn = rs.getDate("occurred_on").toLocalDate(),
        description = rs.getString("description"),
        source = TransactionSource.valueOf(rs.getString("source")),
        createdAt = rs.getTimestamp("created_at").toInstant()
    )

    companion object {
        private const val SELECT_TRANSACTION_DTO =
            "SELECT t.id, t.type, t.account_id, a.name AS account_name, " +
                "t.target_account_id, ta.name AS target_account_name, " +
                "t.category_id, c.name AS category_name, c.color AS category_color, " +
                "c.icon AS category_icon, t.amount, t.occurred_on, t.description, " +
                "t.source, t.created_at " +
                "FROM transactions t " +
                "JOIN accounts a ON a.id = t.account_id AND a.user_id = t.user_id " +
                "LEFT JOIN accounts ta ON ta.id = t.target_account_id AND ta.user_id = t.user_id " +
                "LEFT JOIN categories c ON c.id = t.category_id AND c.user_id = t.user_id"
    }
}
