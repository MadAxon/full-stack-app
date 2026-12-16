package com.finapp.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class OpenApiConfig {
    @Bean
    fun finAppOpenApi(): OpenAPI = OpenAPI()
        .info(
            Info()
                .title("Personal Finance API")
                .version("v1")
                .description(
                    "REST API учёта личных финансов. Для проверки защищённых эндпоинтов " +
                        "получите JWT через POST /api/v1/auth/login (демо-аккаунт: demo / demo1234) " +
                        "и укажите токен в кнопке Authorize."
                )
        )
        .addSecurityItem(SecurityRequirement().addList(BEARER_SCHEME_NAME))
        .components(
            Components().addSecuritySchemes(
                BEARER_SCHEME_NAME,
                SecurityScheme()
                    .name(BEARER_SCHEME_NAME)
                    .type(SecurityScheme.Type.HTTP)
                    .scheme("bearer")
                    .bearerFormat("JWT")
            )
        )

    companion object {
        const val BEARER_SCHEME_NAME = "bearerAuth"
    }
}
