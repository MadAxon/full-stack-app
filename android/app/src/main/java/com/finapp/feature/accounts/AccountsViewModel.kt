package com.finapp.feature.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountRequest
import com.finapp.core.network.dto.UpdateAccountRequest
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import java.math.RoundingMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModel(
    private val accountsRepository: AccountsRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {
    private val reloadTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val _uiState = MutableStateFlow(AccountsUiState())
    val uiState: StateFlow<AccountsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<AccountsEffect>(Channel.BUFFERED)
    val effects: Flow<AccountsEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            preferencesRepository.preferencesFlow
                .map { it.currentDisplayName }
                .distinctUntilChanged()
                .collect { displayName -> _uiState.update { it.copy(displayName = displayName) } }
        }
        viewModelScope.launch {
            combine(
                preferencesRepository.preferencesFlow
                    .map { it.authToken to it.serverUrl }
                    .distinctUntilChanged(),
                reloadTrigger.onStart { emit(Unit) }
            ) { (authToken, _), _ -> authToken }
                .flatMapLatest { authToken ->
                    flow {
                        if (authToken.isNullOrBlank()) {
                            emit(AccountsContentState.Empty)
                            return@flow
                        }
                        _uiState.update { it.copy(content = AccountsContentState.Loading) }
                        when (val result = accountsRepository.getAccounts()) {
                            is ApiResult.Success -> {
                                val response = result.value
                                emit(
                                    if (response.accounts.isEmpty()) {
                                        AccountsContentState.Empty
                                    } else {
                                        AccountsContentState.Ready(
                                            totalBalance = response.totalBalance,
                                            accounts = response.accounts
                                        )
                                    }
                                )
                            }

                            is ApiResult.Error -> emit(
                                AccountsContentState.Error(
                                    message = result.toUiText(),
                                    isNetworkError = result.isNetworkError
                                )
                            )
                        }
                    }
                }
                .collect { content -> _uiState.update { it.copy(content = content, isSubmitting = false) } }
        }
    }

    fun onRefresh() {
        reloadTrigger.tryEmit(Unit)
    }

    fun onCreateAccountClick() {
        _uiState.update { it.copy(isCreateDialogVisible = true, editingAccount = null) }
    }

    fun onEditAccountClick(account: AccountDto) {
        _uiState.update { it.copy(isCreateDialogVisible = false, editingAccount = account) }
    }

    fun onCancelAccountEditor() {
        _uiState.update { it.copy(isCreateDialogVisible = false, editingAccount = null) }
    }

    fun onRequestDelete(account: AccountDto) {
        _uiState.update { it.copy(accountPendingDelete = account) }
    }

    fun onCancelDelete() {
        _uiState.update { it.copy(accountPendingDelete = null) }
    }

    fun onSaveAccount(accountId: String?, name: String, type: AccountType, initialBalanceText: String) {
        if (_uiState.value.isSubmitting) return
        val normalizedName = name.trim()
        if (normalizedName.isBlank()) {
            showMessage(UiText.Resource(R.string.account_name_required))
            return
        }
        val initialBalance = if (accountId == null) {
            initialBalanceText.trim().replace(',', '.').toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP) ?: run {
                showMessage(UiText.Resource(R.string.account_invalid_initial_balance))
                return
            }
        } else {
            null
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true) }
            val result = if (accountId == null) {
                accountsRepository.createAccount(
                    AccountRequest(name = normalizedName, type = type.code, initialBalance = initialBalance)
                )
            } else {
                accountsRepository.updateAccount(
                    accountId,
                    UpdateAccountRequest(name = normalizedName, type = type.code)
                )
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update {
                        it.copy(isSubmitting = false, isCreateDialogVisible = false, editingAccount = null)
                    }
                    _effects.send(AccountsEffect.ShowSnackbar(UiText.Resource(R.string.account_saved)))
                    reloadTrigger.tryEmit(Unit)
                }

                is ApiResult.Error -> {
                    _uiState.update { it.copy(isSubmitting = false) }
                    showMessage(result.toUiText())
                }
            }
        }
    }

    fun onDeleteAccount(accountId: String) {
        if (_uiState.value.isSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true) }
            when (val result = accountsRepository.deleteAccount(accountId)) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSubmitting = false, accountPendingDelete = null) }
                    _effects.send(AccountsEffect.ShowSnackbar(UiText.Resource(R.string.account_deleted)))
                    reloadTrigger.tryEmit(Unit)
                }

                is ApiResult.Error -> {
                    _uiState.update { it.copy(isSubmitting = false) }
                    if (result.code == ACCOUNT_HAS_TRANSACTIONS) {
                        showMessage(UiText.Resource(R.string.account_has_transactions))
                    } else {
                        showMessage(result.toUiText())
                    }
                }
            }
        }
    }

    private fun showMessage(message: UiText) {
        viewModelScope.launch { _effects.send(AccountsEffect.ShowSnackbar(message)) }
    }

    private fun ApiResult.Error.toUiText(): UiText = when {
        isNetworkError -> UiText.Resource(R.string.account_network_error)
        message.isNotBlank() -> UiText.Dynamic(message)
        else -> UiText.Resource(R.string.account_unexpected_error)
    }

    private companion object {
        const val ACCOUNT_HAS_TRANSACTIONS = "ACCOUNT_HAS_TRANSACTIONS"
    }
}
