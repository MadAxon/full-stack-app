package com.finapp.category

import java.util.UUID
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class CategoryAllocationRepository(private val jdbcClient: JdbcClient) {
    @Suppress("LongMethod")
    fun reassignAllocations(userId: UUID, sourceCategoryId: UUID, targetCategoryId: UUID) {
        val affectedTransactionIds = jdbcClient
            .sql(
                """
                SELECT ea.transaction_id
                FROM expense_allocations ea
                JOIN transactions t ON t.id = ea.transaction_id
                WHERE t.user_id = :userId AND ea.category_id = :sourceCategoryId
                """.trimIndent()
            )
            .param("userId", userId)
            .param("sourceCategoryId", sourceCategoryId)
            .query(UUID::class.java)
            .list()
        jdbcClient
            .sql(
                """
                UPDATE expense_allocations target
                SET amount = target.amount + source.amount
                FROM expense_allocations source
                JOIN transactions t ON t.id = source.transaction_id
                WHERE target.transaction_id = source.transaction_id
                  AND target.category_id = :targetCategoryId
                  AND source.category_id = :sourceCategoryId
                  AND t.user_id = :userId
                """.trimIndent()
            )
            .param("targetCategoryId", targetCategoryId)
            .param("sourceCategoryId", sourceCategoryId)
            .param("userId", userId)
            .update()
        jdbcClient
            .sql(
                """
                DELETE FROM expense_allocations source
                USING transactions t, expense_allocations target
                WHERE t.id = source.transaction_id
                  AND target.transaction_id = source.transaction_id
                  AND target.category_id = :targetCategoryId
                  AND source.category_id = :sourceCategoryId
                  AND t.user_id = :userId
                """.trimIndent()
            )
            .param("targetCategoryId", targetCategoryId)
            .param("sourceCategoryId", sourceCategoryId)
            .param("userId", userId)
            .update()
        jdbcClient
            .sql(
                """
                UPDATE expense_allocations ea
                SET category_id = :targetCategoryId
                FROM transactions t
                WHERE t.id = ea.transaction_id
                  AND t.user_id = :userId
                  AND ea.category_id = :sourceCategoryId
                """.trimIndent()
            )
            .param("targetCategoryId", targetCategoryId)
            .param("userId", userId)
            .param("sourceCategoryId", sourceCategoryId)
            .update()
        if (affectedTransactionIds.isNotEmpty()) {
            jdbcClient
                .sql(
                    """
                    UPDATE transactions t
                    SET category_id = CASE
                        WHEN (SELECT COUNT(*) FROM expense_allocations ea WHERE ea.transaction_id = t.id) = 1
                        THEN (SELECT ea.category_id FROM expense_allocations ea WHERE ea.transaction_id = t.id)
                        ELSE NULL
                    END,
                    updated_at = now()
                    WHERE t.id IN (:transactionIds) AND t.user_id = :userId
                    """.trimIndent()
                )
                .param("transactionIds", affectedTransactionIds)
                .param("userId", userId)
                .update()
        }
    }
}
