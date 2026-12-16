package com.finapp

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient

class ApplicationContextIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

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
}
