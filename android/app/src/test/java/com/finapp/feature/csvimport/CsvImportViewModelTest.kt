package com.finapp.feature.csvimport

import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.ImportBatchDto
import com.finapp.core.network.dto.ImportCsvResponse
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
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
class CsvImportMainDispatcherRule(private val dispatcher: TestDispatcher = StandardTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

private class FakeCsvImportPreferencesRepository : AppPreferencesRepository {
    val state = MutableStateFlow(AppPreferences(authToken = "token"))
    override val preferencesFlow: Flow<AppPreferences> = state
    override suspend fun updateServerUrl(serverUrl: String) = Unit
    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) = Unit
    override suspend fun clearAuthToken() = Unit
    override suspend fun clearSession() = Unit
}

private class FakeCsvImportRepository : CsvImportRepository {
    var accountsResult: ApiResult<List<AccountDto>> = ApiResult.Success(
        listOf(AccountDto("account", "Карта", "CARD", BigDecimal("12.00")))
    )
    var historyResult: ApiResult<List<ImportBatchDto>> = ApiResult.Success(emptyList())
    var importResult: ApiResult<ImportCsvResponse> = ApiResult.Success(
        ImportCsvResponse("batch", "account", "statement.csv", 2, 1, 1, 1, 0, BigDecimal("22.00"))
    )
    var importedAccountId: String? = null
    val importedAccountIds = mutableListOf<String>()
    val importedUris = mutableListOf<String>()
    var importCalls = 0
    var historyCalls = 0
    var importException: Exception? = null
    var importHandler: (suspend (String, String) -> ApiResult<ImportCsvResponse>)? = null

