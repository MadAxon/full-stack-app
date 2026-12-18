package com.finapp.core.network

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    data class Error(
        val code: String?,
        val message: String,
        val httpStatus: Int? = null,
        val isNetworkError: Boolean = false
    ) : ApiResult<Nothing>
}
