package com.finapp.feature.transactions

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.ExpenseAllocationRequest
import com.finapp.core.network.dto.TransactionDto
import com.finapp.core.network.dto.TransactionRequest
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val PAGE_SIZE = TransactionQuery.DEFAULT_TRANSACTION_PAGE_SIZE

data class TransactionFilters(
    val accountId: String? = null,
    val categoryId: String? = null,
    val type: String? = null,
    val dateFrom: String = "",
    val dateTo: String = "",
    val search: String = ""
)

data class TransactionAllocationEditorState(val categoryId: String = "", val amount: String = "")

data class TransactionEditorState(
    val id: String? = null,
    val type: String = TransactionType.EXPENSE,
    val amount: String = "",
    val accountId: String = "",
    val targetAccountId: String = "",
    val categoryId: String = "",
    val allocations: List<TransactionAllocationEditorState> = listOf(TransactionAllocationEditorState()),
    val occurredOn: String = LocalDate.now().toString(),
    val description: String = ""
)

data class TransactionValidation(@StringRes val errorResource: Int? = null, val request: TransactionRequest? = null) {
    val isValid: Boolean get() = request != null
}

object TransactionType {
    const val INCOME = "INCOME"
    const val EXPENSE = "EXPENSE"
    const val TRANSFER = "TRANSFER"
    val values = listOf(INCOME, EXPENSE, TRANSFER)
}

object TransactionValidator {
    fun validate(editor: TransactionEditorState): TransactionValidation {
        val amount = parseAmount(editor.amount)
            ?: return TransactionValidation(R.string.transactions_error_amount_positive)
        if (amount <= BigDecimal.ZERO) return TransactionValidation(R.string.transactions_error_amount_positive)
        if (editor.type !in
            TransactionType.values
        ) {
            return TransactionValidation(R.string.transactions_error_type_invalid)
        }
        if (editor.accountId.isBlank()) return TransactionValidation(R.string.transactions_error_account_required)
        val date = runCatching { LocalDate.parse(editor.occurredOn) }.getOrNull()
            ?: return TransactionValidation(R.string.transactions_error_date_invalid)
        val classification = when (editor.type) {
            TransactionType.TRANSFER -> validateTransfer(editor)
            TransactionType.INCOME -> validateIncome(editor)
            else -> validateExpense(editor, amount)
        }
        classification.errorResource?.let { return TransactionValidation(it) }
        return TransactionValidation(
            request = TransactionRequest(
                type = editor.type,
                accountId = editor.accountId,
                categoryId = classification.categoryId,
                targetAccountId = editor.targetAccountId.takeIf { editor.type == TransactionType.TRANSFER },
                amount = amount,
                occurredOn = date.toString(),
                description = editor.description.trim(),
                allocations = classification.allocations
            )
        )
    }

    private fun validateTransfer(editor: TransactionEditorState): TransactionClassification = when {
        editor.targetAccountId.isBlank() -> TransactionClassification(R.string.transactions_error_target_required)
        editor.accountId == editor.targetAccountId ->
            TransactionClassification(R.string.transactions_error_transfer_accounts_different)
        else -> TransactionClassification()
    }

    private fun validateIncome(editor: TransactionEditorState): TransactionClassification =
        if (editor.categoryId.isBlank()) {
            TransactionClassification(R.string.transactions_error_category_required)
        } else {
            TransactionClassification(categoryId = editor.categoryId)
        }

    private fun validateExpense(editor: TransactionEditorState, amount: BigDecimal): TransactionClassification {
        if (editor.allocations.isEmpty()) {
            return TransactionClassification(R.string.transactions_error_allocation_required)
        }
        val validations = editor.allocations.map(::validateAllocation)
        val allocations = validations.mapNotNull { it.allocation }
        val duplicateCategories = allocations.map { it.categoryId }.distinct().size != allocations.size
        val total = allocations.fold(BigDecimal.ZERO) { sum, allocation -> sum + allocation.amount }
        val errorResource = validations.firstNotNullOfOrNull { it.errorResource }
            ?: when {
                duplicateCategories -> R.string.transactions_error_allocation_duplicate_category
                total.compareTo(amount) != 0 -> R.string.transactions_error_allocation_total
                else -> null
            }
        return if (errorResource != null) {
            TransactionClassification(errorResource)
        } else {
            TransactionClassification(allocations = allocations)
        }
    }

