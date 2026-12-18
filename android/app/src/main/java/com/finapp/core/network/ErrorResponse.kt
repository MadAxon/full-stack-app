package com.finapp.core.network

import kotlinx.serialization.Serializable

@Serializable
data class ErrorResponse(
    val code: String,
    val message: String,
    val timestamp: String? = null,
    val details: List<ErrorDetail> = emptyList()
)

@Serializable
data class ErrorDetail(val field: String, val reason: String)
