package com.finapp.category

import java.util.UUID
import org.springframework.data.jdbc.repository.query.Modifying
import org.springframework.data.jdbc.repository.query.Query
import org.springframework.data.repository.ListCrudRepository

interface CategoryRuleRepository : ListCrudRepository<CategoryRuleEntity, UUID> {
    @Query(
        """
        SELECT r.id, r.category_id, c.name AS category_name, r.keyword, r.direction, r.priority
        FROM category_rules r
        JOIN categories c ON c.id = r.category_id AND c.user_id = r.user_id
        WHERE r.user_id = :userId
        ORDER BY r.priority ASC, r.created_at ASC
        """
    )
    fun findAllDtosByUserId(userId: UUID): List<CategoryRuleDto>

    @Query("SELECT * FROM category_rules WHERE id = :id AND user_id = :userId")
    fun findByIdAndUserId(id: UUID, userId: UUID): CategoryRuleEntity?

    @Modifying
    @Query("DELETE FROM category_rules WHERE id = :id AND user_id = :userId")
    fun deleteByIdAndUserId(id: UUID, userId: UUID): Int
}
