package com.finapp.category

import com.finapp.common.BadRequestException
import com.finapp.common.NotFoundException
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CategoryRuleService(
    private val categoryRepository: CategoryRepository,
    private val categoryRuleRepository: CategoryRuleRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate
) {
    fun getRules(userId: UUID): List<CategoryRuleDto> = categoryRuleRepository.findAllDtosByUserId(userId)

    @Transactional
    fun createRule(userId: UUID, request: CreateCategoryRuleRequest): CategoryRuleDto {
        val category = requireCategoryForRule(userId, request.categoryId, request.direction)
        val rule =
            CategoryRuleEntity(
                id = UUID.randomUUID(),
                userId = userId,
                categoryId = category.id,
                keyword = request.keyword.trim(),
                direction = request.direction,
                priority = request.priority,
                createdAt = Instant.now()
            )
        val inserted = jdbcAggregateTemplate.insert(rule)
        return CategoryRuleDto(
            id = inserted.id,
            categoryId = inserted.categoryId,
            categoryName = category.name,
            keyword = inserted.keyword,
            direction = inserted.direction,
            priority = inserted.priority
        )
    }

    @Transactional
    fun updateRule(userId: UUID, ruleId: UUID, request: UpdateCategoryRuleRequest): CategoryRuleDto {
        val existing =
            categoryRuleRepository.findByIdAndUserId(ruleId, userId)
                ?: throw NotFoundException("Правило автокатегоризации не найдено")
        val category = requireCategoryForRule(userId, request.categoryId, request.direction)
        val updated =
            categoryRuleRepository.save(
                existing.copy(
                    categoryId = category.id,
                    keyword = request.keyword.trim(),
                    direction = request.direction,
                    priority = request.priority
                )
            )
        return CategoryRuleDto(
            id = updated.id,
            categoryId = updated.categoryId,
            categoryName = category.name,
            keyword = updated.keyword,
            direction = updated.direction,
            priority = updated.priority
        )
    }

    @Transactional
    fun deleteRule(userId: UUID, ruleId: UUID) {
        val deleted = categoryRuleRepository.deleteByIdAndUserId(ruleId, userId)
        if (deleted == 0) {
            throw NotFoundException("Правило автокатегоризации не найдено")
        }
    }

    private fun requireCategoryForRule(userId: UUID, categoryId: UUID, direction: RuleDirection): CategoryEntity {
        val category =
            categoryRepository.findByIdAndUserId(categoryId, userId)
                ?: throw NotFoundException("Категория не найдена")
        if (category.type.name != direction.name) {
            throw BadRequestException("Направление правила должно совпадать с типом категории")
        }
        return category
    }
}

data class CreateCategoryRuleRequest(
    val categoryId: UUID,
    @field:NotBlank(message = "ключевое слово не должно быть пустым")
    @field:Size(max = 120, message = "ключевое слово не должно превышать 120 символов")
    val keyword: String,
    val direction: RuleDirection,
    val priority: Int = CategoryRuleEntity.DEFAULT_PRIORITY
)

data class UpdateCategoryRuleRequest(
    val categoryId: UUID,
    @field:NotBlank(message = "ключевое слово не должно быть пустым")
    @field:Size(max = 120, message = "ключевое слово не должно превышать 120 символов")
    val keyword: String,
    val direction: RuleDirection,
    val priority: Int = CategoryRuleEntity.DEFAULT_PRIORITY
)

data class CategoryRuleDto(
    val id: UUID,
    val categoryId: UUID,
    val categoryName: String,
    val keyword: String,
    val direction: RuleDirection,
    val priority: Int
)
