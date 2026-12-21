package com.finapp.feature

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.ImportCsvResponse
import com.finapp.feature.accounts.AccountsContentState
import com.finapp.feature.accounts.AccountsScreen
import com.finapp.feature.accounts.AccountsUiState
import com.finapp.feature.auth.AuthScreen
import com.finapp.feature.auth.AuthUiState
import com.finapp.feature.budgets.BudgetItemUi
import com.finapp.feature.budgets.BudgetStatus
import com.finapp.feature.budgets.BudgetsContentState
import com.finapp.feature.budgets.BudgetsScreen
import com.finapp.feature.budgets.BudgetsUiState
import com.finapp.feature.csvimport.CsvImportScreen
import com.finapp.feature.csvimport.CsvImportUiState
import com.finapp.feature.transactions.TransactionEditorState
import com.finapp.feature.transactions.TransactionsContentState
import com.finapp.feature.transactions.TransactionsScreen
import com.finapp.feature.transactions.TransactionsUiState
import com.finapp.ui.theme.FinAppTheme
import java.math.BigDecimal
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeatureScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun authScreenSwitchesModesAndFillsDemoCredentials() {
        var uiState by mutableStateOf(AuthUiState())
        composeRule.setContent {
            FinAppTheme {
                AuthScreen(
                    uiState = uiState,
                    onUsernameChanged = { uiState = uiState.copy(username = it) },
                    onPasswordChanged = { uiState = uiState.copy(password = it) },
                    onDisplayNameChanged = { uiState = uiState.copy(displayName = it) },
                    onServerUrlChanged = { uiState = uiState.copy(serverUrl = it) },
                    onToggleRegistrationMode = {
                        uiState =
                            uiState.copy(isRegistrationMode = !uiState.isRegistrationMode)
                    },
                    onFillDemoCredentials = {
                        uiState = uiState.copy(username = "demo", password = "demo1234")
                    },
                    onSubmit = {},
                    onCheckConnection = {}
                )
            }
        }

        composeRule.onNodeWithText("Создать аккаунт").performScrollTo().performClick()
        composeRule.onNodeWithText("Отображаемое имя (необязательно)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Уже есть аккаунт? Войти").performScrollTo().performClick()
        composeRule.onNodeWithText("Заполнить демо-аккаунт").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals("demo", uiState.username)
            assertEquals("demo1234", uiState.password)
        }
    }

    @Test
    fun accountsScreenShowsEmptyStateAndCreateAction() {
        composeRule.setContent {
            FinAppTheme {
                AccountsScreen(
                    uiState = AccountsUiState(content = AccountsContentState.Empty),
                    snackbarHostState = SnackbarHostState(),
                    onRefresh = {},
                    onOpenTransactions = {},
                    onCreateTransaction = null,
                    onImportCsv = {},
                    onOpenSettings = {},
                    onCreateAccount = {},
                    onEditAccount = {},
                    onRequestDelete = {},
                    onCancelEditor = {},
                    onCancelDelete = {},
                    onSaveAccount = { _, _, _, _ -> },
                    onConfirmDelete = {}
                )
            }
        }

        composeRule.onNodeWithText("Счетов пока нет — создайте первый счёт для начала учёта.").assertIsDisplayed()
        composeRule.onNodeWithText("Создать первый счёт").assertIsDisplayed()
    }

    @Test
    fun transactionEditorDisablesEmptyAmountAndHidesCategoryForTransfer() {
        var uiState by mutableStateOf(
            TransactionsUiState(
                content = TransactionsContentState.Empty,
                accounts = listOf(
                    AccountDto("source", "Основная карта", "CARD", BigDecimal("100.00")),
                    AccountDto("target", "Накопительный", "SAVINGS", BigDecimal("50.00"))
                ),
                categories = listOf(
                    CategoryDto("food", "Продукты", "EXPENSE", "#4CAF50", "shopping_cart", false, null)
                ),
                editor = TransactionEditorState(accountId = "source", categoryId = "food")
            )
        )
        composeRule.setContent {
            FinAppTheme {
                TransactionsScreen(
                    uiState = uiState,
                    snackbarHostState = SnackbarHostState(),
                    onRetry = {},
                    onOpenSettings = {},
                    onFiltersChanged = {},
                    onSearchChanged = {},
                    onLoadNextPage = {},
                    onCreate = {},
                    onEdit = {},
                    onEditorChanged = { uiState = uiState.copy(editor = it) },
                    onSaveEditor = {},
                    onDeleteEditor = {},
                    onCloseEditor = {},
                    onOpenCsvImport = {}
                )
            }
        }

        composeRule.onNodeWithText("Сохранить").assertIsNotEnabled()
        composeRule.onNodeWithTag("transaction-editor-category").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Сумма").performTextInput("0")
        composeRule.onNodeWithText("Сохранить").assertIsNotEnabled()
        composeRule.onNodeWithTag("transaction-editor-type-TRANSFER").performScrollTo().performClick()
        composeRule.onNodeWithText("Счёт зачисления: Выберите").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithTag("transaction-editor-category").assertCountEquals(0)
        composeRule.onNodeWithText("Сохранить").assertIsNotEnabled()
    }

    @Test
    fun budgetsScreenDisplaysAllBudgetStatuses() {
        val items = listOf(
            budgetItem("ok", "Продукты", BudgetStatus.OK),
            budgetItem("warning", "Транспорт", BudgetStatus.WARNING),
            budgetItem("exceeded", "Жильё", BudgetStatus.EXCEEDED)
        )
        composeRule.setContent {
            FinAppTheme {
                BudgetsScreen(
                    uiState = BudgetsUiState(
                        selectedMonth = YearMonth.of(2026, 12),
                        content = BudgetsContentState.Ready(
                            totalLimit = BigDecimal("300.00"),
                            totalSpent = BigDecimal("250.00"),
                            budgetItems = items,
                            categories = emptyList(),
                            rules = emptyList()
                        )
                    ),
                    snackbarHostState = SnackbarHostState(),
                    onRefresh = {},
                    onPreviousMonth = {},
                    onNextMonth = {},
                    onSelectTab = {},
                    onOpenSettings = {},
                    onEditBudget = {},
                    onSaveBudget = { _, _ -> },
                    onDismissBudgetEditor = {},
                    onCreateCategory = {},
                    onEditCategory = {},
                    onSaveCategory = { _, _, _, _, _ -> },
                    onDismissCategoryEditor = {},
                    onRequestDeleteCategory = {},
                    onConfirmDeleteCategory = {},
                    onCancelDeleteCategory = {},
                    onCreateRule = {},
                    onEditRule = {},
                    onSaveRule = { _, _, _, _ -> },
                    onDismissRule = {},
                    onDeleteRule = {}
                )
            }
        }

        composeRule.onNodeWithText("В норме").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Близко к лимиту").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Лимит превышен").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun csvImportScreenShowsServerResultAndOpensFilteredTransactions() {
        var openedAccountId: String? = null
        val account = AccountDto("account-1", "Основная карта", "CARD", BigDecimal("150.00"))
        val result = ImportCsvResponse(
            batchId = "batch-1",
            accountId = account.id,
            fileName = "statement.csv",
            totalRows = 4,
            importedCount = 3,
            skippedDuplicatesCount = 1,
            autoCategorizedCount = 2,
            uncategorizedCount = 1,
            newAccountBalance = BigDecimal("150.00")
        )
        composeRule.setContent {
            FinAppTheme {
                CsvImportScreen(
                    uiState = CsvImportUiState(
                        accounts = listOf(account),
                        selectedAccountId = account.id,
                        result = result,
                        isLoading = false
                    ),
                    snackbarHostState = SnackbarHostState(),
                    onRetry = {},
                    onSelectAccount = {},
                    onPickFile = {},
                    onOpenAccounts = {},
                    onOpenTransactions = { openedAccountId = it },
                    onOpenSettings = {}
                )
            }
        }

        composeRule.onNodeWithText("Импорт завершён").assertIsDisplayed()
        composeRule.onNodeWithText("Всего строк: 4").assertIsDisplayed()
        composeRule.onNodeWithText("Добавлено новых операций: 3").assertIsDisplayed()
        composeRule.onNodeWithText("Пропущено дубликатов: 1").assertIsDisplayed()
        composeRule.onNodeWithText("Перейти к операциям счёта").performClick()
        composeRule.runOnIdle { assert(openedAccountId == account.id) }
    }

    private fun budgetItem(id: String, name: String, status: BudgetStatus) = BudgetItemUi(
        categoryId = id,
        categoryName = name,
        color = "#4CAF50",
        icon = "shopping_cart",
        monthlyLimit = BigDecimal("100.00"),
        spent = BigDecimal("80.00"),
        remaining = BigDecimal("20.00"),
        percentUsed = BigDecimal("80.0"),
        status = status
    )
}
