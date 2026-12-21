package com.finapp.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finapp.R
import com.finapp.core.network.ApiResult
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import com.finapp.feature.auth.AuthRepository
import java.net.URI
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val preferencesRepository: AppPreferencesRepository,
    private val authRepository: AuthRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()
    private val _effects = Channel<SettingsEffect>(Channel.BUFFERED)
    val effects: Flow<SettingsEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            preferencesRepository.preferencesFlow.collect { preferences ->
                _uiState.update {
                    it.copy(
                        serverUrl = preferences.serverUrl,
                        username = preferences.currentUsername.orEmpty(),
                        displayName = preferences.currentDisplayName.orEmpty()
                    )
                }
            }
        }
    }

    fun onServerUrlChanged(value: String) {
        _uiState.update { it.copy(serverUrl = value, healthMessage = null, healthFailed = false, error = null) }
    }

    fun onSelectPreset(serverUrl: String) = onServerUrlChanged(serverUrl)

    fun onSaveServerUrl() {
        val value = _uiState.value.serverUrl.trim().trimEnd('/')
        if (!isValidServerUrl(value)) {
            _uiState.update { it.copy(error = UiText.Resource(R.string.settings_invalid_url)) }
            return
        }
        viewModelScope.launch {
            preferencesRepository.updateServerUrl(value)
            _uiState.update { it.copy(serverUrl = value, error = null) }
            _effects.send(SettingsEffect.ShowMessage(UiText.Resource(R.string.settings_url_saved)))
        }
    }

    fun onCheckConnection() {
        val value = _uiState.value.serverUrl.trim().trimEnd('/')
        if (!isValidServerUrl(value)) {
            _uiState.update { it.copy(error = UiText.Resource(R.string.settings_invalid_url)) }
            return
        }
        if (_uiState.value.isChecking) return
        viewModelScope.launch {
            _uiState.update { it.copy(isChecking = true, error = null, healthMessage = null) }
            preferencesRepository.updateServerUrl(value)
            when (val result = authRepository.checkHealth()) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(
                        healthMessage = UiText.Resource(
                            R.string.settings_server_available,
                            listOf(result.value.status)
                        ),
                        healthFailed = false
                    )
                }
                is ApiResult.Error -> _uiState.update {
                    val message = if (result.isNetworkError) {
                        UiText.Resource(R.string.settings_server_unavailable)
                    } else {
                        UiText.Dynamic(result.message)
                    }
                    it.copy(healthMessage = message, healthFailed = true)
                }
            }
            _uiState.update { it.copy(isChecking = false) }
        }
    }

    fun onLogout() {
        viewModelScope.launch { preferencesRepository.clearSession() }
    }

    private fun isValidServerUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme in SUPPORTED_SCHEMES &&
            !uri.host.isNullOrBlank() &&
            uri.rawPath in setOf("", "/") &&
            uri.rawQuery == null &&
            uri.rawFragment == null
    }.getOrDefault(false)

    private companion object {
        val SUPPORTED_SCHEMES = setOf("http", "https")
    }
}

data class SettingsUiState(
    val serverUrl: String = "",
    val username: String = "",
    val displayName: String = "",
    val isChecking: Boolean = false,
    val healthMessage: UiText? = null,
    val healthFailed: Boolean = false,
    val error: UiText? = null
)

sealed interface SettingsEffect {
    data class ShowMessage(val message: UiText) : SettingsEffect
}
