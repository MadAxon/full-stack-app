package com.finapp.category

import jakarta.validation.Valid
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class CategoryController(
    private val categoryService: CategoryService,
    private val categoryRuleService: CategoryRuleService,
    private val budgetService: BudgetService
) {
    @GetMapping("/categories")
    fun getCategories(
        @AuthenticationPrincipal userId: UUID,
        @RequestParam(required = false) type: CategoryType?
    ): List<CategoryDto> = categoryService.getCategories(userId, type)

    @PostMapping("/categories")
    fun createCategory(
        @AuthenticationPrincipal userId: UUID,
        @Valid @RequestBody request: CreateCategoryRequest
    ): ResponseEntity<CategoryDto> =
        ResponseEntity.status(HttpStatus.CREATED).body(categoryService.createCategory(userId, request))

    @PutMapping("/categories/{id}")
    fun updateCategory(
        @AuthenticationPrincipal userId: UUID,
        @PathVariable id: UUID,
        @Valid @RequestBody request: UpdateCategoryRequest
    ): CategoryDto = categoryService.updateCategory(userId, id, request)

    @PutMapping("/categories/{id}/budget")
    fun updateCategoryBudget(
        @AuthenticationPrincipal userId: UUID,
        @PathVariable id: UUID,
        @Valid @RequestBody request: UpdateCategoryBudgetRequest
    ): CategoryDto = categoryService.updateCategoryBudget(userId, id, request)

    @DeleteMapping("/categories/{id}")
    fun deleteCategory(
        @AuthenticationPrincipal userId: UUID,
        @PathVariable id: UUID,
        @RequestParam(required = false) reassignToCategoryId: UUID?
    ): ResponseEntity<Void> {
        categoryService.deleteCategory(userId, id, reassignToCategoryId)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/budgets")
    fun getMonthlyBudget(
        @AuthenticationPrincipal userId: UUID,
        @RequestParam(required = false) month: String?,
        @RequestParam(defaultValue = "false") includeUnbudgeted: Boolean
    ): BudgetSummaryResponse = budgetService.getMonthlyBudget(userId, month, includeUnbudgeted)

    @GetMapping("/category-rules")
    fun getRules(@AuthenticationPrincipal userId: UUID): List<CategoryRuleDto> = categoryRuleService.getRules(userId)

    @PostMapping("/category-rules")
    fun createRule(
        @AuthenticationPrincipal userId: UUID,
        @Valid @RequestBody request: CreateCategoryRuleRequest
    ): ResponseEntity<CategoryRuleDto> =
        ResponseEntity.status(HttpStatus.CREATED).body(categoryRuleService.createRule(userId, request))

    @PutMapping("/category-rules/{id}")
    fun updateRule(
        @AuthenticationPrincipal userId: UUID,
        @PathVariable id: UUID,
        @Valid @RequestBody request: UpdateCategoryRuleRequest
    ): CategoryRuleDto = categoryRuleService.updateRule(userId, id, request)

    @DeleteMapping("/category-rules/{id}")
    fun deleteRule(@AuthenticationPrincipal userId: UUID, @PathVariable id: UUID): ResponseEntity<Void> {
        categoryRuleService.deleteRule(userId, id)
        return ResponseEntity.noContent().build()
    }
}
