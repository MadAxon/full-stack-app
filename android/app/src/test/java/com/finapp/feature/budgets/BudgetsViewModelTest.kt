package com.finapp.feature.budgets

import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.BudgetsResponse
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRequest
import com.finapp.core.network.dto.CategoryRuleDto
import com.finapp.core.network.dto.CategoryRuleRequest
import com.finapp.core.network.dto.UpdateCategoryRequest
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import java.math.BigDecimal
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsMainDispatcherRule : TestWatcher() {
    private val dispatcher = StandardTestDispatcher()

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

private class BudgetsTestPreferences(initialToken: String?) : AppPreferencesRepository {
    val state = MutableStateFlow(AppPreferences(authToken = initialToken))
    override val preferencesFlow: Flow<AppPreferences> = state
    override suspend fun updateServerUrl(serverUrl: String) = Unit
    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) = Unit
    override suspend fun clearAuthToken() = Unit
    override suspend fun clearSession() = Unit
}

private class FakeBudgetsRepository : BudgetsRepository {
    var budgetCalls = mutableListOf<YearMonth>()
    var budgetGate: CompletableDeferred<Unit>? = null
    var categories = listOf(expenseCategory, incomeCategory)
    var rules = emptyList<CategoryRuleDto>()
    var nextDeleteCategoryResult: ApiResult<Unit> = ApiResult.Success(Unit)
    var updatedLimit: BigDecimal? = BigDecimal.ZERO
    var createdCategory: CategoryRequest? = null
    var createdRule: CategoryRuleRequest? = null

    override suspend fun getBudgets(month: YearMonth): ApiResult<BudgetsResponse> {
        budgetCalls += month
        budgetGate?.await()
        return ApiResult.Success(
            BudgetsResponse(month.toString(), BigDecimal("100.00"), BigDecimal("79.90"), emptyList())
        )
    }

    override suspend fun getCategories(type: String?): ApiResult<List<CategoryDto>> =
        ApiResult.Success(categories.filter { type == null || it.type == type })

    override suspend fun createCategory(request: CategoryRequest): ApiResult<CategoryDto> {
        createdCategory = request
        return ApiResult.Success(expenseCategory)
    }

    override suspend fun updateCategory(id: String, request: UpdateCategoryRequest): ApiResult<CategoryDto> =
        ApiResult.Success(expenseCategory)

    override suspend fun updateCategoryLimit(id: String, limit: BigDecimal?): ApiResult<CategoryDto> {
        updatedLimit = limit
        return ApiResult.Success(expenseCategory)
    }

    override suspend fun deleteCategory(id: String, reassignToCategoryId: String?): ApiResult<Unit> =
        nextDeleteCategoryResult

    override suspend fun getRules(): ApiResult<List<CategoryRuleDto>> = ApiResult.Success(rules)

    override suspend fun createRule(request: CategoryRuleRequest): ApiResult<CategoryRuleDto> {
        createdRule = request
        return ApiResult.Success(
            CategoryRuleDto(
                "rule",
                request.categoryId,
                "Groceries",
                request.keyword,
                request.direction,
                request.priority
            )
        )
    }

    override suspend fun updateRule(id: String, request: CategoryRuleRequest): ApiResult<CategoryRuleDto> =
        ApiResult.Success(
            CategoryRuleDto(id, request.categoryId, "Groceries", request.keyword, request.direction, request.priority)
        )

    override suspend fun deleteRule(id: String): ApiResult<Unit> = ApiResult.Success(Unit)