    override suspend fun getAccounts(): ApiResult<List<AccountDto>> = accountsResult
    override suspend fun getImportHistory(): ApiResult<List<ImportBatchDto>> {
        historyCalls++
        return historyResult
    }
    override suspend fun importCsv(accountId: String, uriString: String): ApiResult<ImportCsvResponse> {
        importedAccountId = accountId
        importedAccountIds += accountId
        importedUris += uriString
        importCalls++
        importException?.let { throw it }
        return importHandler?.invoke(accountId, uriString) ?: importResult
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CsvImportViewModelTest {
    @get:Rule
    val mainDispatcherRule = CsvImportMainDispatcherRule()

    @Test
    fun `loads accounts and import history and selects first account`() = runTest {
        val repository = FakeCsvImportRepository()
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()

        assertEquals("account", viewModel.uiState.value.selectedAccountId)
        assertEquals(1, viewModel.uiState.value.accounts.size)
        assertTrue(viewModel.uiState.value.importHistory.isEmpty())
    }

    @Test
    fun `does not import until an account is selected`() = runTest {
        val repository = FakeCsvImportRepository()
        repository.accountsResult = ApiResult.Success(emptyList())
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()

        viewModel.onFileSelected("content://test/file.csv")
        advanceUntilIdle()

        assertEquals(0, repository.importCalls)
        assertEquals(
            CsvImportEffect.ShowMessage(UiText.Resource(R.string.csv_import_select_account_error)),
            viewModel.effects.first()
        )
    }

    @Test
    fun `uploads selected file and exposes server result then refreshes history`() = runTest {
        val repository = FakeCsvImportRepository()
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()

        viewModel.onSelectAccount("account")
        viewModel.onFileSelected("content://test/file.csv")
        advanceUntilIdle()

        assertEquals("account", repository.importedAccountId)
        assertEquals(1, repository.importCalls)
        assertEquals("batch", viewModel.uiState.value.result?.batchId)
        assertEquals(2, repository.historyCalls)
        assertFalse(viewModel.uiState.value.isUploading)
    }

    @Test
    fun `retries failed upload with the same document`() = runTest {
        val repository = FakeCsvImportRepository()
        repository.importResult = ApiResult.Error(
            code = null,
            message = "Connection failed",
            isNetworkError = true
        )
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()
        val uri = "content://test/file.csv"

        viewModel.onFileSelected(uri)
        advanceUntilIdle()
        assertEquals(1, repository.importCalls)
        assertTrue(viewModel.uiState.value.isNetworkError)

        repository.importResult = ApiResult.Success(
            ImportCsvResponse("batch", "account", "statement.csv", 2, 1, 1, 1, 0, BigDecimal("22.00"))
        )
        viewModel.onRetryClick()
        advanceUntilIdle()

        assertEquals(2, repository.importCalls)
        assertEquals("batch", viewModel.uiState.value.result?.batchId)
        assertFalse(viewModel.uiState.value.isUploading)
    }

    @Test
    fun `keeps original account for retry when selection changes during upload`() = runTest {
        val repository = FakeCsvImportRepository()
        repository.accountsResult = ApiResult.Success(
            listOf(
                AccountDto("account", "Карта", "CARD", BigDecimal("12.00")),
                AccountDto("other", "Наличные", "CASH", BigDecimal("0.00"))
            )
        )
        val responseGate = CompletableDeferred<ApiResult<ImportCsvResponse>>()
        repository.importHandler = { _, _ -> responseGate.await() }
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()
        val uri = "content://test/file.csv"

        viewModel.onFileSelected(uri)
        runCurrent()
        assertTrue(viewModel.uiState.value.isUploading)

        viewModel.onSelectAccount("other")
        assertEquals("account", viewModel.uiState.value.selectedAccountId)

        responseGate.complete(ApiResult.Error(code = null, message = "Connection failed", isNetworkError = true))
        advanceUntilIdle()
        repository.importHandler = null
        repository.importResult = ApiResult.Success(
            ImportCsvResponse("batch", "account", "statement.csv", 2, 1, 1, 1, 0, BigDecimal("22.00"))
        )

        viewModel.onRetryClick()
        advanceUntilIdle()

        assertEquals(listOf("account", "account"), repository.importedAccountIds)
        assertEquals(listOf(uri, uri), repository.importedUris)
        assertEquals("batch", viewModel.uiState.value.result?.batchId)
    }

    @Test
    fun `clears upload state after unexpected repository exception and can retry`() = runTest {
        val repository = FakeCsvImportRepository()
        repository.importException = SecurityException("Document access revoked")
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()

        val uri = "content://test/file.csv"
        viewModel.onFileSelected(uri)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isUploading)
        assertEquals(UiText.Resource(R.string.csv_import_unexpected_error), viewModel.uiState.value.error)
        assertTrue(viewModel.uiState.value.isRetryAvailable)

        repository.importException = null
        viewModel.onRetryClick()
        advanceUntilIdle()

        assertEquals(2, repository.importCalls)
        assertEquals("batch", viewModel.uiState.value.result?.batchId)
        assertFalse(viewModel.uiState.value.isUploading)
    }

    @Test
    fun `shows file size error without retrying the same document`() = runTest {
        val repository = FakeCsvImportRepository()
        repository.importResult = ApiResult.Error(
            code = CSV_IMPORT_FILE_TOO_LARGE,
            message = ""
        )
        val viewModel = CsvImportViewModel(repository, FakeCsvImportPreferencesRepository())
        advanceUntilIdle()

        viewModel.onFileSelected("content://test/large.csv")
        advanceUntilIdle()

        assertEquals(UiText.Resource(R.string.csv_import_file_too_large), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.isRetryAvailable)
        assertFalse(viewModel.uiState.value.isUploading)
    }

    @Test
    fun `reloads when session or server changes and clears on logout`() = runTest {
        val preferences = FakeCsvImportPreferencesRepository()
        val repository = FakeCsvImportRepository()
        val viewModel = CsvImportViewModel(repository, preferences)
        advanceUntilIdle()
        preferences.state.value = preferences.state.value.copy(serverUrl = "http://localhost:8080")
        advanceUntilIdle()
        assertEquals(2, repository.historyCalls)

        preferences.state.value = preferences.state.value.copy(authToken = null)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.accounts.isEmpty())
    }
}
