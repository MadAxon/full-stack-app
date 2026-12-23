package com.finapp.feature.transactions

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountRequest
import com.finapp.core.network.dto.AccountsResponse
import com.finapp.core.network.dto.AuthResponse
import com.finapp.core.network.dto.BudgetsResponse
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRequest
import com.finapp.core.network.dto.MonthlyReportResponse
import com.finapp.core.network.dto.RegisterRequest
import com.finapp.core.network.dto.TransactionsResponse
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.ui.theme.FinAppTheme
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SplitExpenseIntegrationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun splitExpenseSavedFromEditorAppearsInTransactionsBudgetsAndReport() = runBlocking {
        val backendUrl = InstrumentationRegistry.getArguments().getString(BACKEND_URL_ARGUMENT)
            ?: DEFAULT_BACKEND_URL
        val preferences = IntegrationPreferencesRepository(backendUrl)
        val clientFactory = KtorClientFactory(preferences)
        val viewModelStore = ViewModelStore()
        try {
            val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
            val user = clientFactory.client.apiCall<AuthResponse>(clientFactory.serializer()) {
                post("/api/v1/auth/register") {
                    contentType(ContentType.Application.Json)
                    setBody(RegisterRequest("android_split_$suffix", "secret123", "Android Split Test"))
                }
            }.requireSuccess("register integration user")
            preferences.saveSession(user.accessToken, user.user.username, user.user.displayName)

            val account = createAccount(clientFactory, "Счёт покупки $suffix")
            val groceries = createExpenseCategory(clientFactory, "Продукты $suffix")
            val home = createExpenseCategory(clientFactory, "Дом $suffix")
            val repository = KtorTransactionsRepository(clientFactory)
            val viewModel = ViewModelProvider(
                viewModelStore,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        if (!modelClass.isAssignableFrom(TransactionsViewModel::class.java)) {
                            error("Unsupported ViewModel class: ${modelClass.name}")
                        }
                        return modelClass.cast(TransactionsViewModel(repository, preferences))
                    }
                }
            )[TransactionsViewModel::class.java]

            withTimeout(30_000) {
                viewModel.uiState.first {
                    it.accounts.any { loaded -> loaded.id == account.id } &&
                        it.categories.any { loaded -> loaded.id == groceries.id } &&
                        it.categories.any { loaded -> loaded.id == home.id }
                }
            }

            composeRule.setContent {
                val uiState by viewModel.uiState.collectAsState()
                FinAppTheme {
                    TransactionsScreen(
                        uiState = uiState,
                        snackbarHostState = SnackbarHostState(),
                        onRetry = viewModel::onRetryClick,
                        onOpenSettings = {},
                        onFiltersChanged = viewModel::onFiltersChanged,
                        onSearchChanged = viewModel::onSearchChanged,
                        onLoadNextPage = viewModel::onLoadNextPage,
                        onCreate = viewModel::onOpenCreateEditor,
                        onEdit = viewModel::onOpenEditEditor,
                        onEditorChanged = viewModel::onEditorChanged,
                        onSaveEditor = viewModel::onSaveEditor,
                        onDeleteEditor = viewModel::onDeleteEditorTransaction,
                        onCloseEditor = viewModel::onCloseEditor,
                        onOpenCsvImport = {}
                    )
                }
            }

            composeRule.onNodeWithTag("transactions-create").performClick()
            composeRule.onNodeWithTag("transaction-editor-amount").performScrollTo().performTextInput("3000.00")
            composeRule.onNodeWithTag("transaction-editor-account").performScrollTo().performClick()
            composeRule.onNodeWithText(account.name).performClick()
            selectAllocationCategory(0, groceries.name)
            composeRule.onNodeWithTag("transaction-editor-allocation-amount-0")
                .performScrollTo()
                .performTextInput("2000.00")
            composeRule.onNodeWithText(composeRule.activity.getString(R.string.transactions_allocation_add))
                .performScrollTo()
                .performClick()
            selectAllocationCategory(1, home.name)
            composeRule.onNodeWithTag("transaction-editor-save")
                .assertTextEquals(composeRule.activity.getString(R.string.transactions_save))
                .assertIsNotEnabled()
            composeRule.onNodeWithTag("transaction-editor-allocation-amount-1")
                .performScrollTo()
                .performTextInput("1000.00")
            composeRule.onNodeWithTag("transaction-editor-save")
                .assertIsEnabled()
            composeRule.onNodeWithTag("transaction-editor-type-EXPENSE").performClick()
            composeRule.runOnIdle {
                assertEquals("2000.00", viewModel.uiState.value.editor?.allocations?.get(0)?.amount)
                assertEquals("1000.00", viewModel.uiState.value.editor?.allocations?.get(1)?.amount)
            }
            composeRule.onNodeWithTag("transaction-editor-save").assertIsEnabled()
            composeRule.onNodeWithTag("transaction-editor-type-EXPENSE").performClick()
            composeRule.runOnIdle {
                assertEquals("2000.00", viewModel.uiState.value.editor?.allocations?.get(0)?.amount)
                assertEquals("1000.00", viewModel.uiState.value.editor?.allocations?.get(1)?.amount)
            }
            composeRule.onNodeWithTag("transaction-editor-save").assertIsEnabled()
            composeRule.onNodeWithText(composeRule.activity.getString(R.string.transactions_description))
                .performScrollTo()
                .performTextInput("Покупка для UI integration $suffix")
            composeRule.onNodeWithTag("transaction-editor-save")
                .performClick()

            val description = "Покупка для UI integration $suffix"
            withTimeout(30_000) {
                viewModel.uiState.first { state ->
                    val ready = state.content as? TransactionsContentState.Ready
                    ready?.items?.any { it.description == description } == true
                }
            }

            val transactionResponse = clientFactory.client.apiCall<TransactionsResponse>(clientFactory.serializer()) {
                get("/api/v1/transactions?search=$suffix")
            }.requireSuccess("verify saved transaction")
            val transaction = transactionResponse.items.single { it.description == description }
            assertEquals("EXPENSE", transaction.type)
            assertEquals(account.id, transaction.accountId)
            assertEquals(BigDecimal("3000.00"), transaction.amount)
            assertEquals(2, transaction.allocations?.size)
            assertEquals(
                BigDecimal("2000.00"),
                transaction.allocations?.single {
                    it.categoryId == groceries.id
                }?.amount
            )
            assertEquals(BigDecimal("1000.00"), transaction.allocations?.single { it.categoryId == home.id }?.amount)

            val accountResponse = clientFactory.client.apiCall<AccountsResponse>(clientFactory.serializer()) {
                get("/api/v1/accounts")
            }.requireSuccess("verify account balance")
            assertEquals(BigDecimal("7000.00"), accountResponse.accounts.single { it.id == account.id }.balance)

            val month = YearMonth.from(LocalDate.parse(transaction.occurredOn)).toString()
            val budgets = clientFactory.client.apiCall<BudgetsResponse>(clientFactory.serializer()) {
                get("/api/v1/budgets?month=$month")
            }.requireSuccess("verify split expense budgets")
            assertEquals(BigDecimal("3000.00"), budgets.totalSpent)
            assertEquals(BigDecimal("2000.00"), budgets.items.single { it.categoryId == groceries.id }.spent)
            assertEquals(BigDecimal("1000.00"), budgets.items.single { it.categoryId == home.id }.spent)

            val report = clientFactory.client.apiCall<MonthlyReportResponse>(clientFactory.serializer()) {
                get("/api/v1/reports/monthly?month=$month")
            }.requireSuccess("verify split expense report")
            assertEquals(BigDecimal("3000.00"), report.totalExpense)
            assertEquals(BigDecimal("2000.00"), report.expenseBreakdown.single { it.categoryId == groceries.id }.amount)
            assertEquals(BigDecimal("1000.00"), report.expenseBreakdown.single { it.categoryId == home.id }.amount)
        } finally {
            viewModelStore.clear()
            clientFactory.client.close()
        }
    }

    private fun selectAllocationCategory(index: Int, categoryName: String) {
        composeRule.onNodeWithTag("transaction-editor-allocation-category-$index")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText(categoryName).performClick()
    }

    private suspend fun createAccount(clientFactory: KtorClientFactory, name: String): AccountDto =
        clientFactory.client.apiCall<AccountDto>(clientFactory.serializer()) {
            post("/api/v1/accounts") {
                contentType(ContentType.Application.Json)
                setBody(AccountRequest(name, "CARD", BigDecimal("10000.00")))
            }
        }.requireSuccess("create integration account")

    private suspend fun createExpenseCategory(clientFactory: KtorClientFactory, name: String): CategoryDto =
        clientFactory.client.apiCall<CategoryDto>(clientFactory.serializer()) {
            post("/api/v1/categories") {
                contentType(ContentType.Application.Json)
                setBody(
                    CategoryRequest(
                        name = name,
                        type = "EXPENSE",
                        color = "#4CAF50",
                        icon = "shopping_cart",
                        monthlyLimit = BigDecimal("5000.00")
                    )
                )
            }
        }.requireSuccess("create integration expense category")

    private fun <T> ApiResult<T>.requireSuccess(action: String): T = when (this) {
        is ApiResult.Success -> value
        is ApiResult.Error -> error("Could not $action: HTTP $httpStatus, $code, $message")
    }

    private class IntegrationPreferencesRepository(serverUrl: String) : AppPreferencesRepository {
        private val state = MutableStateFlow(AppPreferences(serverUrl = serverUrl))
        override val preferencesFlow: Flow<AppPreferences> = state

        override suspend fun updateServerUrl(serverUrl: String) {
            state.value = state.value.copy(serverUrl = serverUrl)
        }

        override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) {
            state.value = state.value.copy(
                authToken = authToken,
                currentUsername = currentUsername,
                currentDisplayName = currentDisplayName
            )
        }

        override suspend fun clearAuthToken() {
            state.value = state.value.copy(authToken = null)
        }

        override suspend fun clearSession() {
            state.value = state.value.copy(authToken = null, currentUsername = null, currentDisplayName = null)
        }
    }

    companion object {
        private const val BACKEND_URL_ARGUMENT = "backendUrl"
        private const val DEFAULT_BACKEND_URL = "http://10.0.2.2:8080"
    }
}
