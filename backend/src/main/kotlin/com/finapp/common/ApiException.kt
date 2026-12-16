package com.finapp.common

import java.time.Instant
import org.springframework.http.HttpStatus

data class ErrorDetail(val field: String, val reason: String)

data class ErrorResponse(
    val code: String,
    val message: String,
    val timestamp: Instant = Instant.now(),
    val details: List<ErrorDetail> = emptyList()
)

open class ApiException(
    val status: HttpStatus,
    val code: String,
    override val message: String,
    val details: List<ErrorDetail> = emptyList()
) : RuntimeException(message)

class BadRequestException(
    message: String,
    code: String = "VALIDATION_ERROR",
    details: List<ErrorDetail> = emptyList()
) : ApiException(HttpStatus.BAD_REQUEST, code, message, details)

class UnauthorizedException(message: String = "Требуется авторизация", code: String = "UNAUTHORIZED") :
    ApiException(HttpStatus.UNAUTHORIZED, code, message)

class NotFoundException(message: String = "Ресурс не найден", code: String = "NOT_FOUND") :
    ApiException(HttpStatus.NOT_FOUND, code, message)

class ConflictException(message: String, code: String = "CONFLICT") : ApiException(HttpStatus.CONFLICT, code, message)
