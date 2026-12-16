package com.finapp

import com.fasterxml.jackson.databind.ObjectMapper
import com.finapp.config.OpenApiConfig
import io.swagger.v3.oas.models.OpenAPI
import java.math.BigDecimal
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient

class ApplicationContextIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @Autowired
    private lateinit var openApi: OpenAPI

    @Test
    fun `application context loads and connects to postgresql`() {
        val result = jdbcClient.sql("SELECT 1").query(Int::class.java).single()
        assertThat(result).isEqualTo(1)
    }

    @Test
    fun `flyway applies V1 init schema with all required tables`() {
        val appliedVersions =
            jdbcClient
                .sql("SELECT version FROM flyway_schema_history WHERE success = TRUE ORDER BY installed_rank")
                .query(String::class.java)
                .list()
        assertThat(appliedVersions).containsExactly("1")

        val tables =
            jdbcClient
                .sql(
                    """
                    SELECT table_name
                    FROM information_schema.tables
                    WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                    """.trimIndent()
                )
                .query(String::class.java)
                .list()

        assertThat(tables).contains(
            "users",
            "accounts",
            "categories",
            "category_rules",
            "import_batches",
            "transactions",
            "flyway_schema_history"
        )
    }

    @Test
    fun `spring context wires money jackson module and OpenAPI bearerAuth scheme`() {
        val json = objectMapper.writeValueAsString(mapOf("balance" to BigDecimal("1250.5")))
        assertThat(json).isEqualTo("""{"balance":"1250.50"}""")
        assertThat(openApi.components.securitySchemes).containsKey(OpenApiConfig.BEARER_SCHEME_NAME)
    }
}
