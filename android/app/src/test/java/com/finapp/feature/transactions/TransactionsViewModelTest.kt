package com.finapp.feature.transactions

import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.TransactionDto
import com.finapp.core.network.dto.TransactionRequest
import com.finapp.core.network.dto.TransactionsResponse
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionsMainDispatcherRule : TestWatcher() {
    private val dispatcher = StandardTestDispatcher()
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

private class FakePreferences(initialToken: String?) : AppPreferencesRepository {
    val state = MutableStateFlow(AppPreferences(authToken = initialToken))
    override val preferencesFlow: Flow<AppPreferences> = state
    override suspend fun updateServerUrl(serverUrl: String) = Unit
    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) = Unit
    override suspend fun clearAuthToken() = Unit
    override suspend fun clearSession() = Unit
}

private class FakeTransactionsRepository : TransactionsRepository {
    var queries = mutableListOf<TransactionQuery>()
    var getResult: ApiResult<TransactionsResponse> = ApiResult.Success(TransactionsResponse(emptyList(), 0, 50, 0, 0))
    var savedRequest: TransactionRequest? = null
    var deletedId: String? = null
    var categoryTypesRequested = mutableListOf<String?>()
    var categories: List<CategoryDto> = emptyList()

    override suspend fun getTransactions(query: TransactionQuery): ApiResult<TransactionsResponse> {
        queries += query
        return getResult
    }

