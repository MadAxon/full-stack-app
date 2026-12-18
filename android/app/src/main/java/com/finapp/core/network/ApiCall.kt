package com.finapp.core.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import java.io.IOException
import kotlinx.serialization.json.Json

suspend inline fun <reified T> HttpClient.apiCall(
    json: Json,
    crossinline request: suspend HttpClient.() -> HttpResponse
): ApiResult<T> = try {
    val response = request(this)
    if (response.status.value in 200..299) {
        ApiResult.Success(response.body<T>())
    } else {
        val bodyText = response.bodyAsText()
        val errorResponse = runCatching {
            json.decodeFromString<ErrorResponse>(bodyText)
        }.getOrNull()
        ApiResult.Error(
            code = errorResponse?.code,
            message = errorResponse?.message ?: bodyText.ifBlank { response.status.description },
            httpStatus = response.status.value
        )
    }
} catch (exception: HttpRequestTimeoutException) {
    ApiResult.Error(code = null, message = exception.message.orEmpty(), isNetworkError = true)
} catch (exception: IOException) {
    ApiResult.Error(code = null, message = exception.message.orEmpty(), isNetworkError = true)
}
