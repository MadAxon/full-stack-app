package com.finapp.feature.budgets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.BudgetsResponse
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRequest
import com.finapp.core.network.dto.CategoryRuleDto
import com.finapp.core.network.dto.CategoryRuleRequest
import com.finapp.core.network.dto.UpdateCategoryRequest
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Suppress("TooManyFunctions")
@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsViewModel(
    private val repository: BudgetsRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {
    private val selectedMonth = MutableStateFlow(YearMonth.now())
    private val reloadTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _uiState = MutableStateFlow(BudgetsUiState())
    val uiState: StateFlow<BudgetsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<BudgetsEffect>(Channel.BUFFERED)
    val effects: Flow<BudgetsEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(
                preferencesRepository.preferencesFlow
                    .map { it.authToken to it.serverUrl }
                    .distinctUntilChanged(),
                selectedMonth,
                reloadTrigger.onStart { emit(Unit) }
            ) { (token, _), month, _ -> token to month }
                .flatMapLatest { (token, month) ->
                    flow {
                        if (token.isNullOrBlank()) {
                            emit(BudgetsUiState(selectedMonth = month, content = BudgetsContentState.EmptySession))
                            return@flow
                        }
                        val keepReady =
                            _uiState.value.content is BudgetsContentState.Ready && _uiState.value.selectedMonth == month
                        _uiState.update {
                            it.copy(
                                selectedMonth = month,
                                isRefreshing = keepReady,
                                content = if (keepReady) it.content else BudgetsContentState.Loading
                            )
                        }
                        val budgets = repository.getBudgets(month)
                        val categories = repository.getCategories()
                        val rules = repository.getRules()
                        val error = sequenceOf(budgets, categories, rules).firstOrNull { it is ApiResult.Error }
                        if (error is ApiResult.Error) {
                            emit(
                                BudgetsUiState(
                                    selectedMonth = month,
                                    selectedTab = _uiState.value.selectedTab,
                                    content = BudgetsContentState.Error(error.toUiText(), error.isNetworkError)
                                )
                            )
                        } else {
                            val budgetData = (budgets as ApiResult.Success<BudgetsResponse>).value
                            val categoryData = (categories as ApiResult.Success<List<CategoryDto>>).value
                            val ruleData = (rules as ApiResult.Success<List<CategoryRuleDto>>).value
                            emit(
                                _uiState.value.copy(
                                    selectedMonth = month,
                                    isRefreshing = false,
                                    content = BudgetsContentState.Ready(
                                        totalLimit = budgetData.totalLimit,
                                        totalSpent = budgetData.totalSpent,
                                        budgetItems = budgetData.items.map { item ->
                                            val percent = BigDecimal.valueOf(item.percentUsed)
                                            BudgetItemUi(
                                                categoryId = item.categoryId,
                                                categoryName = item.categoryName,
                                                color = item.color,
                                                icon = item.icon,
                                                monthlyLimit = item.monthlyLimit,
                                                spent = item.spent,
                                                remaining = item.remaining,
                                                percentUsed = percent,
                                                status = budgetStatus(percent)
                                            )
                                        },
                                        categories = categoryData,
                                        rules = ruleData
                                    )
                                )
                            )
                        }
                    }
                }
                .collect { state -> _uiState.value = state }
        }
    }

    fun onRefresh() {
        reloadTrigger.tryEmit(Unit)
    }

    fun onSelectMonth(month: YearMonth) {
        selectedMonth.value = month
    }

    fun onSelectTab(tab: BudgetsTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun onEditBudget(categoryId: String) {
        val category = (_uiState.value.content as? BudgetsContentState.Ready)
            ?.categories?.firstOrNull { it.id == categoryId } ?: return
        _uiState.update { it.copy(editingCategory = category, isCategoryEditorVisible = false) }
    }

    fun onSaveBudget(categoryId: String, limitText: String) {
        val limit = if (limitText.isBlank()) null else parseMoney(limitText)
        if (limitText.isNotBlank() && (limit == null || limit <= BigDecimal.ZERO)) {
            showMessage(UiText.Resource(R.string.budget_invalid_limit))
            return
        }
        submit {
            when (val result = repository.updateCategoryLimit(categoryId, limit)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(editingCategory = null) }
                    showMessage(UiText.Resource(R.string.budget_limit_updated))
                    reloadTrigger.tryEmit(Unit)
                }
                is ApiResult.Error -> showMessage(result.toUiText())
            }
        }
    }

    fun onDismissBudgetEditor() {
        _uiState.update { it.copy(editingCategory = null) }
    }

    fun onCreateCategoryClick(type: String) {
        _uiState.update {
            it.copy(isCategoryEditorVisible = true, editingCategory = null, newCategoryType = type)
        }
    }

    fun onEditCategoryClick(category: CategoryDto) {
        _uiState.update { it.copy(isCategoryEditorVisible = true, editingCategory = category) }
    }

    fun onDismissCategoryEditor() {
        _uiState.update { it.copy(isCategoryEditorVisible = false, editingCategory = null) }
    }

    fun onSaveCategory(name: String, type: String, color: String, icon: String, limitText: String) {
        val normalizedName = name.trim()
        val normalizedColor = color.trim()
        val normalizedIcon = icon.trim()
        val limit = if (limitText.isBlank()) null else parseMoney(limitText)
        if (normalizedName.isBlank() || normalizedColor.isBlank() || normalizedIcon.isBlank()) {
            showMessage(UiText.Resource(R.string.budgets_category_fields_required))
            return
        }
        if (type == CATEGORY_INCOME && limit != null) {
            showMessage(UiText.Resource(R.string.budgets_income_limit_forbidden))
            return
        }
        if (limitText.isNotBlank() && (limit == null || limit <= BigDecimal.ZERO)) {
            showMessage(UiText.Resource(R.string.budget_invalid_limit))
            return
        }
        val existing = _uiState.value.editingCategory
        val request = UpdateCategoryRequest(
            name = if (existing?.isSystem == true) existing.name else normalizedName,
            color = normalizedColor,
            icon = normalizedIcon,
            monthlyLimit = limit
        )
        submit {
            val result = if (existing == null) {
                repository.createCategory(CategoryRequest(normalizedName, type, normalizedColor, normalizedIcon, limit))
            } else {
                repository.updateCategory(existing.id, request)
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isCategoryEditorVisible = false, editingCategory = null) }
                    showMessage(UiText.Resource(R.string.budgets_category_saved))
                    reloadTrigger.tryEmit(Unit)
                }
                is ApiResult.Error -> showMessage(result.toUiText())
            }
        }
    }

    fun onRequestDeleteCategory(category: CategoryDto) {
        _uiState.update { it.copy(pendingDeleteCategory = category, deleteRequiresReassignment = false) }
    }

    fun onCancelDeleteCategory() {
        _uiState.update { it.copy(pendingDeleteCategory = null, deleteRequiresReassignment = false) }
    }

    fun onConfirmDeleteCategory(reassignToCategoryId: String? = null) {
        val category = _uiState.value.pendingDeleteCategory ?: return
        submit {
            when (val result = repository.deleteCategory(category.id, reassignToCategoryId)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(pendingDeleteCategory = null, deleteRequiresReassignment = false) }
                    showMessage(UiText.Resource(R.string.budgets_category_deleted))
                    reloadTrigger.tryEmit(Unit)
                }
                is ApiResult.Error -> {
                    if (result.code == CATEGORY_IN_USE && reassignToCategoryId == null) {
                        _uiState.update { it.copy(deleteRequiresReassignment = true) }
                    } else {
                        showMessage(result.toUiText())
                    }
                }
            }
        }
    }

    fun onCreateRuleClick() {
        _uiState.update { it.copy(isRuleEditorVisible = true, editingRule = null) }
    }

    fun onEditRuleClick(rule: CategoryRuleDto) {
        _uiState.update { it.copy(isRuleEditorVisible = true, editingRule = rule) }
    }

    fun onDismissRuleEditor() {
        _uiState.update { it.copy(isRuleEditorVisible = false, editingRule = null) }
    }

    fun onSaveRule(keyword: String, direction: String, categoryId: String, priorityText: String) {
        val normalizedKeyword = keyword.trim()
        val priority = priorityText.trim().toIntOrNull()
        if (normalizedKeyword.isBlank() || categoryId.isBlank() || priority == null) {
            showMessage(UiText.Resource(R.string.budgets_rule_fields_required))
            return
        }
        val categories = (_uiState.value.content as? BudgetsContentState.Ready)?.categories.orEmpty()
        val category = categories.firstOrNull { it.id == categoryId }
        if (category == null || category.type != direction) {
            showMessage(UiText.Resource(R.string.budgets_rule_category_type_mismatch))
            return
        }
        val request = CategoryRuleRequest(categoryId, normalizedKeyword, direction, priority)
        val existing = _uiState.value.editingRule
        submit {
            val result = if (existing == null) {
                repository.createRule(request)
            } else {
                repository.updateRule(existing.id, request)
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isRuleEditorVisible = false, editingRule = null) }
                    showMessage(UiText.Resource(R.string.budgets_rule_saved))
                    reloadTrigger.tryEmit(Unit)
                }
                is ApiResult.Error -> showMessage(result.toUiText())
            }
        }
    }

    fun onDeleteRule(ruleId: String) {
        submit {
            when (val result = repository.deleteRule(ruleId)) {
                is ApiResult.Success -> {
                    showMessage(UiText.Resource(R.string.budgets_rule_deleted))
                    reloadTrigger.tryEmit(Unit)
                }
                is ApiResult.Error -> showMessage(result.toUiText())
            }
        }
    }

    fun onOpenSettingsClick() {
        viewModelScope.launch { _effects.send(BudgetsEffect.NavigateToSettings) }
    }

    private fun submit(block: suspend () -> Unit) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true) }
            try {
                block()
            } finally {
                _uiState.update { it.copy(isSubmitting = false) }
            }
        }
    }

    private fun showMessage(message: UiText) {
        viewModelScope.launch { _effects.send(BudgetsEffect.ShowSnackbar(message)) }
    }

    private fun ApiResult.Error.toUiText(): UiText = when {
        isNetworkError -> UiText.Resource(R.string.budget_network_error)
        message.isNotBlank() -> UiText.Dynamic(message)
        else -> UiText.Resource(R.string.budget_unexpected_error)
    }

    private fun parseMoney(value: String): BigDecimal? = runCatching {
        value.trim().replace(',', '.').toBigDecimal().setScale(2, RoundingMode.HALF_UP)
    }.getOrNull()

    private companion object {
        const val CATEGORY_IN_USE = "CATEGORY_IN_USE"
    }
}

internal fun budgetStatus(percentUsed: BigDecimal): BudgetStatus = when {
    percentUsed < BigDecimal("80.0") -> BudgetStatus.OK
    percentUsed <= BigDecimal("100.0") -> BudgetStatus.WARNING
    else -> BudgetStatus.EXCEEDED
}
