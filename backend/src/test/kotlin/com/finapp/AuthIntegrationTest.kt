package com.finapp

import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AuthIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Test
    fun `register creates user with system fallback categories and rejects duplicate username`() {
        val username = "user_${UUID.randomUUID().toString().take(8)}"

        val registerResult =
            mockMvc.perform(
                post("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"username":"$username","password":"secret123","displayName":"Тест"}""")
            )
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.accessToken").isNotEmpty)
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresInSeconds").value(86400))
                .andExpect(jsonPath("$.user.username").value(username))
                .andExpect(jsonPath("$.user.displayName").value("Тест"))
                .andExpect(jsonPath("$.user.currency").value("RUB"))
                .andReturn()

        val responseJson = objectMapper.readTree(registerResult.response.contentAsString)
        val userId = UUID.fromString(responseJson["user"]["id"].asText())

        val fallbackCategories =
            jdbcClient
                .sql(
                    """
                    SELECT name || ':' || type || ':' || is_system
                    FROM categories
                    WHERE user_id = :userId
                    ORDER BY type
                    """.trimIndent()
                )
                .param("userId", userId)
                .query(String::class.java)
                .list()
        assertThat(fallbackCategories).containsExactly("Прочее:EXPENSE:true", "Прочие доходы:INCOME:true")

        mockMvc.perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"${username.uppercase()}","password":"secret123"}""")
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("USERNAME_ALREADY_EXISTS"))
    }

    @Test
    fun `login works case-insensitively, rejects wrong password, and me returns current user`() {
        val username = "login_${UUID.randomUUID().toString().take(8)}"
        val registerResult =
            mockMvc.perform(
                post("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"username":"$username","password":"secret123"}""")
            )
                .andExpect(status().isCreated)
                .andReturn()

        val userId = objectMapper.readTree(registerResult.response.contentAsString)["user"]["id"].asText()

        val loginResult =
            mockMvc.perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"username":"${username.uppercase()}","password":"secret123"}""")
            )
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.accessToken").isNotEmpty)
                .andReturn()

        val loginToken = objectMapper.readTree(loginResult.response.contentAsString)["accessToken"].asText()

        mockMvc.perform(
            get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $loginToken")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(userId))
            .andExpect(jsonPath("$.username").value(username))
            .andExpect(jsonPath("$.displayName").value(username))
            .andExpect(jsonPath("$.currency").value("RUB"))

        mockMvc.perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"$username","password":"wrong-password"}""")
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
    }

    @Test
    fun `protected endpoints return 401 without or with invalid JWT and public endpoints remain open`() {
        mockMvc.perform(get("/api/v1/auth/me"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))

        mockMvc.perform(
            get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token")
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))

        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk)

        mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk)

        mockMvc.perform(get("/swagger-ui.html"))
            .andExpect(status().is3xxRedirection)
    }
}