    override suspend fun getAccounts(): ApiResult<List<AccountDto>> = ApiResult.Success(emptyList())
    override suspend fun getCategories(type: String?): ApiResult<List<CategoryDto>> {
        categoryTypesRequested += type
        return ApiResult.Success(categories.filter { type == null || it.type == type })
    }
    override suspend fun createTransaction(request: TransactionRequest): ApiResult<TransactionDto> {
        savedRequest = request
        return ApiResult.Error(null, "ok")
    }
    override suspend fun updateTransaction(id: String, request: TransactionRequest): ApiResult<TransactionDto> {
        savedRequest = request
        return ApiResult.Error(null, "ok")
    }
    override suspend fun deleteTransaction(id: String): ApiResult<Unit> {
        deletedId = id
        return ApiResult.Success(Unit)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionsViewModelTest {
    @get:Rule val mainDispatcherRule = TransactionsMainDispatcherRule()

    @Test
    fun `amount must be a positive BigDecimal`() {
        val blank = TransactionValidator.validate(validEditor().copy(amount = ""))
        val zero = TransactionValidator.validate(validEditor().copy(amount = "0.00"))
        val negative = TransactionValidator.validate(validEditor().copy(amount = "-0.01"))
        val roundedToZero = TransactionValidator.validate(validEditor().copy(amount = "0.001"))
        val roundedHalfUp = TransactionValidator.validate(validEditor().copy(amount = "1.235"))
        val valid = TransactionValidator.validate(validEditor().copy(amount = "1250.10"))

        assertEquals(R.string.transactions_error_amount_positive, blank.errorResource)
        assertEquals(R.string.transactions_error_amount_positive, zero.errorResource)
        assertEquals(R.string.transactions_error_amount_positive, negative.errorResource)
        assertEquals(R.string.transactions_error_amount_positive, roundedToZero.errorResource)
        assertTrue(roundedHalfUp.isValid)
        assertEquals(BigDecimal("1.24"), roundedHalfUp.request?.amount)
        assertTrue(valid.isValid)
        assertEquals(BigDecimal("1250.10"), valid.request?.amount)
    }

    @Test
    fun `transfer requires distinct source and target and omits category`() {
        val base = validEditor().copy(type = TransactionType.TRANSFER, categoryId = "cat")
        assertEquals(
            R.string.transactions_error_target_required,
            TransactionValidator.validate(base.copy(targetAccountId = "")).errorResource
        )
        assertEquals(
            R.string.transactions_error_transfer_accounts_different,
            TransactionValidator.validate(base.copy(targetAccountId = "source")).errorResource
        )
        val result = TransactionValidator.validate(base.copy(targetAccountId = "target"))
        assertTrue(result.isValid)
        assertNull(result.request?.categoryId)
        assertEquals("target", result.request?.targetAccountId)
    }

    @Test
    fun `income and expense require category`() {
        listOf(TransactionType.INCOME, TransactionType.EXPENSE).forEach { type ->
            val result = TransactionValidator.validate(validEditor().copy(type = type, categoryId = ""))
            assertEquals(R.string.transactions_error_category_required, result.errorResource)
        }
    }

    @Test
    fun `transaction query applies filters paging defaults and max size`() {
        val query = TransactionQuery(
            filters = TransactionFilters(
                "account",
                "category",
                TransactionType.EXPENSE,
                "2026-01-01",
                "2026-01-31",
                "coffee"
            ),
            page = 2,
            size = 500
        )
        assertEquals(
            mapOf(
                "accountId" to "account",
                "categoryId" to "category",
                "type" to "EXPENSE",
                "dateFrom" to "2026-01-01",
                "dateTo" to "2026-01-31",
                "search" to "coffee",
                "page" to "2",
                "size" to "200"
            ),
            query.parameters()
        )
        assertEquals("50", TransactionQuery().parameters()["size"])
    }

    @Test
    fun `transaction loading exposes network error state`() = runTest {
        val repository = FakeTransactionsRepository().apply {
            getResult = ApiResult.Error(null, "Connection refused", isNetworkError = true)
        }
        val viewModel = TransactionsViewModel(repository, FakePreferences("token"))
        advanceUntilIdle()

        val error = viewModel.uiState.value.content as TransactionsContentState.Error
        assertTrue(error.isNetworkError)
        assertEquals(com.finapp.core.ui.UiText.Resource(R.string.transactions_network_error), error.message)
    }

    @Test
    fun `filtered transaction list still loads categories for editor types`() = runTest {
        val prefs = FakePreferences("token")
        val repository = FakeTransactionsRepository().apply {
            categories = listOf(
                CategoryDto("expense", "Продукты", TransactionType.EXPENSE, "#000000", "food", false, null),
                CategoryDto("income", "Зарплата", TransactionType.INCOME, "#000000", "work", false, null)
            )
        }
        val viewModel = TransactionsViewModel(repository, prefs)
        advanceUntilIdle()

        viewModel.onSelectType(TransactionType.EXPENSE)
        advanceUntilIdle()

        assertEquals(null, repository.categoryTypesRequested.last())
        assertEquals(
            setOf(TransactionType.EXPENSE, TransactionType.INCOME),
            viewModel.uiState.value.categories.map {
                it.type
            }.toSet()
        )
    }

    @Test
    fun `filter change reloads page zero with clean query`() = runTest {
        val prefs = FakePreferences("token")
        val repository = FakeTransactionsRepository()
        val viewModel = TransactionsViewModel(repository, prefs)
        advanceUntilIdle()

        viewModel.onFiltersChanged(TransactionFilters(accountId = "account-1", search = "rent"))
        advanceUntilIdle()

        assertEquals(2, repository.queries.size)
        assertEquals(0, repository.queries.last().page)
        assertEquals("account-1", repository.queries.last().filters.accountId)
        assertEquals("rent", repository.queries.last().filters.search)
    }

    @Test
    fun `auth token removal clears transaction content`() = runTest {
        val prefs = FakePreferences("token")
        val viewModel = TransactionsViewModel(FakeTransactionsRepository(), prefs)
        advanceUntilIdle()
        prefs.state.value = prefs.state.value.copy(authToken = null)
        advanceUntilIdle()
        assertEquals(TransactionsContentState.Empty, viewModel.uiState.value.content)
    }

    @Test
    fun `saving valid transfer posts null category and separate target`() = runTest {
        val prefs = FakePreferences("token")
        val repository = FakeTransactionsRepository()
        val viewModel = TransactionsViewModel(repository, prefs)
        advanceUntilIdle()
        viewModel.onEditorChanged(
            validEditor().copy(
                type = TransactionType.TRANSFER,
                targetAccountId = "target",
                categoryId = "should-not-send"
            )
        )
        viewModel.onSaveEditor()
        advanceUntilIdle()
        assertNull(repository.savedRequest?.categoryId)
        assertEquals("target", repository.savedRequest?.targetAccountId)
        assertEquals(BigDecimal("20.00"), repository.savedRequest?.amount)
    }

    private fun validEditor() = TransactionEditorState(
        type = TransactionType.EXPENSE,
        amount = "20.00",
        accountId = "source",
        categoryId = "food",
        occurredOn = "2026-12-18",
        description = " Lunch "
    )
}
