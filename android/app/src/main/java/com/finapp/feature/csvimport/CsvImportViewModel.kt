package com.finapp.feature.csvimport

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class CsvImportViewModel(
    private val repository: CsvImportRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {
    private val reloadTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private data class PendingCsvImport(val accountId: String, val uri: String)

    private var pendingCsvImport: PendingCsvImport? = null
    private val _uiState = MutableStateFlow(CsvImportUiState())
    val uiState = _uiState.asStateFlow()
    private val _effects = Channel<CsvImportEffect>(Channel.BUFFERED)
    val effects: Flow<CsvImportEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(
                preferencesRepository.preferencesFlow
                    .map { it.authToken to it.serverUrl }
                    .distinctUntilChanged(),
                reloadTrigger.onStart { emit(Unit) }
            ) { (authToken, _), _ -> authToken }
                .flatMapLatest { authToken ->
                    kotlinx.coroutines.flow.flow {
                        if (authToken.isNullOrBlank()) {
                            emit(CsvImportUiState(isLoading = false))
                            return@flow
                        }
                        emit(_uiState.value.copy(isLoading = true, error = null, isNetworkError = false))
                        when (val accounts = repository.getAccounts()) {
                            is ApiResult.Error -> emit(
                                CsvImportUiState(
                                    isLoading = false,
                                    error = accounts.toUiText(),
                                    isNetworkError = accounts.isNetworkError
                                )
                            )
                            is ApiResult.Success -> {
                                val selectedId = _uiState.value.selectedAccountId
                                    .takeIf { selected -> accounts.value.any { it.id == selected } }
                                    ?: accounts.value.firstOrNull()?.id.orEmpty()
                                when (val history = repository.getImportHistory()) {
                                    is ApiResult.Success -> emit(
                                        _uiState.value.copy(
                                            accounts = accounts.value,
                                            selectedAccountId = selectedId,
                                            importHistory = history.value,
                                            isLoading = false,
                                            error = null,
                                            isNetworkError = false
                                        )
                                    )
                                    is ApiResult.Error -> emit(
                                        _uiState.value.copy(
                                            accounts = accounts.value,
                                            selectedAccountId = selectedId,
                                            isLoading = false,
                                            error = history.toUiText(),
                                            isNetworkError = history.isNetworkError
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                .collect { state -> _uiState.value = state }
        }
    }

    fun onSelectAccount(accountId: String) {
        if (_uiState.value.isUploading) return
        if (_uiState.value.accounts.any { it.id == accountId }) {
            pendingCsvImport = null
            _uiState.update {
                it.copy(
                    selectedAccountId = accountId,
                    result = null,
                    error = null,
                    isNetworkError = false,
                    isRetryAvailable = true
                )
            }
        }
    }

    fun onRefresh() {
        reloadTrigger.tryEmit(Unit)
    }

    fun onRetryClick() {
        val pendingImport = pendingCsvImport
        if (pendingImport == null) {
            onRefresh()
        } else {
            importCsv(pendingImport)
        }
    }

    fun onFileSelected(uriString: String) {
        if (_uiState.value.isUploading) return
        val accountId = _uiState.value.selectedAccountId
        if (accountId.isBlank()) {
            showMessage(UiText.Resource(R.string.csv_import_select_account_error))
            return
        }
        val pendingImport = PendingCsvImport(accountId, uriString)
        pendingCsvImport = pendingImport
        _uiState.update { it.copy(isRetryAvailable = true) }
        importCsv(pendingImport)
    }

    private fun importCsv(pendingImport: PendingCsvImport) {
        if (pendingImport.accountId.isBlank() || _uiState.value.isUploading) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(isUploading = true, error = null, result = null, isRetryAvailable = true)
            }
            try {
                when (val response = repository.importCsv(pendingImport.accountId, pendingImport.uri)) {
                    is ApiResult.Success -> {
                        pendingCsvImport = null
                        _uiState.update { it.copy(result = response.value, isRetryAvailable = true) }
                        reloadTrigger.tryEmit(Unit)
                    }
                    is ApiResult.Error -> {
                        if (response.code == CSV_IMPORT_FILE_TOO_LARGE ||
                            response.code == CSV_IMPORT_FILE_UNAVAILABLE
                        ) {
                            pendingCsvImport = null
                        }
                        _uiState.update {
                            it.copy(
                                error = response.toUiText(),
                                isNetworkError = response.isNetworkError,
                                isRetryAvailable = pendingCsvImport != null
                            )
                        }
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                pendingCsvImport = pendingImport
                _uiState.update {
                    it.copy(
                        error = UiText.Resource(R.string.csv_import_unexpected_error),
                        isNetworkError = false,
                        isRetryAvailable = true
                    )
                }
            } finally {
                _uiState.update { it.copy(isUploading = false) }
            }
        }
    }

    private fun showMessage(message: UiText) {
        viewModelScope.launch { _effects.send(CsvImportEffect.ShowMessage(message)) }
    }

    private fun ApiResult.Error.toUiText(): UiText = when {
        code == CSV_IMPORT_FILE_TOO_LARGE -> UiText.Resource(R.string.csv_import_file_too_large)
        code == CSV_IMPORT_FILE_UNAVAILABLE -> UiText.Resource(R.string.csv_import_file_unavailable)
        isNetworkError -> UiText.Resource(R.string.csv_import_network_error)
        message.isNotBlank() -> UiText.Dynamic(message)
        else -> UiText.Resource(R.string.csv_import_unexpected_error)
    }
}
