package com.finapp.core.network

import com.finapp.core.preferences.AppPreferencesRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

class KtorClientFactory(private val preferencesRepository: AppPreferencesRepository, engine: HttpClientEngine? = null) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
    }

    private val dynamicPreferencesPlugin = createClientPlugin("DynamicPreferences") {
        onRequest { request, _ ->
            val preferences = preferencesRepository.preferencesFlow.first()
            val serverUrl = URLBuilder(preferences.serverUrl).build()
            request.url.protocol = serverUrl.protocol
            request.url.host = serverUrl.host
            request.url.port = serverUrl.port

            val path = request.url.build().encodedPath
            request.headers.remove(HttpHeaders.Authorization)
            if (path.startsWith("/api/v1/") && path !in PUBLIC_PATHS && preferences.authToken != null) {
                request.headers.append(HttpHeaders.Authorization, "Bearer ${preferences.authToken}")
            }
        }
        onResponse { response ->
            val path = response.call.request.url.encodedPath
            if (response.status == HttpStatusCode.Unauthorized && isProtectedPath(path)) {
                preferencesRepository.clearAuthToken()
            }
        }
    }

    val client: HttpClient = if (engine == null) {
        HttpClient(OkHttp) { configureClient(this) }
    } else {
        HttpClient(engine) { configureClient(this) }
    }

    private fun configureClient(config: io.ktor.client.HttpClientConfig<*>) {
        config.apply {
            install(DefaultRequest) {
                url(DEFAULT_SERVER_URL)
            }
            install(ContentNegotiation) {
                json(json)
            }
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
                requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
            }
            install(Logging) {
                level = LogLevel.HEADERS
                sanitizeHeader { header -> header.equals(HttpHeaders.Authorization, ignoreCase = true) }
            }
            install(dynamicPreferencesPlugin)
            expectSuccess = false
        }
    }

    internal suspend fun request(
        path: String,
        method: HttpMethod,
        timeoutMillis: Long? = null,
        configure: HttpRequestBuilder.() -> Unit = {}
    ): HttpResponse = client.request(path) {
        this.method = method
        if (timeoutMillis != null) {
            timeout { requestTimeoutMillis = timeoutMillis }
        }
        configure()
    }

    internal fun serializer(): Json = json

    companion object {
        const val CONNECT_TIMEOUT_MILLIS = 5_000L
        const val REQUEST_TIMEOUT_MILLIS = 15_000L
        const val CSV_REQUEST_TIMEOUT_MILLIS = 30_000L
        const val DEFAULT_SERVER_URL = "http://10.0.2.2:8080"

        private val PUBLIC_PATHS = setOf(
            "/api/v1/auth/login",
            "/api/v1/auth/register",
            "/actuator/health"
        )

        private fun isProtectedPath(path: String): Boolean = path.startsWith("/api/v1/") && path !in PUBLIC_PATHS
    }
}
