package com.finapp.category

import com.finapp.common.BadRequestException
import com.finapp.common.ConflictException
import com.finapp.common.NotFoundException
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID
import org.springframework.dao.DuplicateKeyException
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CategoryService(
    private val categoryRepository: CategoryRepository,
    private val allocationRepository: CategoryAllocationRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate
) {
    fun getCategories(userId: UUID, type: CategoryType?): List<CategoryDto> {
        val entities =
            if (type == null) {
                categoryRepository.findAllByUserId(userId)
            } else {
                categoryRepository.findAllByUserIdAndType(userId, type)
            }
        return entities.map { CategoryDto.from(it) }
    }

    @Transactional
    fun createCategory(userId: UUID, request: CreateCategoryRequest): CategoryDto {
        val trimmedName = request.name.trim()
        val normalizedLimit = normalizeMonthlyLimit(request.type, request.monthlyLimit)
        if (categoryRepository.existsByUserIdAndTypeAndNameIgnoreCase(userId, request.type, trimmedName)) {
            throw categoryNameConflict()
        }
        val entity =
            CategoryEntity(
                id = UUID.randomUUID(),
                userId = userId,
                name = trimmedName,
                type = request.type,
                color = request.color.trim(),
                icon = request.icon.trim(),
                isSystem = false,
                monthlyLimit = normalizedLimit,
                createdAt = Instant.now()
            )
        return CategoryDto.from(saveHandlingDuplicateName { jdbcAggregateTemplate.insert(entity) })
    }

    @Transactional
    fun updateCategory(userId: UUID, categoryId: UUID, request: UpdateCategoryRequest): CategoryDto {
        val existing = requireCategory(userId, categoryId)
        val trimmedName = request.name.trim()
        if (existing.isSystem && trimmedName != existing.name) {
            throw BadRequestException("Системную категорию нельзя переименовать")
        }
        val normalizedLimit = normalizeMonthlyLimit(existing.type, request.monthlyLimit)
        if (categoryRepository.existsByUserIdAndTypeAndNameIgnoreCaseExcludingId(
                userId,
                existing.type,
                trimmedName,
                categoryId
            )
        ) {
            throw categoryNameConflict()
        }
        val updated =
            saveHandlingDuplicateName {
                categoryRepository.save(
                    existing.copy(
                        name = trimmedName,
                        color = request.color.trim(),
                        icon = request.icon.trim(),
                        monthlyLimit = normalizedLimit
                    )
                )
            }
        return CategoryDto.from(updated)
    }

    @Transactional
    fun updateCategoryBudget(userId: UUID, categoryId: UUID, request: UpdateCategoryBudgetRequest): CategoryDto {
        val existing = requireCategory(userId, categoryId)
        val normalizedLimit = normalizeMonthlyLimit(existing.type, request.monthlyLimit)
        return CategoryDto.from(categoryRepository.save(existing.copy(monthlyLimit = normalizedLimit)))
    }

    @Transactional
    fun deleteCategory(userId: UUID, categoryId: UUID, reassignToCategoryId: UUID?) {
        val existing = requireCategory(userId, categoryId)
        if (existing.isSystem) {
            throw ConflictException(
                message = "Системную категорию нельзя удалить",
                code = "SYSTEM_CATEGORY_PROTECTED"
            )
        }
        if (reassignToCategoryId == null) {
            if (categoryRepository.hasTransactions(userId, categoryId)) {
                throw ConflictException(
                    message = "Категория используется в операциях; укажите категорию для переноса",
                    code = "CATEGORY_IN_USE"
                )
            }
            categoryRepository.deleteByIdAndUserId(categoryId, userId)
            return
        }
        val target = resolveReassignmentTarget(userId, existing, reassignToCategoryId)
        categoryRepository.reassignTransactions(userId, categoryId, target.id)
        allocationRepository.reassignAllocations(userId, categoryId, target.id)
        categoryRepository.reassignRules(userId, categoryId, target.id)
        categoryRepository.deleteByIdAndUserId(categoryId, userId)
    }

    private fun requireCategory(
        userId: UUID,
        categoryId: UUID,
        notFoundMessage: String = "Категория не найдена"
    ): CategoryEntity = categoryRepository.findByIdAndUserId(categoryId, userId)
        ?: throw NotFoundException(notFoundMessage)

    private fun resolveReassignmentTarget(
        userId: UUID,
        source: CategoryEntity,
        reassignToCategoryId: UUID
    ): CategoryEntity {
        if (reassignToCategoryId == source.id) {
            throw BadRequestException("Нельзя перенести операции в удаляемую категорию")
        }
        val target = requireCategory(userId, reassignToCategoryId, "Целевая категория не найдена")
        if (target.type != source.type) {
            throw BadRequestException("Тип целевой категории должен совпадать с типом удаляемой категории")
        }
        return target
    }

    private fun normalizeMonthlyLimit(type: CategoryType, monthlyLimit: BigDecimal?): BigDecimal? {
        if (monthlyLimit == null) {
            return null
        }
        if (type != CategoryType.EXPENSE) {
            throw BadRequestException("Месячный лимит можно задать только для расходной категории")
        }
        if (monthlyLimit <= BigDecimal.ZERO) {
            throw BadRequestException("Месячный лимит должен быть больше 0")
        }
        return monthlyLimit.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
    }

    private fun saveHandlingDuplicateName(action: () -> CategoryEntity): CategoryEntity = try {
        action()
    } catch (ex: DuplicateKeyException) {
        throw categoryNameConflict(ex)
    }

    private fun categoryNameConflict(cause: Throwable? = null): ConflictException = ConflictException(
        message = "Категория с таким названием уже существует",
        code = "CATEGORY_NAME_ALREADY_EXISTS"
    ).apply { cause?.let { initCause(it) } }

    companion object {
        const val MONEY_SCALE = 2
    }
}

