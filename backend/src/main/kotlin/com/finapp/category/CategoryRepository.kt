package com.finapp.category

import java.util.UUID
import org.springframework.data.jdbc.repository.query.Modifying
import org.springframework.data.jdbc.repository.query.Query
import org.springframework.data.repository.ListCrudRepository

interface CategoryRepository : ListCrudRepository<CategoryEntity, UUID> {
    @Query("SELECT * FROM categories WHERE user_id = :userId ORDER BY type ASC, is_system ASC, name ASC")
    fun findAllByUserId(userId: UUID): List<CategoryEntity>

    @Query(
        "SELECT * FROM categories WHERE user_id = :userId AND type = :type ORDER BY is_system ASC, name ASC"
    )
    fun findAllByUserIdAndType(userId: UUID, type: CategoryType): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id AND user_id = :userId")
    fun findByIdAndUserId(id: UUID, userId: UUID): CategoryEntity?

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM categories
            WHERE user_id = :userId AND type = :type AND LOWER(name) = LOWER(:name)
        )
        """
    )
    fun existsByUserIdAndTypeAndNameIgnoreCase(userId: UUID, type: CategoryType, name: String): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM categories
            WHERE user_id = :userId AND type = :type AND LOWER(name) = LOWER(:name) AND id <> :excludeId
        )
        """
    )
    fun existsByUserIdAndTypeAndNameIgnoreCaseExcludingId(
        userId: UUID,
        type: CategoryType,
        name: String,
        excludeId: UUID
    ): Boolean

    @Query(
        """
                SELECT EXISTS(
                    SELECT 1 FROM transactions WHERE user_id = :userId AND category_id = :categoryId
                ) OR EXISTS(
                    SELECT 1 FROM expense_allocations ea
                    JOIN transactions t ON t.id = ea.transaction_id
                    WHERE t.user_id = :userId AND ea.category_id = :categoryId
                )
        """
    )
    fun hasTransactions(userId: UUID, categoryId: UUID): Boolean

    @Modifying
    @Query(
        """
        UPDATE transactions
        SET category_id = :targetCategoryId, updated_at = now()
        WHERE user_id = :userId AND category_id = :sourceCategoryId
        """
    )
    fun reassignTransactions(userId: UUID, sourceCategoryId: UUID, targetCategoryId: UUID): Int

    @Modifying
    @Query(
        """
        UPDATE category_rules
        SET category_id = :targetCategoryId
        WHERE user_id = :userId AND category_id = :sourceCategoryId
        """
    )
    fun reassignRules(userId: UUID, sourceCategoryId: UUID, targetCategoryId: UUID): Int

    @Modifying
    @Query("DELETE FROM categories WHERE id = :id AND user_id = :userId")
    fun deleteByIdAndUserId(id: UUID, userId: UUID): Int
}