    companion object {
        val expenseCategory =
            CategoryDto("expense", "Groceries", "EXPENSE", "#00AA00", "shopping_cart", false, BigDecimal("25000.00"))
        val incomeCategory = CategoryDto("income", "Salary", "INCOME", "#00AA00", "payments", false, null)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsViewModelTest {
    @get:Rule
    val mainDispatcherRule = BudgetsMainDispatcherRule()

    @Test
    fun `loads selected month and reloads on month change`() = runTest {
        val repo = FakeBudgetsRepository()
        val viewModel = BudgetsViewModel(repo, BudgetsTestPreferences("token"))
        advanceUntilIdle()

        assertEquals(1, repo.budgetCalls.size)
        viewModel.onSelectMonth(YearMonth.of(2026, 12))
        advanceUntilIdle()

        assertEquals(YearMonth.of(2026, 12), repo.budgetCalls.last())
        assertTrue(viewModel.uiState.value.content is BudgetsContentState.Ready)
    }

    @Test
    fun `new month shows loading instead of prior month budget data`() = runTest {
        val repo = FakeBudgetsRepository()
        val viewModel = BudgetsViewModel(repo, BudgetsTestPreferences("token"))
        advanceUntilIdle()
        repo.budgetGate = CompletableDeferred()

        val selectedMonth = YearMonth.now().plusMonths(1)
        viewModel.onSelectMonth(selectedMonth)
        runCurrent()

        assertEquals(selectedMonth, viewModel.uiState.value.selectedMonth)
        assertEquals(BudgetsContentState.Loading, viewModel.uiState.value.content)

        repo.budgetGate?.complete(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.content is BudgetsContentState.Ready)
    }

    @Test
    fun `reloads when server url changes`() = runTest {
        val repo = FakeBudgetsRepository()
        val preferences = BudgetsTestPreferences("token")
        val viewModel = BudgetsViewModel(repo, preferences)
        advanceUntilIdle()

        preferences.state.value = preferences.state.value.copy(serverUrl = "http://192.168.1.20:8080")
        advanceUntilIdle()

        assertEquals(2, repo.budgetCalls.size)
        assertTrue(viewModel.uiState.value.content is BudgetsContentState.Ready)
    }

    @Test
    fun `loads categories and rules and clears content when session ends`() = runTest {
        val preferences = BudgetsTestPreferences("token")
        val viewModel = BudgetsViewModel(FakeBudgetsRepository(), preferences)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.content is BudgetsContentState.Ready)

        preferences.state.value = preferences.state.value.copy(authToken = null)
        advanceUntilIdle()

        assertEquals(BudgetsContentState.EmptySession, viewModel.uiState.value.content)
    }

    @Test
    fun `limit amount is submitted precisely and blank resets it`() = runTest {
        val repo = FakeBudgetsRepository()
        val viewModel = BudgetsViewModel(repo, BudgetsTestPreferences("token"))
        advanceUntilIdle()

        viewModel.onSaveBudget("expense", "1250,35")
        advanceUntilIdle()
        assertEquals(BigDecimal("1250.35"), repo.updatedLimit)

        viewModel.onSaveBudget("expense", "")
        advanceUntilIdle()
        assertEquals(null, repo.updatedLimit)
    }

    @Test
    fun `category and rule direction validation matches category type`() = runTest {
        val repo = FakeBudgetsRepository()
        val viewModel = BudgetsViewModel(repo, BudgetsTestPreferences("token"))
        advanceUntilIdle()

        viewModel.onSaveCategory("Salary", "INCOME", "#00AA00", "payments", "10.00")
        advanceUntilIdle()
        assertEquals(null, repo.createdCategory)

        viewModel.onSaveRule("market", "INCOME", "expense", "10")
        advanceUntilIdle()
        assertEquals(null, repo.createdRule)

        viewModel.onSaveRule("market", "EXPENSE", "expense", "10")
        advanceUntilIdle()
        assertEquals("10", repo.createdRule?.priority?.toString())
    }

    @Test
    fun `category in use requires reassignment before deletion`() = runTest {
        val repo = FakeBudgetsRepository().apply {
            nextDeleteCategoryResult = ApiResult.Error("CATEGORY_IN_USE", "Category is in use", 409)
        }
        val viewModel = BudgetsViewModel(repo, BudgetsTestPreferences("token"))
        advanceUntilIdle()
        viewModel.onRequestDeleteCategory(FakeBudgetsRepository.expenseCategory)
        viewModel.onConfirmDeleteCategory()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.deleteRequiresReassignment)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }
}
