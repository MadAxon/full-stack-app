package com.finapp.feature.auth

import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.AuthResponse
import com.finapp.core.network.dto.HealthResponse
import com.finapp.core.network.dto.LoginRequest
import com.finapp.core.network.dto.RegisterRequest
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType

interface AuthRepository {
    suspend fun login(username: String, password: String): ApiResult<AuthResponse>

    suspend fun register(username: String, password: String, displayName: String?): ApiResult<AuthResponse>

    suspend fun checkHealth(): ApiResult<HealthResponse>
}

class KtorAuthRepository(private val clientFactory: KtorClientFactory) : AuthRepository {
    override suspend fun login(username: String, password: String): ApiResult<AuthResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            post("/api/v1/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(LoginRequest(username = username, password = password))
            }
        }

    override suspend fun register(username: String, password: String, displayName: String?): ApiResult<AuthResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            post("/api/v1/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(RegisterRequest(username = username, password = password, displayName = displayName))
            }
        }

    override suspend fun checkHealth(): ApiResult<HealthResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/actuator/health")
        }
}
