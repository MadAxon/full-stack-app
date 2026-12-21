package com.finapp.feature.auth

import com.finapp.core.network.ApiResult
import com.finapp.core.network.dto.AuthResponse
import com.finapp.core.network.dto.HealthResponse
import com.finapp.core.network.dto.UserDto
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.core.ui.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var preferences: FakePreferencesRepository
    private lateinit var repository: FakeAuthRepository
    private lateinit var viewModel: AuthViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        preferences = FakePreferencesRepository()
        repository = FakeAuthRepository()
        viewModel = AuthViewModel(repository, preferences)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun fillsDemoCredentialsWithoutLoggingIn() = runTest(testDispatcher) {
        viewModel.onFillDemoCredentials()

        assertEquals("demo", viewModel.uiState.value.username)
        assertEquals("demo1234", viewModel.uiState.value.password)
        assertEquals(0, repository.loginCalls)
        assertNull(preferences.value.authToken)
    }

    @Test
    fun rejectsInvalidUsernameBeforeCallingRepository() = runTest(testDispatcher) {
        viewModel.onUsernameChanged("ab")
        viewModel.onPasswordChanged("secret")
        viewModel.onSubmit()

        assertTrue(viewModel.uiState.value.error is UiText.Resource)
        assertEquals(0, repository.loginCalls)
    }

    @Test
    fun successfulLoginPersistsTokenAndUser() = runTest(testDispatcher) {
        viewModel.onUsernameChanged("demo")
        viewModel.onPasswordChanged("demo1234")
        viewModel.onSubmit()
        testScheduler.advanceUntilIdle()

        assertEquals(1, repository.loginCalls)
        assertEquals("jwt-token", preferences.value.authToken)
        assertEquals("demo", preferences.value.currentUsername)
        assertEquals("Демо", preferences.value.currentDisplayName)
        assertTrue(viewModel.uiState.value.error == null)
    }

    @Test
    fun registrationValidatesPasswordAndSendsOptionalDisplayName() = runTest(testDispatcher) {
        viewModel.onToggleRegistrationMode()
        viewModel.onUsernameChanged("new.user")
        viewModel.onPasswordChanged("short")
        viewModel.onSubmit()
        assertTrue(viewModel.uiState.value.error is UiText.Resource)
        assertEquals(0, repository.registerCalls)

        viewModel.onPasswordChanged("secret1")
        viewModel.onDisplayNameChanged("Новый пользователь")
        viewModel.onSubmit()
        testScheduler.advanceUntilIdle()

        assertEquals("Новый пользователь", repository.registeredDisplayName)
        assertEquals("jwt-token", preferences.value.authToken)
    }

    @Test
    fun showsBackendErrorWithoutSavingSession() = runTest(testDispatcher) {
        repository.loginResult = ApiResult.Error("INVALID_CREDENTIALS", "Неверный логин или пароль", 401)
        viewModel.onUsernameChanged("demo")
        viewModel.onPasswordChanged("wrongpass")
        viewModel.onSubmit()
        testScheduler.advanceUntilIdle()

        assertEquals(UiText.Dynamic("Неверный логин или пароль"), viewModel.uiState.value.error)
        assertNull(preferences.value.authToken)
    }

    @Test
    fun `network errors use localized auth message`() = runTest(testDispatcher) {
        repository.loginResult = ApiResult.Error(null, "Connection timed out", isNetworkError = true)
        viewModel.onUsernameChanged("demo")
        viewModel.onPasswordChanged("demo1234")
        viewModel.onSubmit()
        testScheduler.advanceUntilIdle()

        assertEquals(UiText.Resource(com.finapp.R.string.auth_network_error), viewModel.uiState.value.error)
        assertNull(preferences.value.authToken)

        repository.healthResult = ApiResult.Error(null, "Connection refused", isNetworkError = true)
        viewModel.onCheckConnection()
        testScheduler.advanceUntilIdle()

        assertEquals(UiText.Resource(com.finapp.R.string.auth_network_error), viewModel.uiState.value.healthMessage)
    }

    @Test
    fun savesServerUrlAndChecksHealth() = runTest(testDispatcher) {
        viewModel.onServerUrlChanged("http://localhost:8080/")
        viewModel.onCheckConnection()
        testScheduler.advanceUntilIdle()

        assertEquals("http://localhost:8080/", repository.lastHealthUrl)
        assertEquals("http://localhost:8080", preferences.value.serverUrl)
        assertEquals(
            UiText.Resource(com.finapp.R.string.auth_health_success, listOf("UP")),
            viewModel.uiState.value.healthMessage
        )
    }

    private class FakeAuthRepository : AuthRepository {
        var loginCalls = 0
        var registerCalls = 0
        var registeredDisplayName: String? = null
        var lastHealthUrl: String? = null
        var loginResult: ApiResult<AuthResponse> = ApiResult.Success(authResponse())

        override suspend fun login(username: String, password: String): ApiResult<AuthResponse> {
            loginCalls++
            return loginResult
        }

        override suspend fun register(
            username: String,
            password: String,
            displayName: String?
        ): ApiResult<AuthResponse> {
            registerCalls++
            registeredDisplayName = displayName
            return ApiResult.Success(authResponse())
        }

        var healthResult: ApiResult<HealthResponse> = ApiResult.Success(HealthResponse("UP"))

        override suspend fun checkHealth(): ApiResult<HealthResponse> {
            lastHealthUrl = "http://localhost:8080/"
            return healthResult
        }
    }

    private class FakePreferencesRepository : AppPreferencesRepository {
        val state = MutableStateFlow(AppPreferences())
        val value: AppPreferences get() = state.value
        override val preferencesFlow: Flow<AppPreferences> = state

        override suspend fun updateServerUrl(serverUrl: String) {
            state.value = state.value.copy(serverUrl = serverUrl.trimEnd('/'))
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
            state.value = state.value.copy(authToken = null, currentUsername = null, currentDisplayName = null)
        }
    }

    companion object {
        private fun authResponse() = AuthResponse(
            accessToken = "jwt-token",
            tokenType = "Bearer",
            expiresInSeconds = 86_400,
            user = UserDto("user-id", "demo", "Демо", "RUB")
        )
    }
}