data class CreateCategoryRequest(
    @field:NotBlank(message = "название категории не должно быть пустым")
    @field:Size(max = 80, message = "название категории не должно превышать 80 символов")
    val name: String,
    val type: CategoryType,
    @field:NotBlank(message = "цвет не должен быть пустым")
    @field:Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "цвет должен быть в формате #RRGGBB")
    val color: String,
    @field:NotBlank(message = "иконка не должна быть пустой")
    @field:Size(max = 50, message = "идентификатор иконки не должен превышать 50 символов")
    val icon: String,
    val monthlyLimit: BigDecimal? = null
)

data class UpdateCategoryRequest(
    @field:NotBlank(message = "название категории не должно быть пустым")
    @field:Size(max = 80, message = "название категории не должно превышать 80 символов")
    val name: String,
    @field:NotBlank(message = "цвет не должен быть пустым")
    @field:Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "цвет должен быть в формате #RRGGBB")
    val color: String,
    @field:NotBlank(message = "иконка не должна быть пустой")
    @field:Size(max = 50, message = "идентификатор иконки не должен превышать 50 символов")
    val icon: String,
    val monthlyLimit: BigDecimal? = null
)

data class UpdateCategoryBudgetRequest(val monthlyLimit: BigDecimal? = null)

data class CategoryDto(
    val id: UUID,
    val name: String,
    val type: CategoryType,
    val color: String,
    val icon: String,
    val isSystem: Boolean,
    val monthlyLimit: BigDecimal?
) {
    companion object {
        fun from(entity: CategoryEntity): CategoryDto = CategoryDto(
            id = entity.id,
            name = entity.name,
            type = entity.type,
            color = entity.color,
            icon = entity.icon,
            isSystem = entity.isSystem,
            monthlyLimit = entity.monthlyLimit?.setScale(CategoryService.MONEY_SCALE, RoundingMode.HALF_UP)
        )
    }
}
