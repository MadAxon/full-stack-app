package com.finapp.account

import java.util.UUID
import org.springframework.data.jdbc.repository.query.Modifying
import org.springframework.data.jdbc.repository.query.Query
import org.springframework.data.repository.ListCrudRepository

interface AccountRepository : ListCrudRepository<AccountEntity, UUID> {
    @Query("SELECT * FROM accounts WHERE user_id = :userId ORDER BY created_at ASC, name ASC")
    fun findAllByUserId(userId: UUID): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id AND user_id = :userId")
    fun findByIdAndUserId(id: UUID, userId: UUID): AccountEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM accounts WHERE user_id = :userId AND LOWER(name) = LOWER(:name))")
    fun existsByUserIdAndNameIgnoreCase(userId: UUID, name: String): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM accounts
            WHERE user_id = :userId AND LOWER(name) = LOWER(:name) AND id <> :excludeId
        )
        """
    )
    fun existsByUserIdAndNameIgnoreCaseExcludingId(userId: UUID, name: String, excludeId: UUID): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM transactions
            WHERE user_id = :userId AND (account_id = :accountId OR target_account_id = :accountId)
        )
        """
    )
    fun hasTransactions(userId: UUID, accountId: UUID): Boolean

    @Modifying
    @Query("UPDATE accounts SET name = :name, type = :type WHERE id = :id AND user_id = :userId")
    fun updateNameAndType(id: UUID, userId: UUID, name: String, type: AccountType): Int

    @Modifying
    @Query("DELETE FROM accounts WHERE id = :id AND user_id = :userId")
    fun deleteByIdAndUserId(id: UUID, userId: UUID): Int
}
