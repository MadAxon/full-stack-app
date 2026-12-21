package com.finapp.feature.budgets

import com.finapp.core.network.KtorClientFactory
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KtorBudgetsRepositoryTest {
    @Test
    fun `budget request includes selected month and excludes unbudgeted categories`() {
        var url = ""
        val repository = repository { request ->
            url = request.url.toString()
            respond(
                content = """{"month":"2026-12","totalLimit":"0.00","totalSpent":"0.00","items":[]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }

        runBlocking { repository.getBudgets(YearMonth.of(2026, 12)) }

        assertTrue(url.contains("month=2026-12"))
        assertTrue(url.contains("includeUnbudgeted=false"))
    }

    @Test
    fun `budget reset sends explicit null monthly limit`() {
        var body = ""
        val repository = repository { request ->
            body = request.body.toString()
            respond(
                """{
                    "id":"id",
                    "name":"Food",
                    "type":"EXPENSE",
                    "color":"#ffffff",
                    "icon":"food",
                    "isSystem":false,
                    "monthlyLimit":null
                }""",
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }

        runBlocking { repository.updateCategoryLimit("category", null) }

        assertTrue(body.contains("monthlyLimit"))
        assertTrue(body.contains("null"))
    }

    @Test
    fun `category rules use contract endpoint`() {
        var path = ""
        val repository = repository { request ->
            path = request.url.encodedPath
            respond("[]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }

        runBlocking { repository.getRules() }

        assertEquals("/api/v1/category-rules", path)
    }

    private fun repository(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData
    ): KtorBudgetsRepository {
        val engine = MockEngine { request -> handler(this, request) }
        val preferences = object : AppPreferencesRepository {
            override val preferencesFlow: Flow<AppPreferences> = MutableStateFlow(
                AppPreferences(serverUrl = "http://localhost:8080", authToken = "test-token")
            )
            override suspend fun updateServerUrl(serverUrl: String) = Unit
            override suspend fun saveSession(authToken: String, currentUsername: String, currentDisplayName: String) =
                Unit
            override suspend fun clearAuthToken() = Unit
            override suspend fun clearSession() = Unit
        }
        return KtorBudgetsRepository(KtorClientFactory(preferences, engine))
    }
}
