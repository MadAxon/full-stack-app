package com.finapp.common

import com.fasterxml.jackson.databind.JsonMappingException
import com.fasterxml.jackson.databind.exc.InvalidFormatException
import com.fasterxml.jackson.databind.exc.MismatchedInputException
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import org.springframework.web.servlet.NoHandlerFoundException
import org.springframework.web.servlet.resource.NoResourceFoundException

@RestControllerAdvice
class GlobalExceptionHandler {
    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)

    @ExceptionHandler(ApiException::class)
    fun handleApiException(ex: ApiException): ResponseEntity<ErrorResponse> = ResponseEntity
        .status(ex.status)
        .body(
            ErrorResponse(
                code = ex.code,
                message = ex.message,
                details = ex.details
            )
        )

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleMethodArgumentNotValid(ex: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> {
        val details =
            ex.bindingResult.fieldErrors.map { fieldError ->
                ErrorDetail(
                    field = fieldError.field,
                    reason = fieldError.defaultMessage ?: "некорректное значение"
                )
            }
        return badRequest("Ошибка валидации входных данных", details)
    }

    @ExceptionHandler(HandlerMethodValidationException::class)
    fun handleHandlerMethodValidation(ex: HandlerMethodValidationException): ResponseEntity<ErrorResponse> {
        val details =
            ex.parameterValidationResults.flatMap { result ->
                val fieldName = result.methodParameter.parameterName ?: "parameter"
                result.resolvableErrors.map { error ->
                    ErrorDetail(
                        field = fieldName,
                        reason = error.defaultMessage ?: "некорректное значение"
                    )
                }
            }
        return badRequest("Ошибка валидации параметров запроса", details)
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolation(ex: ConstraintViolationException): ResponseEntity<ErrorResponse> {
        val details =
            ex.constraintViolations.map { violation ->
                ErrorDetail(
                    field = violation.propertyPath.toString(),
                    reason = violation.message
                )
            }
        return badRequest("Ошибка валидации параметров запроса", details)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadable(ex: HttpMessageNotReadableException): ResponseEntity<ErrorResponse> {
        val details =
            when (val cause = ex.cause) {
                is InvalidFormatException -> extractJsonDetails(cause, "некорректный формат значения")
                is MismatchedInputException -> extractJsonDetails(cause, "некорректный тип значения")
                else -> emptyList()
            }
        return badRequest("Некорректный формат JSON в запросе", details)
    }

    @ExceptionHandler(
        MissingServletRequestParameterException::class,
        MissingServletRequestPartException::class,
        MethodArgumentTypeMismatchException::class
    )
    fun handleRequestBindingError(ex: Exception): ResponseEntity<ErrorResponse> = when (ex) {
        is MissingServletRequestParameterException -> badRequest(
            message = "Отсутствует обязательный параметр запроса",
            details = listOf(ErrorDetail(field = ex.parameterName, reason = "параметр обязателен"))
        )
        is MissingServletRequestPartException -> badRequest(
            message = "Отсутствует обязательная часть multipart-запроса",
            details = listOf(ErrorDetail(field = ex.requestPartName, reason = "часть запроса обязательна"))
        )
        is MethodArgumentTypeMismatchException -> badRequest(
            message = "Некорректный тип параметра запроса",
            details = listOf(ErrorDetail(field = ex.name, reason = "некорректное значение"))
        )
        else -> badRequest("Некорректные параметры запроса")
    }

    @ExceptionHandler(NoResourceFoundException::class, NoHandlerFoundException::class)
    fun handleNotFound(@Suppress("UNUSED_PARAMETER") ex: Exception): ResponseEntity<ErrorResponse> = ResponseEntity
        .status(HttpStatus.NOT_FOUND)
        .body(
            ErrorResponse(
                code = "NOT_FOUND",
                message = "Маршрут или ресурс не найден"
            )
        )

    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun handleMethodNotSupported(ex: HttpRequestMethodNotSupportedException): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.METHOD_NOT_ALLOWED)
            .body(
                ErrorResponse(
                    code = "METHOD_NOT_ALLOWED",
                    message = "HTTP-метод ${ex.method} не поддерживается для данного маршрута"
                )
            )

    @ExceptionHandler(HttpMediaTypeNotSupportedException::class)
    fun handleMediaTypeNotSupported(
        @Suppress("UNUSED_PARAMETER") ex: HttpMediaTypeNotSupportedException
    ): ResponseEntity<ErrorResponse> = ResponseEntity
        .status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        .body(
            ErrorResponse(
                code = "UNSUPPORTED_MEDIA_TYPE",
                message = "Неподдерживаемый тип содержимого запроса"
            )
        )

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleMaxUploadSizeExceeded(
        @Suppress("UNUSED_PARAMETER") ex: MaxUploadSizeExceededException
    ): ResponseEntity<ErrorResponse> = ResponseEntity
        .status(HttpStatus.PAYLOAD_TOO_LARGE)
        .body(
            ErrorResponse(
                code = "PAYLOAD_TOO_LARGE",
                message = "Размер загружаемого файла превышает допустимый лимит 5 МБ"
            )
        )

    @ExceptionHandler(Exception::class)
    fun handleUnexpectedException(ex: Exception): ResponseEntity<ErrorResponse> {
        logger.error("Unhandled exception during request processing", ex)
        return ResponseEntity
            .status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(
                ErrorResponse(
                    code = "INTERNAL_ERROR",
                    message = "Внутренняя ошибка сервера"
                )
            )
    }

    private fun badRequest(message: String, details: List<ErrorDetail> = emptyList()): ResponseEntity<ErrorResponse> =
        ResponseEntity
            .status(HttpStatus.BAD_REQUEST)
            .body(
                ErrorResponse(
                    code = "VALIDATION_ERROR",
                    message = message,
                    details = details
                )
            )

    private fun extractJsonDetails(cause: JsonMappingException, reason: String): List<ErrorDetail> {
        val fieldPath = cause.path.joinToString(".") { ref -> ref.fieldName ?: "[${ref.index}]" }
        return if (fieldPath.isNotBlank()) {
            listOf(ErrorDetail(field = fieldPath, reason = reason))
        } else {
            emptyList()
        }
    }
}
