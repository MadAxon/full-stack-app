package com.finapp.feature.budgets

import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.BudgetsResponse
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRequest
import com.finapp.core.network.dto.CategoryRuleDto
import com.finapp.core.network.dto.CategoryRuleRequest
import com.finapp.core.network.dto.UpdateCategoryBudgetRequest
import com.finapp.core.network.dto.UpdateCategoryRequest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.time.YearMonth
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

interface BudgetsRepository {
    suspend fun getBudgets(month: YearMonth): ApiResult<BudgetsResponse>
    suspend fun getCategories(type: String? = null): ApiResult<List<CategoryDto>>
    suspend fun createCategory(request: CategoryRequest): ApiResult<CategoryDto>
    suspend fun updateCategory(id: String, request: UpdateCategoryRequest): ApiResult<CategoryDto>
    suspend fun updateCategoryLimit(id: String, limit: java.math.BigDecimal?): ApiResult<CategoryDto>
    suspend fun deleteCategory(id: String, reassignToCategoryId: String?): ApiResult<Unit>
    suspend fun getRules(): ApiResult<List<CategoryRuleDto>>
    suspend fun createRule(request: CategoryRuleRequest): ApiResult<CategoryRuleDto>
    suspend fun updateRule(id: String, request: CategoryRuleRequest): ApiResult<CategoryRuleDto>
    suspend fun deleteRule(id: String): ApiResult<Unit>
}

class KtorBudgetsRepository(private val clientFactory: KtorClientFactory) : BudgetsRepository {
    override suspend fun getBudgets(month: YearMonth): ApiResult<BudgetsResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/budgets") {
                parameter("month", month.toString())
                parameter("includeUnbudgeted", "false")
            }
        }

    override suspend fun getCategories(type: String?): ApiResult<List<CategoryDto>> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/categories") {
                type?.let { parameter("type", it) }
            }
        }

    override suspend fun createCategory(request: CategoryRequest): ApiResult<CategoryDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            post("/api/v1/categories") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun updateCategory(id: String, request: UpdateCategoryRequest): ApiResult<CategoryDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            put("/api/v1/categories/$id") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun updateCategoryLimit(id: String, limit: java.math.BigDecimal?): ApiResult<CategoryDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            put("/api/v1/categories/$id/budget") {
                contentType(ContentType.Application.Json)
                setBody(UpdateCategoryBudgetRequest(monthlyLimit = limit))
            }
        }

    override suspend fun deleteCategory(id: String, reassignToCategoryId: String?): ApiResult<Unit> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            delete("/api/v1/categories/$id") {
                reassignToCategoryId?.let { parameter("reassignToCategoryId", it) }
            }
        }

    override suspend fun getRules(): ApiResult<List<CategoryRuleDto>> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/category-rules")
        }

    override suspend fun createRule(request: CategoryRuleRequest): ApiResult<CategoryRuleDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            post("/api/v1/category-rules") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun updateRule(id: String, request: CategoryRuleRequest): ApiResult<CategoryRuleDto> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            put("/api/v1/category-rules/$id") {
                contentType(ContentType.Application.Json)
                setBody(request)
            }
        }

    override suspend fun deleteRule(id: String): ApiResult<Unit> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            delete("/api/v1/category-rules/$id")
        }
}

val budgetsFeatureModule = module {
    single<BudgetsRepository> { KtorBudgetsRepository(get()) }
    viewModelOf(::BudgetsViewModel)
}
