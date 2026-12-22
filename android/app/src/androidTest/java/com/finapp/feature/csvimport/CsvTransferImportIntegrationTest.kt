package com.finapp.feature.csvimport

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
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
import com.finapp.core.network.dto.AuthResponse
import com.finapp.core.network.dto.BudgetsResponse
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRequest
import com.finapp.core.network.dto.CategoryRuleDto
import com.finapp.core.network.dto.CategoryRuleRequest
import com.finapp.core.network.dto.MonthlyReportResponse
import com.finapp.core.network.dto.RegisterRequest
import com.finapp.core.network.dto.TransactionDto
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
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CsvTransferImportIntegrationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun androidCsvImportReconcilesTransferAndKeepsSameAmountPurchaseAsExpense() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val backendUrl = arguments.getString(BACKEND_URL_ARGUMENT) ?: DEFAULT_BACKEND_URL
        val preferences = FakeIntegrationPreferencesRepository(backendUrl)
        val clientFactory = KtorClientFactory(preferences)
        val viewModelStore = ViewModelStore()
        try {
            val userSuffix = UUID.randomUUID().toString().replace("-", "").take(12)
            val auth = clientFactory.client.apiCall<AuthResponse>(clientFactory.serializer()) {
                post("/api/v1/auth/register") {
                    contentType(ContentType.Application.Json)
                    setBody(RegisterRequest("android_csv_$userSuffix", "secret123", "Android CSV Test"))
                }
            }.requireSuccess("register test user")
            preferences.saveSession(auth.accessToken, auth.user.username, auth.user.displayName)

            val spendingAccount = createAccount(clientFactory, "Основной счёт $userSuffix", "CARD", "20000.00")
            val savingsAccount = createAccount(clientFactory, "Накопительный счёт $userSuffix", "SAVINGS", "10000.00")
            val purchaseCategory = createExpenseCategory(clientFactory, userSuffix)
            createCategoryRule(clientFactory, purchaseCategory, "ноутбук")

            val repository = KtorCsvImportRepository(clientFactory, composeRule.activity)
            val importViewModel = ViewModelProvider(
                viewModelStore,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        if (!modelClass.isAssignableFrom(CsvImportViewModel::class.java)) {
                            error("Unsupported ViewModel class: ${modelClass.name}")
                        }
                        return modelClass.cast(CsvImportViewModel(repository, preferences))
                    }
                }
            )[CsvImportViewModel::class.java]
            withTimeout(30_000) {
                importViewModel.uiState.first { !it.isLoading && it.accounts.size >= 2 }
            }

            val spendingCsv = CsvTestContentProvider.registerCsv(
                "spending-$userSuffix.csv",
                "date;amount;description\n" +
                    "2026-10-10;-5000.00;Перевод между своими счетами\n" +
                    "2026-10-10;-5000.00;Покупка ноутбука\n"
            )
            val savingsCsv = CsvTestContentProvider.registerCsv(
                "savings-$userSuffix.csv",
                "date;amount;description\n2026-10-11;5000.00;Перевод между своими счетами\n"
            )
            var selectedFileIndex = 0
            val snackbarHostState = SnackbarHostState()
            composeRule.setContent {
                val uiState by importViewModel.uiState.collectAsState()
                FinAppTheme {
                    CsvImportScreen(
                        uiState = uiState,
                        snackbarHostState = snackbarHostState,
                        onRetry = importViewModel::onRetryClick,
                        onSelectAccount = importViewModel::onSelectAccount,
                        onPickFile = {
                            val uri = if (selectedFileIndex == 0) spendingCsv else savingsCsv
                            selectedFileIndex++
                            importViewModel.onFileSelected(uri.toString())
                        },
                        onOpenAccounts = {},
                        onOpenTransactions = {},
                        onOpenSettings = {}
                    )
                }
            }

            clickCsvUpload()
            val firstImport = awaitImportResult(importViewModel)
            assertEquals(spendingAccount.id, firstImport.accountId)
            assertEquals(2, firstImport.importedCount)
            assertEquals(0, firstImport.skippedDuplicatesCount)
            assertEquals(BigDecimal("10000.00"), firstImport.newAccountBalance)

            composeRule.onNodeWithText(spendingAccount.name, useUnmergedTree = true).performTouchInput { click() }
            composeRule.onNodeWithText(savingsAccount.name, useUnmergedTree = true).performTouchInput { click() }
            clickCsvUpload()
            val secondImport = awaitImportResult(importViewModel, savingsAccount.id)
            assertEquals(1, secondImport.importedCount)
            assertEquals(0, secondImport.skippedDuplicatesCount)
            assertEquals(BigDecimal("15000.00"), secondImport.newAccountBalance)

            val transactions = clientFactory.client.apiCall<TransactionsResponse>(clientFactory.serializer()) {
                get("/api/v1/transactions?size=200")
            }.requireSuccess("load transactions")
            assertTransferAndPurchase(transactions.items, spendingAccount, savingsAccount)

            val monthlyReport = clientFactory.client.apiCall<MonthlyReportResponse>(clientFactory.serializer()) {
                get("/api/v1/reports/monthly?month=2026-10")
            }.requireSuccess("load monthly report")
            assertEquals(BigDecimal("0.00"), monthlyReport.totalIncome)
            assertEquals(BigDecimal("5000.00"), monthlyReport.totalExpense)
            assertEquals(BigDecimal("5000.00"), monthlyReport.transfersTotal)

            val budgets = clientFactory.client.apiCall<BudgetsResponse>(clientFactory.serializer()) {
                get("/api/v1/budgets?month=2026-10")
            }.requireSuccess("load monthly budget")
            assertEquals(BigDecimal("5000.00"), budgets.totalSpent)
            assertTrue(budgets.items.any { it.categoryId == purchaseCategory && it.spent == BigDecimal("5000.00") })
        } finally {
            viewModelStore.clear()
            CsvTestContentProvider.clear()
            clientFactory.client.close()
        }
    }

    private fun clickCsvUpload() {
        composeRule.onNodeWithText(
            composeRule.activity.getString(R.string.csv_import_pick_file)
        ).performScrollTo().performClick()
    }

    private suspend fun awaitImportResult(viewModel: CsvImportViewModel, accountId: String? = null) =
        withTimeout(30_000) {
            val state = viewModel.uiState.first {
                !it.isUploading &&
                    it.error != null ||
                    !it.isUploading &&
                    it.result != null &&
                    (accountId == null || it.result.accountId == accountId)
            }
            assertNotNull("CSV import failed: ${state.error}", state.result)
            state.result ?: error("CSV import returned no result")
        }

    private suspend fun createAccount(
        clientFactory: KtorClientFactory,
        name: String,
        type: String,
        balance: String
    ): AccountDto = clientFactory.client.apiCall<AccountDto>(clientFactory.serializer()) {
        post("/api/v1/accounts") {
            contentType(ContentType.Application.Json)
            setBody(AccountRequest(name, type, BigDecimal(balance)))
        }
    }.requireSuccess("create account")

    private suspend fun createExpenseCategory(clientFactory: KtorClientFactory, suffix: String): String =
        clientFactory.client.apiCall<CategoryDto>(clientFactory.serializer()) {
            post("/api/v1/categories") {
                contentType(ContentType.Application.Json)
                setBody(
                    CategoryRequest(
                        "Покупки Android $suffix",
                        "EXPENSE",
                        "#FF9800",
                        "shopping_cart",
                        BigDecimal("10000.00")
                    )
                )
            }
        }.requireSuccess("create expense category").id

    private suspend fun createCategoryRule(clientFactory: KtorClientFactory, categoryId: String, keyword: String) {
        clientFactory.client.apiCall<CategoryRuleDto>(clientFactory.serializer()) {
            post("/api/v1/category-rules") {
                contentType(ContentType.Application.Json)
                setBody(CategoryRuleRequest(categoryId, keyword, "EXPENSE", 10))
            }
        }.requireSuccess("create expense category rule")
    }

    private fun assertTransferAndPurchase(
        transactions: List<TransactionDto>,
        spendingAccount: AccountDto,
        savingsAccount: AccountDto
    ) {
        val transfers = transactions.filter { it.type == "TRANSFER" }
        val expenses = transactions.filter { it.type == "EXPENSE" }
        assertEquals(
            "Expected one reconciled transfer, actual operations: " +
                transactions.joinToString {
                    "${it.type}/${it.amount}/${it.description}/${it.accountId}->${it.targetAccountId}"
                },
            1,
            transfers.size
        )
        assertEquals(spendingAccount.id, transfers.single().accountId)
        assertEquals(savingsAccount.id, transfers.single().targetAccountId)
        assertEquals(BigDecimal("5000.00"), transfers.single().amount)
        assertEquals(1, expenses.size)
        assertEquals("Покупка ноутбука", expenses.single().description)
        assertEquals(BigDecimal("5000.00"), expenses.single().amount)
    }

    private fun <T> ApiResult<T>.requireSuccess(action: String): T = when (this) {
        is ApiResult.Success -> value
        is ApiResult.Error -> error("Could not $action: HTTP $httpStatus, $code, $message")
    }

    private class FakeIntegrationPreferencesRepository(serverUrl: String) : AppPreferencesRepository {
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
