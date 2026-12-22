package com.finapp

import java.math.BigDecimal
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class AllocationIntegrityIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Test
    fun `reassigning an allocation validates the old and new parent transactions`() {
        val token = registerUser("alloc_integrity_${UUID.randomUUID().toString().take(8)}")
        val userId = fetchUserId(token)
        val accountId = createAccount(token)
        val sourceCategoryId = createExpenseCategory(token, "Исходная категория")
        val targetCategoryId = createExpenseCategory(token, "Целевая категория")
        val sourceTransactionId = createExpense(token, accountId, sourceCategoryId, "Исходная покупка")
        val targetTransactionId = createExpense(token, accountId, targetCategoryId, "Целевая покупка")
        val sourceAllocationId = jdbcClient
            .sql("SELECT id FROM expense_allocations WHERE transaction_id = :transactionId")
            .param("transactionId", sourceTransactionId)
            .query(UUID::class.java)
            .single()

        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbcClient.sql("UPDATE expense_allocations SET transaction_id = :targetId WHERE id = :allocationId")
                    .param("targetId", targetTransactionId)
                    .param("allocationId", sourceAllocationId)
                    .update()
                jdbcClient.sql(
                    "UPDATE transactions SET amount = 200.00 WHERE id = :transactionId AND user_id = :userId"
                )
                    .param("transactionId", targetTransactionId)
                    .param("userId", userId)
                    .update()
            }
        }.hasStackTraceContaining("must have positive allocations summing to its amount")

        assertThat(
            jdbcClient.sql("SELECT transaction_id FROM expense_allocations WHERE id = :allocationId")
                .param("allocationId", sourceAllocationId)
                .query(UUID::class.java)
                .single()
        ).isEqualTo(sourceTransactionId)
        assertThat(
            jdbcClient.sql("SELECT amount FROM transactions WHERE id = :transactionId")
                .param("transactionId", targetTransactionId)
                .query(BigDecimal::class.java)
                .single()
        ).isEqualByComparingTo("100.00")
    }

    private fun registerUser(username: String): String {
        val response = mockMvc.perform(
            post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"$username","password":"secret123"}""")
        ).andExpect(status().isCreated).andReturn()
        return objectMapper.readTree(response.response.contentAsString)["accessToken"].asText()
    }

    private fun fetchUserId(token: String): UUID {
        val response = mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isOk)
            .andReturn()
        return UUID.fromString(objectMapper.readTree(response.response.contentAsString)["id"].asText())
    }

    private fun createAccount(token: String): UUID {
        val response = mockMvc.perform(
            post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Карта","type":"CARD","initialBalance":"1000.00"}""")
        ).andExpect(status().isCreated).andReturn()
        return UUID.fromString(objectMapper.readTree(response.response.contentAsString)["id"].asText())
    }

    private fun createExpenseCategory(token: String, name: String): UUID {
        val response = mockMvc.perform(
            post("/api/v1/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"$name","type":"EXPENSE","color":"#4CAF50","icon":"category"}""")
        ).andExpect(status().isCreated).andReturn()
        return UUID.fromString(objectMapper.readTree(response.response.contentAsString)["id"].asText())
    }

    private fun createExpense(token: String, accountId: UUID, categoryId: UUID, description: String): UUID {
        val response = mockMvc.perform(
            post("/api/v1/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"EXPENSE","accountId":"$accountId","categoryId":"$categoryId",""" +
                        """"amount":"100.00","occurredOn":"2026-12-05","description":"$description"}"""
                )
        ).andExpect(status().isCreated).andReturn()
        return UUID.fromString(objectMapper.readTree(response.response.contentAsString)["id"].asText())
    }
}
