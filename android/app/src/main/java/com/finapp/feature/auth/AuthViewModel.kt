package com.finapp.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import java.net.URI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AuthViewModel(
    private val authRepository: AuthRepository,
    private val preferencesRepository: AppPreferencesRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesRepository.preferencesFlow.collect { preferences ->
                _uiState.update { it.copy(serverUrl = preferences.serverUrl) }
            }
        }
    }

    fun onUsernameChanged(value: String) = updateForm { copy(username = value, error = null) }

    fun onPasswordChanged(value: String) = updateForm { copy(password = value, error = null) }

    fun onDisplayNameChanged(value: String) = updateForm { copy(displayName = value, error = null) }

    fun onServerUrlChanged(value: String) = updateForm { copy(serverUrl = value, error = null, healthMessage = null) }

    fun onToggleRegistrationMode() = updateForm {
        copy(isRegistrationMode = !isRegistrationMode, error = null)
    }

    fun onFillDemoCredentials() = updateForm {
        copy(username = DEMO_USERNAME, password = DEMO_PASSWORD, error = null)
    }

    fun onSubmit() {
        val state = _uiState.value
        if (state.isSubmitting) return
        validate(state)?.let { validationError ->
            _uiState.update { it.copy(error = validationError) }
            return
        }
        val serverUrl = state.serverUrl.trim()
        if (!isValidServerUrl(serverUrl)) {
            _uiState.update { it.copy(error = UiText.Resource(R.string.auth_invalid_server_url)) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, error = null) }
            preferencesRepository.updateServerUrl(serverUrl)
            val result = if (state.isRegistrationMode) {
                authRepository.register(
                    username = state.username.trim(),
                    password = state.password,
                    displayName = state.displayName.trim().ifBlank { null }
                )
            } else {
                authRepository.login(username = state.username.trim(), password = state.password)
            }
            when (result) {
                is ApiResult.Success -> preferencesRepository.saveSession(
                    authToken = result.value.accessToken,
                    currentUsername = result.value.user.username,
                    currentDisplayName = result.value.user.displayName
                )
                is ApiResult.Error -> _uiState.update {
                    it.copy(
                        error = if (result.isNetworkError) {
                            UiText.Resource(R.string.auth_network_error)
                        } else {
                            UiText.Dynamic(result.message)
                        }
                    )
                }
            }
            _uiState.update { it.copy(isSubmitting = false) }
        }
    }

    fun onCheckConnection() {
        val serverUrl = _uiState.value.serverUrl.trim()
        if (_uiState.value.isCheckingConnection) return
        if (!isValidServerUrl(serverUrl)) {
            _uiState.update { it.copy(error = UiText.Resource(R.string.auth_invalid_server_url)) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingConnection = true, error = null, healthMessage = null) }
            preferencesRepository.updateServerUrl(serverUrl)
            when (val result = authRepository.checkHealth()) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(healthMessage = UiText.Resource(R.string.auth_health_success, listOf(result.value.status)))
                }
                is ApiResult.Error -> _uiState.update {
                    it.copy(
                        healthMessage = if (result.isNetworkError) {
                            UiText.Resource(R.string.auth_network_error)
                        } else {
                            UiText.Dynamic(result.message)
                        }
                    )
                }
            }
            _uiState.update { it.copy(isCheckingConnection = false) }
        }
    }

    private fun validate(state: AuthUiState): UiText? {
        val username = state.username.trim()
        return when {
            username.length !in MIN_USERNAME_LENGTH..MAX_USERNAME_LENGTH || !USERNAME_PATTERN.matches(username) ->
                UiText.Resource(R.string.auth_invalid_username)
            state.password.isBlank() -> UiText.Resource(R.string.auth_password_required)
            state.isRegistrationMode && state.password.length < MIN_PASSWORD_LENGTH ->
                UiText.Resource(R.string.auth_short_password)
            else -> null
        }
    }

    private fun isValidServerUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme in SUPPORTED_SCHEMES &&
            !uri.host.isNullOrBlank() &&
            uri.rawPath in setOf("", "/") &&
            uri.rawQuery == null &&
            uri.rawFragment == null
    }.getOrDefault(false)

    private fun updateForm(transform: AuthUiState.() -> AuthUiState) {
        _uiState.update(transform)
    }

    companion object {
        private const val MIN_USERNAME_LENGTH = 3
        private const val MAX_USERNAME_LENGTH = 60
        private const val MIN_PASSWORD_LENGTH = 6
        private const val DEMO_USERNAME = "demo"
        private const val DEMO_PASSWORD = "demo1234"
        private val USERNAME_PATTERN = Regex("[a-zA-Z0-9._-]+")
        private val SUPPORTED_SCHEMES = setOf("http", "https")
    }
}
