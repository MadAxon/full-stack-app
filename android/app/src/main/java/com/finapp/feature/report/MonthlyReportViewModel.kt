package com.finapp.feature.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.MonthlyReportResponse
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import java.time.YearMonth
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
class MonthlyReportViewModel(
    private val repository: MonthlyReportRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {
    private val month = MutableStateFlow(YearMonth.now())
    private val accountId = MutableStateFlow<String?>(null)
    private val reloadTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _uiState = MutableStateFlow(MonthlyReportUiState())
    val uiState: StateFlow<MonthlyReportUiState> = _uiState.asStateFlow()
    private val _effects = Channel<MonthlyReportEffect>(Channel.BUFFERED)
    val effects: Flow<MonthlyReportEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(
                preferencesRepository.preferencesFlow
                    .map { it.authToken to it.serverUrl }
                    .distinctUntilChanged(),
                month,
                accountId,
                reloadTrigger.onStart { emit(Unit) }
            ) { (token, _), selectedMonth, selectedAccountId, _ ->
                ReportRequest(token, selectedMonth, selectedAccountId)
            }.flatMapLatest { request ->
                flow {
                    if (request.token.isNullOrBlank()) {
                        emit(
                            MonthlyReportUiState(
                                selectedMonth = request.month,
                                selectedAccountId = request.accountId,
                                content = MonthlyReportContentState.EmptySession
                            )
                        )
                    } else {
                        _uiState.update {
                            it.copy(
                                selectedMonth = request.month,
                                selectedAccountId = request.accountId,
                                content = MonthlyReportContentState.Loading
                            )
                        }
                        val accountsResult = repository.getAccounts()
                        val reportResult = repository.getMonthlyReport(request.month.toString(), request.accountId)
                        val error = listOfNotNull(accountsResult as? ApiResult.Error, reportResult as? ApiResult.Error)
                            .firstOrNull()
                        val content = if (error != null) {
                            MonthlyReportContentState.Error(error.toUiText(), error.isNetworkError)
                        } else {
                            val accounts = (accountsResult as ApiResult.Success).value
                            val report = (reportResult as ApiResult.Success<MonthlyReportResponse>).value
                            MonthlyReportContentState.Ready(report, accounts)
                        }
                        emit(
                            _uiState.value.copy(
                                selectedMonth = request.month,
                                selectedAccountId = request.accountId,
                                accounts = (accountsResult as? ApiResult.Success)?.value ?: _uiState.value.accounts,
                                content = content
                            )
                        )
                    }
                }
            }.collect { _uiState.value = it }
        }
    }

    fun onRefresh() {
        _uiState.update { it.copy(content = MonthlyReportContentState.Loading) }
        reloadTrigger.tryEmit(Unit)
    }

    fun onSelectMonth(selectedMonth: YearMonth) {
        if (month.value == selectedMonth) return
        month.value = selectedMonth
        _uiState.update {
            it.copy(selectedMonth = selectedMonth, content = MonthlyReportContentState.Loading)
        }
    }

    fun onSelectAccount(selectedAccountId: String?) {
        if (accountId.value == selectedAccountId) return
        accountId.value = selectedAccountId
        _uiState.update {
            it.copy(selectedAccountId = selectedAccountId, content = MonthlyReportContentState.Loading)
        }
    }

    fun onToggleBreakdown(showExpenses: Boolean) {
        _uiState.update { it.copy(showExpenses = showExpenses) }
    }

    fun onOpenCategory(categoryId: String) {
        val currentState = _uiState.value
        if (currentState.content !is MonthlyReportContentState.Ready) return

        viewModelScope.launch {
            _effects.send(MonthlyReportEffect.NavigateToTransactions(categoryId, currentState.selectedMonth))
        }
    }

    private fun ApiResult.Error.toUiText(): UiText = when {
        isNetworkError -> UiText.Resource(R.string.report_network_error)
        message.isNotBlank() -> UiText.Dynamic(message)
        else -> UiText.Resource(R.string.report_unexpected_error)
    }

    private data class ReportRequest(val token: String?, val month: YearMonth, val accountId: String?)
}