    private fun validateAllocation(editor: TransactionAllocationEditorState): AllocationValidation {
        if (editor.categoryId.isBlank()) {
            return AllocationValidation(errorResource = R.string.transactions_error_category_required)
        }
        val amount = parseAmount(editor.amount)
        if (amount == null || amount <= BigDecimal.ZERO) {
            return AllocationValidation(errorResource = R.string.transactions_error_allocation_amount_positive)
        }
        return AllocationValidation(allocation = ExpenseAllocationRequest(editor.categoryId, amount))
    }

    private fun parseAmount(value: String): BigDecimal? = runCatching {
        BigDecimal(value.trim().replace(',', '.')).setScale(2, RoundingMode.HALF_UP)
    }.getOrNull()
}

data class AllocationValidation(
    @StringRes val errorResource: Int? = null,
    val allocation: ExpenseAllocationRequest? = null
)

data class TransactionClassification(
    @StringRes val errorResource: Int? = null,
    val categoryId: String? = null,
    val allocations: List<ExpenseAllocationRequest>? = null
)

sealed interface TransactionsContentState {
    data object Loading : TransactionsContentState
    data object Empty : TransactionsContentState
    data class Error(val message: UiText, val isNetworkError: Boolean) : TransactionsContentState
    data class Ready(
        val items: List<TransactionDto>,
        val page: Int,
        val totalPages: Int,
        val isLoadingMore: Boolean = false,
        val appendError: UiText? = null
    ) : TransactionsContentState
}

data class TransactionsUiState(
    val filters: TransactionFilters = TransactionFilters(),
    val content: TransactionsContentState = TransactionsContentState.Loading,
    val accounts: List<AccountDto> = emptyList(),
    val categories: List<CategoryDto> = emptyList(),
    val editor: TransactionEditorState? = null,
    val validationError: UiText? = null,
    val isSaving: Boolean = false,
    val isDeleting: Boolean = false
)

