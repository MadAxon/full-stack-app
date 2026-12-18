package com.finapp.feature.auth

import com.finapp.core.preferences.DEFAULT_SERVER_URL
import com.finapp.core.ui.UiText

data class AuthUiState(
    val username: String = "",
    val password: String = "",
    val displayName: String = "",
    val serverUrl: String = DEFAULT_SERVER_URL,
    val isRegistrationMode: Boolean = false,
    val isSubmitting: Boolean = false,
    val isCheckingConnection: Boolean = false,
    val error: UiText? = null,
    val healthMessage: UiText? = null
)
