package com.finapp.feature.accounts

import com.finapp.core.network.dto.AccountDto
import com.finapp.core.ui.UiText
import java.math.BigDecimal

sealed interface AccountsContentState {
    data object Loading : AccountsContentState
    data object Empty : AccountsContentState
    data class Error(val message: UiText, val isNetworkError: Boolean) : AccountsContentState
    data class Ready(val totalBalance: BigDecimal, val accounts: List<AccountDto>) : AccountsContentState
}

data class AccountsUiState(
    val displayName: String? = null,
    val isSubmitting: Boolean = false,
    val isCreateDialogVisible: Boolean = false,
    val editingAccount: AccountDto? = null,
    val accountPendingDelete: AccountDto? = null,
    val content: AccountsContentState = AccountsContentState.Loading
)

enum class AccountType(val code: String) {
    CARD("CARD"),
    CASH("CASH"),
    SAVINGS("SAVINGS"),
    CREDIT("CREDIT");

    companion object {
        fun fromCode(code: String): AccountType = entries.firstOrNull { it.code == code } ?: CARD
    }
}

sealed interface AccountsEffect {
    data class ShowSnackbar(val message: UiText) : AccountsEffect
}
