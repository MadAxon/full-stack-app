package com.finapp.feature.budgets

import com.finapp.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.math.BigDecimal
import java.time.YearMonth
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    private val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

private class FakeAppPreferencesRepository(
    initialProfileId: UUID?,
) : AppPreferencesRepository {
    val state = MutableStateFlow(
        AppPreferences(
            serverUrl = "http://10.0.2.2:8080",
            activeProfileId = initialProfileId,
        ),
    )
    override val preferencesFlow = state
}

private class FakeBudgetRepository : BudgetRepository {
    var nextResult: ApiResult<MonthlyBudgetsResult> = ApiResult.Success(
        MonthlyBudgetsResult(
            totalLimit = BigDecimal("25000.00"),
            totalSpent = BigDecimal("21500.00"),
            items = listOf(
                BudgetItemUi(
                    categoryId = UUID.randomUUID(),
                    categoryName = "Продукты",
                    monthlyLimit = BigDecimal("25000.00"),
                    spent = BigDecimal("21500.00"),
                    remaining = BigDecimal("3500.00"),
                    percentUsed = 86.0f,
                    status = BudgetStatus.WARNING,
                ),
            ),
        ),
    )
    var requestedMonths = mutableListOf<YearMonth>()

    override suspend fun getBudgets(month: YearMonth): ApiResult<MonthlyBudgetsResult> {
        requestedMonths += month
        return nextResult
    }

    override suspend fun updateCategoryLimit(categoryId: UUID, limit: BigDecimal?): ApiResult<Unit> =
        ApiResult.Success(Unit)
}

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val profileOne = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val profileTwo = UUID.fromString("22222222-2222-2222-2222-222222222222")

    @Test
    fun `loads budgets on init and reloads when active profile changes`() = runTest {
        val prefs = FakeAppPreferencesRepository(profileOne)
        val repo = FakeBudgetRepository()

        val viewModel = BudgetsViewModel(repo, prefs)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.content is BudgetsContentState.Ready)
        assertEquals(1, repo.requestedMonths.size)

        // Switching to empty profile clears items automatically via preferencesFlow
        repo.nextResult = ApiResult.Success(
            MonthlyBudgetsResult(BigDecimal.ZERO, BigDecimal.ZERO, emptyList()),
        )
        prefs.state.value = prefs.state.value.copy(activeProfileId = profileTwo)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.content is BudgetsContentState.Empty)
        assertEquals(2, repo.requestedMonths.size)
    }

    @Test
    fun `maps network failure to string resource and backend error to dynamic text`() = runTest {
        val prefs = FakeAppPreferencesRepository(profileOne)
        val repo = FakeBudgetRepository().apply {
            nextResult = ApiResult.Error(
                code = null,
                backendMessage = null,
                isNetworkError = true,
            )
        }

        val viewModel = BudgetsViewModel(repo, prefs)
        advanceUntilIdle()

        val networkError = viewModel.uiState.value.content as BudgetsContentState.Error
        assertTrue(networkError.isNetworkError)
        assertEquals(UiText.Resource(R.string.error_network_unreachable), networkError.message)

        repo.nextResult = ApiResult.Error(
            code = "PROFILE_NOT_FOUND",
            backendMessage = "Профиль не найден",
            isNetworkError = false,
        )
        viewModel.onRefresh()
        advanceUntilIdle()

        val backendError = viewModel.uiState.value.content as BudgetsContentState.Error
        assertEquals(UiText.Dynamic("Профиль не найден"), backendError.message)
    }

    @Test
    fun `updating limit emits snackbar resource effect and refreshes data`() = runTest {
        val prefs = FakeAppPreferencesRepository(profileOne)
        val repo = FakeBudgetRepository()
        val viewModel = BudgetsViewModel(repo, prefs)
        advanceUntilIdle()

        viewModel.onUpdateLimit(UUID.randomUUID(), BigDecimal("30000.00"))
        val effect = viewModel.effects.first()
        advanceUntilIdle()

        assertEquals(
            BudgetsEffect.ShowSnackbar(UiText.Resource(R.string.budgets_limit_updated)),
            effect,
        )
        assertEquals(2, repo.requestedMonths.size)
    }
}
