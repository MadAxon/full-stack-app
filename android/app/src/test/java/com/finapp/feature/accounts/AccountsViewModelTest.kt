package com.finapp.feature.accounts

import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountRequest
import com.finapp.core.network.dto.AccountsResponse
import com.finapp.core.network.dto.UpdateAccountRequest
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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
class AccountsMainDispatcherRule(private val dispatcher: TestDispatcher = StandardTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

private class FakeAccountsPreferencesRepository(initialToken: String?) : AppPreferencesRepository {
    val state = MutableStateFlow(AppPreferences(authToken = initialToken, currentDisplayName = "Демо"))
    override val preferencesFlow: Flow<AppPreferences> = state

    override suspend fun updateServerUrl(serverUrl: String) = Unit
    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) = Unit
    override suspend fun clearAuthToken() = Unit
    override suspend fun clearSession() = Unit
}

private class FakeAccountsRepository : AccountsRepository {
    var nextGetResult: ApiResult<AccountsResponse> = ApiResult.Success(
        AccountsResponse(
            totalBalance = BigDecimal("100.00"),
            accounts = listOf(AccountDto("one", "Карта", "CARD", BigDecimal("100.00")))
        )
    )
    var createResult: ApiResult<AccountDto> = ApiResult.Success(AccountDto("new", "Счёт", "CASH", BigDecimal.ZERO))
    var updateResult: ApiResult<AccountDto> = ApiResult.Success(AccountDto("one", "Карта", "CARD", BigDecimal.ZERO))
    var deleteResult: ApiResult<Unit> = ApiResult.Success(Unit)
    var loadCount = 0
    var lastCreateRequest: AccountRequest? = null

    override suspend fun getAccounts(): ApiResult<AccountsResponse> {
        loadCount += 1
        return nextGetResult
    }

    override suspend fun createAccount(request: AccountRequest): ApiResult<AccountDto> {
        lastCreateRequest = request
        return createResult
    }

    override suspend fun updateAccount(id: String, request: UpdateAccountRequest): ApiResult<AccountDto> = updateResult

    override suspend fun deleteAccount(id: String): ApiResult<Unit> = deleteResult
}

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModelTest {
    @get:Rule
    val mainDispatcherRule = AccountsMainDispatcherRule()

    @Test
    fun `loads accounts with balances and display name`() = runTest {
        val preferences = FakeAccountsPreferencesRepository("token")
        val repository = FakeAccountsRepository()
        val viewModel = AccountsViewModel(repository, preferences)

        advanceUntilIdle()

        val ready = viewModel.uiState.value.content as AccountsContentState.Ready
        assertEquals(BigDecimal("100.00"), ready.totalBalance)
        assertEquals("Карта", ready.accounts.single().name)
        assertEquals("Демо", viewModel.uiState.value.displayName)
    }

    @Test
    fun `loads empty for accountless response and unauthenticated preferences`() = runTest {
        val preferences = FakeAccountsPreferencesRepository("token")
        val repository = FakeAccountsRepository().apply {
            nextGetResult = ApiResult.Success(AccountsResponse(BigDecimal.ZERO, emptyList()))
        }
        val viewModel = AccountsViewModel(repository, preferences)
        advanceUntilIdle()
        assertEquals(AccountsContentState.Empty, viewModel.uiState.value.content)

        preferences.state.value = preferences.state.value.copy(authToken = null)
        advanceUntilIdle()
        assertEquals(AccountsContentState.Empty, viewModel.uiState.value.content)
    }

    @Test
    fun `reloads when token or server URL changes`() = runTest {
        val preferences = FakeAccountsPreferencesRepository("first")
        val repository = FakeAccountsRepository()
        val viewModel = AccountsViewModel(repository, preferences)
        advanceUntilIdle()
        assertEquals(1, repository.loadCount)

        preferences.state.value = preferences.state.value.copy(authToken = "second")
        advanceUntilIdle()
        assertEquals(2, repository.loadCount)
        preferences.state.value = preferences.state.value.copy(serverUrl = "http://localhost:8080")
        advanceUntilIdle()
        assertEquals(3, repository.loadCount)
    }

    @Test
    fun `network error uses account network resource`() = runTest {
        val preferences = FakeAccountsPreferencesRepository("token")
        val repository = FakeAccountsRepository().apply {
            nextGetResult = ApiResult.Error(null, "", isNetworkError = true)
        }
        val viewModel = AccountsViewModel(repository, preferences)
        advanceUntilIdle()
        val error = viewModel.uiState.value.content as AccountsContentState.Error
        assertTrue(error.isNetworkError)
        assertEquals(
            com.finapp.core.ui.UiText.Resource(R.string.account_network_error),
            error.message
        )
    }

    @Test
    fun `creates account with rounded negative decimal amount`() = runTest {
        val repository = FakeAccountsRepository()
        val viewModel = AccountsViewModel(repository, FakeAccountsPreferencesRepository("token"))
        advanceUntilIdle()

        viewModel.onSaveAccount(null, "  Наличные ", AccountType.CASH, "-12,345")
        advanceUntilIdle()

        assertEquals("Наличные", repository.lastCreateRequest?.name)
        assertEquals(BigDecimal("-12.35"), repository.lastCreateRequest?.initialBalance)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `invalid decimal emits validation effect without calling repository`() = runTest {
        val repository = FakeAccountsRepository()
        val viewModel = AccountsViewModel(repository, FakeAccountsPreferencesRepository("token"))
        advanceUntilIdle()

        viewModel.onSaveAccount(null, "Наличные", AccountType.CASH, "not-a-number")
        val effect = viewModel.effects.first()
        advanceUntilIdle()

        assertEquals(
            AccountsEffect.ShowSnackbar(com.finapp.core.ui.UiText.Resource(R.string.account_invalid_initial_balance)),
            effect
        )
        assertEquals(null, repository.lastCreateRequest)
    }

    @Test
    fun `delete conflict emits account transaction message and keeps confirmation`() = runTest {
        val repository = FakeAccountsRepository().apply {
            deleteResult = ApiResult.Error("ACCOUNT_HAS_TRANSACTIONS", "conflict", httpStatus = 409)
        }
        val viewModel = AccountsViewModel(repository, FakeAccountsPreferencesRepository("token"))
        advanceUntilIdle()
        val account = (viewModel.uiState.value.content as AccountsContentState.Ready).accounts.single()
        viewModel.onRequestDelete(account)
        viewModel.onDeleteAccount(account.id)
        val effect = viewModel.effects.first()
        advanceUntilIdle()

        assertEquals(
            AccountsEffect.ShowSnackbar(com.finapp.core.ui.UiText.Resource(R.string.account_has_transactions)),
            effect
        )
        assertEquals(account, viewModel.uiState.value.accountPendingDelete)
    }
}
