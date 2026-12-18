package com.finapp.core.network

import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KtorClientFactoryTest {
    @Test
    fun protectedRequestUsesCurrentUrlAndBearerTokenAndClearsTokenOn401() {
        val preferences = TestPreferencesRepository(
            AppPreferences(serverUrl = "http://localhost:8080", authToken = "expired")
        )
        var requestUrl = ""
        var authorization: String? = null
        val engine = MockEngine { request ->
            requestUrl = request.url.toString()
            authorization = request.headers[HttpHeaders.Authorization]
            respond("{}", status = io.ktor.http.HttpStatusCode.Unauthorized)
        }
        val factory = KtorClientFactory(preferences, engine)

        runBlocking {
            factory.client.get("/api/v1/auth/me")
            assertEquals("http://localhost:8080/api/v1/auth/me", requestUrl)
            assertEquals("Bearer expired", authorization)
            assertNull(preferences.preferences.value.authToken)
        }

        factory.client.close()
    }

    @Test
    fun loginRequestDoesNotSendBearerToken() {
        val preferences = TestPreferencesRepository(
            AppPreferences(serverUrl = "http://localhost:8080", authToken = "existing")
        )
        var authorization: String? = null
        val engine = MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val factory = KtorClientFactory(preferences, engine)

        runBlocking {
            factory.client.post("/api/v1/auth/login")
            assertNull(authorization)
        }

        factory.client.close()
    }

    private class TestPreferencesRepository(initial: AppPreferences) : AppPreferencesRepository {
        val preferences = MutableStateFlow(initial)
        override val preferencesFlow: Flow<AppPreferences> = preferences

        override suspend fun updateServerUrl(serverUrl: String) {
            preferences.value = preferences.value.copy(serverUrl = serverUrl)
        }

        override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) {
            preferences.value = preferences.value.copy(
                authToken = authToken,
                currentUsername = currentUsername,
                currentDisplayName = currentDisplayName
            )
        }

        override suspend fun clearAuthToken() {
            preferences.value = preferences.value.copy(authToken = null)
        }

        override suspend fun clearSession() {
            preferences.value = preferences.value.copy(authToken = null)
        }
    }
}
