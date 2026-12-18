package com.finapp.core.network

import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class TestNetworkPreferences(initial: AppPreferences = AppPreferences()) : AppPreferencesRepository {
    private val state = MutableStateFlow(initial)
    val current: AppPreferences
        get() = state.value

    override val preferencesFlow: Flow<AppPreferences> = state

    override suspend fun updateServerUrl(serverUrl: String) {
        state.value = state.value.copy(serverUrl = serverUrl)
    }

    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) {
        state.value = state.value.copy(
            authToken = authToken,
            currentUsername = currentUsername,
            currentDisplayName = currentDisplayName
        )
    }

    override suspend fun clearAuthToken() {
        state.value = state.value.copy(authToken = null)
    }

    override suspend fun clearSession() {
        state.value = state.value.copy(authToken = null)
    }
}
