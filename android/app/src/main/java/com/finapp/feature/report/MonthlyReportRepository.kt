package com.finapp.feature.report

import com.finapp.core.network.ApiResult
import com.finapp.core.network.KtorClientFactory
import com.finapp.core.network.apiCall
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.AccountsResponse
import com.finapp.core.network.dto.MonthlyReportResponse
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

interface MonthlyReportRepository {
    suspend fun getMonthlyReport(month: String, accountId: String?): ApiResult<MonthlyReportResponse>
    suspend fun getAccounts(): ApiResult<List<AccountDto>>
}

class KtorMonthlyReportRepository(private val clientFactory: KtorClientFactory) : MonthlyReportRepository {
    override suspend fun getMonthlyReport(month: String, accountId: String?): ApiResult<MonthlyReportResponse> =
        clientFactory.client.apiCall(clientFactory.serializer()) {
            get("/api/v1/reports/monthly") {
                parameter("month", month)
                accountId?.let { parameter("accountId", it) }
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
}

val reportFeatureModule = module {
    single<MonthlyReportRepository> { KtorMonthlyReportRepository(get()) }
    viewModelOf(::MonthlyReportViewModel)
}
