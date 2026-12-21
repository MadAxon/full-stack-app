package com.finapp.feature.report

import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.MonthlyReportResponse
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MonthlyReportMainDispatcherRule : TestWatcher() {
    private val dispatcher = StandardTestDispatcher()

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

private class ReportTestPreferences(initialToken: String?) : AppPreferencesRepository {
    val state = MutableStateFlow(AppPreferences(authToken = initialToken))
    override val preferencesFlow: Flow<AppPreferences> = state
    override suspend fun updateServerUrl(serverUrl: String) = Unit
    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) = Unit
    override suspend fun clearAuthToken() = Unit
    override suspend fun clearSession() = Unit
}

private class FakeMonthlyReportRepository : MonthlyReportRepository {
    val requests = mutableListOf<Pair<String, String?>>()
    var reportGate: CompletableDeferred<Unit>? = null
    var reportResult: ApiResult<MonthlyReportResponse> = ApiResult.Success(
        MonthlyReportResponse(
            month = "2026-12",
            accountId = null,
            totalIncome = java.math.BigDecimal("100.00"),
            totalExpense = java.math.BigDecimal("25.00"),
            netCashflow = java.math.BigDecimal("75.00"),
            transfersTotal = java.math.BigDecimal("12.00"),
            expenseBreakdown = emptyList(),
            incomeBreakdown = emptyList()
        )
    )
    var accountsResult: ApiResult<List<AccountDto>> = ApiResult.Success(
        listOf(AccountDto("account-1", "Card", "CARD", java.math.BigDecimal("75.00")))
    )

    override suspend fun getMonthlyReport(month: String, accountId: String?): ApiResult<MonthlyReportResponse> {
        requests += month to accountId
        reportGate?.await()
        return reportResult
    }

    override suspend fun getAccounts(): ApiResult<List<AccountDto>> = accountsResult
}

@OptIn(ExperimentalCoroutinesApi::class)
class MonthlyReportViewModelTest {
    @get:Rule
    val mainDispatcherRule = MonthlyReportMainDispatcherRule()

    @Test
    fun `loads month and account filter`() = runTest {
        val repository = FakeMonthlyReportRepository()
        val viewModel = MonthlyReportViewModel(repository, ReportTestPreferences("token"))
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.content is MonthlyReportContentState.Ready)

        viewModel.onSelectMonth(java.time.YearMonth.of(2026, 12))
        viewModel.onSelectAccount("account-1")
        advanceUntilIdle()

        assertEquals("2026-12" to "account-1", repository.requests.last())
        assertEquals("account-1", viewModel.uiState.value.selectedAccountId)
    }

    @Test
    fun `shows loading and blocks category navigation while selected filters reload`() = runTest {
        val repository = FakeMonthlyReportRepository()
        val viewModel = MonthlyReportViewModel(repository, ReportTestPreferences("token"))
        advanceUntilIdle()
        val selectedMonth = java.time.YearMonth.of(2026, 11)
        repository.reportGate = CompletableDeferred()
        val effects = mutableListOf<MonthlyReportEffect>()
        val effectsCollector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.effects.collect { effects += it }
        }

        viewModel.onSelectMonth(selectedMonth)
        runCurrent()

        assertEquals(selectedMonth, viewModel.uiState.value.selectedMonth)
        assertEquals(MonthlyReportContentState.Loading, viewModel.uiState.value.content)
        assertEquals(1, viewModel.uiState.value.accounts.size)
        assertEquals("2026-11" to null, repository.requests.last())

        viewModel.onOpenCategory("category-1")
        runCurrent()
        assertTrue(effects.isEmpty())

        repository.reportGate?.complete(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.content is MonthlyReportContentState.Ready)
        viewModel.onOpenCategory("category-1")
        runCurrent()
        assertEquals(
            MonthlyReportEffect.NavigateToTransactions("category-1", selectedMonth),
            effects.single()
        )
        effectsCollector.cancel()
    }

    @Test
    fun `reloads when server changes and clears report when session ends`() = runTest {
        val repository = FakeMonthlyReportRepository()
        val preferences = ReportTestPreferences("token")
        val viewModel = MonthlyReportViewModel(repository, preferences)
        advanceUntilIdle()
        val initialCalls = repository.requests.size

        preferences.state.value = preferences.state.value.copy(serverUrl = "http://192.168.1.20:8080")
        advanceUntilIdle()
        assertEquals(initialCalls + 1, repository.requests.size)

        preferences.state.value = preferences.state.value.copy(authToken = null)
        advanceUntilIdle()
        assertEquals(MonthlyReportContentState.EmptySession, viewModel.uiState.value.content)
    }

    @Test
    fun `exposes empty breakdown without changing report totals`() = runTest {
        val repository = FakeMonthlyReportRepository()
        val viewModel = MonthlyReportViewModel(repository, ReportTestPreferences("token"))
        advanceUntilIdle()

        val content = viewModel.uiState.value.content as MonthlyReportContentState.Ready
        assertTrue(content.report.expenseBreakdown.isEmpty())
        assertEquals(java.math.BigDecimal("12.00"), content.report.transfersTotal)
    }
}
