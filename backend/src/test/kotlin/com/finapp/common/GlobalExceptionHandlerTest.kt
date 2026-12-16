package com.finapp.common

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.finapp.config.WebConfig
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.NotBlank
import java.math.BigDecimal
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.servlet.resource.NoResourceFoundException

class GlobalExceptionHandlerTest {
    private val objectMapper =
        ObjectMapper()
            .registerKotlinModule()
            .registerModule(JavaTimeModule())
            .registerModule(WebConfig().moneyJacksonModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)

    private val mockMvc =
        MockMvcBuilders
            .standaloneSetup(StubErrorController())
            .setControllerAdvice(GlobalExceptionHandler())
            .setMessageConverters(MappingJackson2HttpMessageConverter(objectMapper))
            .build()

    @Test
    fun `maps ApiException subclasses to ErrorResponse with proper HTTP status`() {
        mockMvc.perform(get("/test/unauthorized"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
            .andExpect(jsonPath("$.message").value("Неверный логин или пароль"))
            .andExpect(jsonPath("$.timestamp").isString)

        mockMvc.perform(get("/test/not-found"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("NOT_FOUND"))

        mockMvc.perform(get("/test/conflict"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("USERNAME_ALREADY_EXISTS"))
    }

    @Test
    fun `maps validation errors, method param validation, and invalid money JSON to 400 VALIDATION_ERROR`() {
        mockMvc.perform(
            post("/test/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"","amount":"100.00"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.details[0].field").value("name"))

        mockMvc.perform(
            post("/test/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"test","amount":"12.345"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.details[0].field").value("amount"))

        mockMvc.perform(get("/test/param-validation").param("size", "201"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.details[0].reason").value("не более 200"))

        mockMvc.perform(get("/test/param-validation"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.details[0].field").value("size"))
    }

    @Test
    fun `maps Spring MVC 404, 405, 415 and 413 exceptions to ErrorResponse`() {
        mockMvc.perform(get("/test/missing-resource"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("NOT_FOUND"))

        mockMvc.perform(post("/test/unauthorized"))
            .andExpect(status().isMethodNotAllowed)
            .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))

        mockMvc.perform(
            post("/test/validate")
                .contentType(MediaType.TEXT_PLAIN)
                .content("plain text")
        )
            .andExpect(status().isUnsupportedMediaType)
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))

        mockMvc.perform(get("/test/too-large"))
            .andExpect(status().isPayloadTooLarge)
            .andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"))
    }

    @Test
    fun `maps unexpected exception to 500 INTERNAL_ERROR without leaking internal details`() {
        mockMvc.perform(get("/test/boom"))
            .andExpect(status().isInternalServerError)
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.message").value("Внутренняя ошибка сервера"))
    }

    private data class ValidatedRequest(
        @field:NotBlank(message = "не должно быть пустым")
        val name: String,
        val amount: BigDecimal
    )

    @RestController
    private class StubErrorController {
        @GetMapping("/test/unauthorized")
        fun unauthorized(): Nothing = throw UnauthorizedException(
            message = "Неверный логин или пароль",
            code = "INVALID_CREDENTIALS"
        )

        @GetMapping("/test/not-found")
        fun notFound(): Nothing = throw NotFoundException()

        @GetMapping("/test/conflict")
        fun conflict(): Nothing = throw ConflictException(
            message = "Пользователь уже существует",
            code = "USERNAME_ALREADY_EXISTS"
        )

        @PostMapping("/test/validate")
        fun validate(@Valid @RequestBody body: ValidatedRequest): ValidatedRequest = body

        @GetMapping("/test/param-validation")
        fun validateParam(@RequestParam @Max(200, message = "не более 200") size: Int): Int = size

        @GetMapping("/test/missing-resource")
        fun missingResource(): Nothing = throw NoResourceFoundException(HttpMethod.GET, "/test/missing-resource")

        @GetMapping("/test/too-large")
        fun tooLarge(): Nothing = throw MaxUploadSizeExceededException(5_242_880L)

        @GetMapping("/test/boom")
        fun boom(): Nothing = error("Sensitive internal database detail")
    }
}
