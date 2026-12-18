package com.finapp.feature.accounts

import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountRequest
import com.finapp.core.network.dto.AccountsResponse
import com.finapp.core.network.dto.UpdateAccountRequest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType

interface AccountsRepository {
    suspend fun getAccounts(): ApiResult<AccountsResponse>

    suspend fun createAccount(request: AccountRequest): ApiResult<AccountDto>

    suspend fun updateAccount(id: String, request: UpdateAccountRequest): ApiResult<AccountDto>

    suspend fun deleteAccount(id: String): ApiResult<Unit>
}

class KtorAccountsRepository(private val clientFactory: KtorClientFactory) : AccountsRepository {
    override suspend fun getAccounts(): ApiResult<AccountsResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/accounts")
        }

    override suspend fun createAccount(request: AccountRequest): ApiResult<AccountDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            post("/api/v1/accounts") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun updateAccount(id: String, request: UpdateAccountRequest): ApiResult<AccountDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            put("/api/v1/accounts/$id") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun deleteAccount(id: String): ApiResult<Unit> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            delete("/api/v1/accounts/$id")
        }
}
