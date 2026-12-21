package com.finapp.feature.report

import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.MonthlyReportResponse
import com.finapp.core.ui.UiText
import java.time.YearMonth

sealed interface MonthlyReportContentState {
    data object Loading : MonthlyReportContentState
    data object EmptySession : MonthlyReportContentState
    data class Error(val message: UiText, val isNetworkError: Boolean) : MonthlyReportContentState
    data class Ready(val report: MonthlyReportResponse, val accounts: List<AccountDto>) : MonthlyReportContentState
}

data class MonthlyReportUiState(
    val selectedMonth: YearMonth = YearMonth.now(),
    val selectedAccountId: String? = null,
    val showExpenses: Boolean = true,
    val accounts: List<AccountDto> = emptyList(),
    val content: MonthlyReportContentState = MonthlyReportContentState.Loading
)

sealed interface MonthlyReportEffect {
    data class NavigateToTransactions(val categoryId: String, val month: YearMonth) : MonthlyReportEffect
}