sealed interface TransactionsEffect {
    data class ShowSnackbar(val message: UiText) : TransactionsEffect
    data object NavigateToSettings : TransactionsEffect
    data object NavigateToAccounts : TransactionsEffect
}

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("TooManyFunctions")
class TransactionsViewModel(
    private val repository: TransactionsRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {
    private val filters = MutableStateFlow(TransactionFilters())
    private val reloadTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _uiState = MutableStateFlow(TransactionsUiState(filters = filters.value))
    val uiState = _uiState.asStateFlow()
    private val _effects = Channel<TransactionsEffect>(Channel.BUFFERED)
    val effects: Flow<TransactionsEffect> = _effects.receiveAsFlow()
    private var paginationJob: Job? = null
    private var paginationGeneration = 0

    init {
        viewModelScope.launch {
            combine(
                preferencesRepository.preferencesFlow.distinctUntilChanged { old, new ->
                    old.authToken == new.authToken && old.serverUrl == new.serverUrl
                },
                filters,
                reloadTrigger.onStart { emit(Unit) }
            ) { preferences, selectedFilters, _ -> preferences.authToken to selectedFilters }
                .flatMapLatest { (token, selectedFilters) ->
                    flow {
                        paginationGeneration++
                        paginationJob?.cancel()
                        if (token.isNullOrBlank()) {
                            emit(
                                TransactionsUiState(filters = selectedFilters, content = TransactionsContentState.Empty)
                            )
                        } else {
                            _uiState.update {
                                it.copy(filters = selectedFilters, content = TransactionsContentState.Loading)
                            }
                            val listResult = repository.getTransactions(TransactionQuery(selectedFilters, 0, PAGE_SIZE))
                            val accountsResult = repository.getAccounts()
                            val categoriesResult = repository.getCategories(null)
                            val categories = (categoriesResult as? ApiResult.Success)?.value.orEmpty()
                            val content = when (listResult) {
                                is ApiResult.Success -> {
                                    val items = deduplicate(listResult.value.items)
                                    if (items.isEmpty()) {
                                        TransactionsContentState.Empty
                                    } else {
                                        TransactionsContentState.Ready(
                                            items = items,
                                            page = listResult.value.page,
                                            totalPages = listResult.value.totalPages
                                        )
                                    }
                                }
                                is ApiResult.Error -> TransactionsContentState.Error(
                                    message = listResult.toUiText(),
                                    isNetworkError = listResult.isNetworkError
                                )
                            }
                            emit(
                                _uiState.value.copy(
                                    filters = selectedFilters,
                                    accounts = (accountsResult as? ApiResult.Success)?.value.orEmpty(),
                                    categories = categories,
                                    content = content
                                )
                            )
                        }
                    }
                }
                .collect { _uiState.value = it }
        }
    }

    fun onInitialAccountId(accountId: String?) {
        if (!accountId.isNullOrBlank() && filters.value.accountId != accountId) {
            onSelectAccount(accountId)
        }
    }

    fun onInitialReportFilter(categoryId: String?, monthValue: String?) {
        if (categoryId.isNullOrBlank() || monthValue.isNullOrBlank()) return
        val selectedMonth = runCatching { YearMonth.parse(monthValue) }.getOrNull() ?: return
        onFiltersChanged(
            filters.value.copy(
                categoryId = categoryId,
                dateFrom = selectedMonth.atDay(1).toString(),
                dateTo = selectedMonth.atEndOfMonth().toString()
            )
        )
    }

    fun onRefresh() {
        paginationGeneration++
        paginationJob?.cancel()
        reloadTrigger.tryEmit(Unit)
    }

    fun onRetryClick() = onRefresh()

    fun onOpenSettingsClick() {
        viewModelScope.launch { _effects.send(TransactionsEffect.NavigateToSettings) }
    }

    fun onBackToAccountsClick() {
        viewModelScope.launch { _effects.send(TransactionsEffect.NavigateToAccounts) }
    }

    fun onFiltersChanged(newFilters: TransactionFilters) {
        if (filters.value != newFilters) {
            paginationGeneration++
            paginationJob?.cancel()
            filters.value = newFilters
        }
    }

    fun onSelectType(type: String?) = onFiltersChanged(filters.value.copy(type = type, categoryId = null))
    fun onSearchChanged(value: String) = onFiltersChanged(filters.value.copy(search = value))
    fun onSelectAccount(accountId: String?) = onFiltersChanged(filters.value.copy(accountId = accountId))
    fun onSelectCategory(categoryId: String?) = onFiltersChanged(filters.value.copy(categoryId = categoryId))
    fun onSelectDateRange(dateFrom: String, dateTo: String) =
        onFiltersChanged(filters.value.copy(dateFrom = dateFrom, dateTo = dateTo))

    fun onLoadNextPage() {
        val ready = _uiState.value.content as? TransactionsContentState.Ready ?: return
        if (paginationJob?.isActive == true || ready.page + 1 >= ready.totalPages || ready.isLoadingMore) return
        val requestedFilters = filters.value
        val nextPage = ready.page + 1
        val generation = ++paginationGeneration
        _uiState.update { it.copy(content = ready.copy(isLoadingMore = true, appendError = null)) }
        paginationJob = viewModelScope.launch {
            when (val result = repository.getTransactions(TransactionQuery(requestedFilters, nextPage, PAGE_SIZE))) {
                is ApiResult.Success -> {
                    val current = _uiState.value.content as? TransactionsContentState.Ready
                    if (current != null && filters.value == requestedFilters && paginationGeneration == generation) {
                        val items = deduplicate(current.items + result.value.items)
                        _uiState.update {
                            it.copy(
                                content = if (items.isEmpty()) {
                                    TransactionsContentState.Empty
                                } else {
                                    TransactionsContentState.Ready(items, result.value.page, result.value.totalPages)
                                }
                            )
                        }
                    }
                }
                is ApiResult.Error -> _uiState.update {
                    val current = it.content as? TransactionsContentState.Ready
                    if (current == null || filters.value != requestedFilters || paginationGeneration != generation) {
                        it
                    } else {
                        it.copy(content = current.copy(isLoadingMore = false, appendError = result.toUiText()))
                    }
                }
            }
        }
    }

    fun onOpenCreateEditor() {
        val selectedType = filters.value.type ?: TransactionType.EXPENSE
        _uiState.update {
            it.copy(
                editor = TransactionEditorState(type = selectedType, accountId = filters.value.accountId.orEmpty()),
                validationError = null
            )
        }
    }

    fun onOpenEditEditor(transaction: TransactionDto) {
        _uiState.update {
            it.copy(
                editor = TransactionEditorState(
                    id = transaction.id,
                    type = transaction.type,
                    amount = transaction.amount.toPlainString(),
                    accountId = transaction.accountId,
                    targetAccountId = transaction.targetAccountId.orEmpty(),
                    categoryId = transaction.categoryId.orEmpty(),
                    allocations = if (transaction.type == TransactionType.EXPENSE) {
                        transaction.allocations.orEmpty().map { allocation ->
                            TransactionAllocationEditorState(allocation.categoryId, allocation.amount.toPlainString())
                        }.ifEmpty {
                            listOfNotNull(
                                transaction.categoryId?.let {
                                    TransactionAllocationEditorState(it, transaction.amount.toPlainString())
                                }
                            ).ifEmpty { listOf(TransactionAllocationEditorState()) }
                        }
                    } else {
                        emptyList()
                    },
                    occurredOn = transaction.occurredOn,
                    description = transaction.description
                ),
                validationError = null
            )
        }
    }

    fun onEditorChanged(editor: TransactionEditorState) {
        _uiState.update { it.copy(editor = editor, validationError = null) }
    }

    fun onCloseEditor() {
        _uiState.update { it.copy(editor = null, validationError = null) }
    }

    fun onSaveEditor() {
        val state = _uiState.value
        val editor = state.editor ?: return
        if (state.isSaving) return
        val validation = TransactionValidator.validate(editor)
        if (!validation.isValid) {
            _uiState.update { it.copy(validationError = UiText.Resource(validation.errorResource!!)) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            val request = validation.request!!
            val result = if (editor.id == null) {
                repository.createTransaction(request)
            } else {
                repository.updateTransaction(editor.id, request)
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSaving = false, editor = null) }
                    _effects.send(TransactionsEffect.ShowSnackbar(UiText.Resource(R.string.transactions_saved)))
                    onRefresh()
                }
                is ApiResult.Error -> _uiState.update {
                    it.copy(isSaving = false, validationError = result.toUiText())
                }
            }
        }
    }

    fun onDeleteEditorTransaction() {
        val id = _uiState.value.editor?.id ?: return
        if (_uiState.value.isDeleting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeleting = true) }
            when (val result = repository.deleteTransaction(id)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(editor = null, isDeleting = false) }
                    _effects.send(TransactionsEffect.ShowSnackbar(UiText.Resource(R.string.transactions_deleted)))
                    onRefresh()
                }
                is ApiResult.Error -> _uiState.update {
                    it.copy(isDeleting = false, validationError = result.toUiText())
                }
            }
        }
    }

    private fun deduplicate(items: List<TransactionDto>): List<TransactionDto> = items.distinctBy { it.id }.sortedWith(
        compareByDescending<TransactionDto> { it.occurredOn }.thenByDescending { it.createdAt.orEmpty() }
    )
}

private fun ApiResult.Error.toUiText(): UiText = when {
    isNetworkError -> UiText.Resource(R.string.transactions_network_error)
    message.isNotBlank() -> UiText.Dynamic(message)
    else -> UiText.Resource(R.string.transactions_unexpected_error)
}
