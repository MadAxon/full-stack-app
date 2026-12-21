package com.finapp.feature.budgets

import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRuleDto
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import java.time.YearMonth

enum class BudgetStatus {
    OK,
    WARNING,
    EXCEEDED
}

enum class BudgetsTab {
    BUDGETS,
    CATEGORIES,
    RULES
}

data class BudgetItemUi(
    val categoryId: String,
    val categoryName: String,
    val color: String,
    val icon: String,
    val monthlyLimit: BigDecimal,
    val spent: BigDecimal,
    val remaining: BigDecimal,
    val percentUsed: BigDecimal,
    val status: BudgetStatus
)

sealed interface BudgetsContentState {
    data object Loading : BudgetsContentState
    data object EmptySession : BudgetsContentState
    data class Error(val message: UiText, val isNetworkError: Boolean) : BudgetsContentState

    data class Ready(
        val totalLimit: BigDecimal,
        val totalSpent: BigDecimal,
        val budgetItems: List<BudgetItemUi>,
        val categories: List<CategoryDto>,
        val rules: List<CategoryRuleDto>
    ) : BudgetsContentState
}

data class BudgetsUiState(
    val selectedMonth: YearMonth = YearMonth.now(),
    val selectedTab: BudgetsTab = BudgetsTab.BUDGETS,
    val content: BudgetsContentState = BudgetsContentState.Loading,
    val isRefreshing: Boolean = false,
    val isSubmitting: Boolean = false,
    val isCategoryEditorVisible: Boolean = false,
    val editingCategory: CategoryDto? = null,
    val newCategoryType: String = CATEGORY_EXPENSE,
    val pendingDeleteCategory: CategoryDto? = null,
    val deleteRequiresReassignment: Boolean = false,
    val isRuleEditorVisible: Boolean = false,
    val editingRule: CategoryRuleDto? = null
)

sealed interface BudgetsEffect {
    data class ShowSnackbar(val message: UiText) : BudgetsEffect
    data object NavigateToSettings : BudgetsEffect
}

internal const val CATEGORY_INCOME = "INCOME"
internal const val CATEGORY_EXPENSE = "EXPENSE"
