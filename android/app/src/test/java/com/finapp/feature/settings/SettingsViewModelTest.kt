package com.finapp.feature.settings

import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AuthResponse
import com.finapp.core.network.dto.HealthResponse
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.feature.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsMainDispatcherRule : TestWatcher() {
    private val dispatcher = StandardTestDispatcher()

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

private class SettingsTestPreferences : AppPreferencesRepository {
    val state = MutableStateFlow(
        AppPreferences(
            serverUrl = "http://10.0.2.2:8080",
            authToken = "token",
            currentUsername = "demo",
            currentDisplayName = "Demo User"
        )
    )
    override val preferencesFlow: Flow<AppPreferences> = state

    override suspend fun updateServerUrl(serverUrl: String) {
        state.value = state.value.copy(serverUrl = serverUrl)
    }

    override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) = Unit

    override suspend fun clearAuthToken() {
        state.value = state.value.copy(authToken = null)
    }

    override suspend fun clearSession() {
        state.value = state.value.copy(authToken = null, currentUsername = null, currentDisplayName = null)
    }
}

private class SettingsTestAuthRepository : AuthRepository {
    var healthResult: ApiResult<HealthResponse> = ApiResult.Success(HealthResponse("UP"))
    override suspend fun login(username: String, password: String): ApiResult<AuthResponse> =
        error("Not used in settings tests")

    override suspend fun register(username: String, password: String, displayName: String?): ApiResult<AuthResponse> =
        error("Not used in settings tests")

    override suspend fun checkHealth(): ApiResult<HealthResponse> = healthResult
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule
    val mainDispatcherRule = SettingsMainDispatcherRule()

    @Test
    fun `saves server url and checks health`() = runTest {
        val preferences = SettingsTestPreferences()
        val authRepository = SettingsTestAuthRepository()
        val viewModel = SettingsViewModel(preferences, authRepository)
        advanceUntilIdle()

        viewModel.onServerUrlChanged("http://192.168.1.20:8080")
        viewModel.onSaveServerUrl()
        advanceUntilIdle()
        assertEquals("http://192.168.1.20:8080", preferences.state.value.serverUrl)

        viewModel.onCheckConnection()
        advanceUntilIdle()
        assertEquals("http://192.168.1.20:8080", preferences.state.value.serverUrl)
        assertTrue(viewModel.uiState.value.healthMessage != null)
        assertEquals(false, viewModel.uiState.value.healthFailed)

        authRepository.healthResult = ApiResult.Error(
            code = "UNAVAILABLE",
            message = "unavailable",
            isNetworkError = true
        )
        viewModel.onCheckConnection()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.healthFailed)

        authRepository.healthResult = ApiResult.Success(HealthResponse("UP"))
        viewModel.onCheckConnection()
        advanceUntilIdle()
        assertEquals(false, viewModel.uiState.value.healthFailed)
    }

    @Test
    fun `rejects invalid server url and clears session on logout`() = runTest {
        val preferences = SettingsTestPreferences()
        val viewModel = SettingsViewModel(preferences, SettingsTestAuthRepository())
        advanceUntilIdle()

        viewModel.onServerUrlChanged("not a url")
        viewModel.onSaveServerUrl()
        assertTrue(viewModel.uiState.value.error != null)

        viewModel.onLogout()
        advanceUntilIdle()
        assertNull(preferences.state.value.authToken)
        assertNull(preferences.state.value.currentUsername)
    }
}
