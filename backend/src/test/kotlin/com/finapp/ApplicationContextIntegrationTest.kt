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
}
