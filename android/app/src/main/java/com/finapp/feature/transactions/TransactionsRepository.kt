package com.finapp.feature.transactions

import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountsResponse
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.TransactionDto
import com.finapp.core.network.dto.TransactionRequest
import com.finapp.core.network.dto.TransactionsResponse
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

data class TransactionQuery(
    val filters: TransactionFilters = TransactionFilters(),
    val page: Int = 0,
    val size: Int = DEFAULT_TRANSACTION_PAGE_SIZE
) {
    fun parameters(): Map<String, String> = buildMap {
        filters.accountId?.let { put("accountId", it) }
        filters.categoryId?.let { put("categoryId", it) }
        filters.type?.let { put("type", it) }
        filters.dateFrom.takeIf(String::isNotBlank)?.let { put("dateFrom", it) }
        filters.dateTo.takeIf(String::isNotBlank)?.let { put("dateTo", it) }
        filters.search.takeIf(String::isNotBlank)?.let { put("search", it) }
        put("page", page.coerceAtLeast(0).toString())
        put("size", this@TransactionQuery.size.coerceIn(1, MAX_TRANSACTION_PAGE_SIZE).toString())
    }

    companion object {
        const val DEFAULT_TRANSACTION_PAGE_SIZE = 50
        const val MAX_TRANSACTION_PAGE_SIZE = 200
    }
}

interface TransactionsRepository {
    suspend fun getTransactions(query: TransactionQuery): ApiResult<TransactionsResponse>
    suspend fun getAccounts(): ApiResult<List<AccountDto>>
    suspend fun getCategories(type: String?): ApiResult<List<CategoryDto>>
    suspend fun createTransaction(request: TransactionRequest): ApiResult<TransactionDto>
    suspend fun updateTransaction(id: String, request: TransactionRequest): ApiResult<TransactionDto>
    suspend fun deleteTransaction(id: String): ApiResult<Unit>
}

class KtorTransactionsRepository(private val clientFactory: KtorClientFactory) : TransactionsRepository {
    override suspend fun getTransactions(query: TransactionQuery): ApiResult<TransactionsResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/transactions") {
                query.parameters().forEach { (key, value) -> parameter(key, value) }
            }
        }

    override suspend fun getAccounts(): ApiResult<List<AccountDto>> = when (
        val result = clientFactory.client.apiCall<AccountsResponse>(clientFactory.serializer()) {
            get("/api/v1/accounts")
        }
    ) {
        is ApiResult.Success -> ApiResult.Success(result.value.accounts)
        is ApiResult.Error -> result
    }

    override suspend fun getCategories(type: String?): ApiResult<List<CategoryDto>> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/categories") {
                type?.let { parameter("type", it) }
            }
        }

    override suspend fun createTransaction(request: TransactionRequest): ApiResult<TransactionDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            post("/api/v1/transactions") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun updateTransaction(id: String, request: TransactionRequest): ApiResult<TransactionDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            put("/api/v1/transactions/$id") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }
    override suspend fun deleteTransaction(id: String): ApiResult<Unit> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            delete("/api/v1/transactions/$id")
        }
}

val transactionsFeatureModule = module {
    single<TransactionsRepository> { KtorTransactionsRepository(get()) }
    viewModelOf(::TransactionsViewModel)
}
