package com.finapp

import java.math.BigDecimal
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AccountAndCategoryIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Test
    fun `accounts CRUD calculates totalBalance, checks duplicate names, and isolates users`() {
        val tokenA = registerUserAndGetToken("acc_a_${randomSuffix()}")
        val tokenB = registerUserAndGetToken("acc_b_${randomSuffix()}")

        val cardId = createAccount(tokenA, "Основная карта", "CARD", "10000.00")
        val cashId = createAccount(tokenA, "Наличные", "CASH", null)

        mockMvc.perform(
            post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"основная карта","type":"CARD"}""")
        ).andExpect(status().isConflict)

        mockMvc.perform(get("/api/v1/accounts").header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalBalance").value("10000.00"))
            .andExpect(jsonPath("$.accounts.length()").value(2))

        mockMvc.perform(
            put("/api/v1/accounts/$cardId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenB")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Чужой","type":"CARD"}""")
        ).andExpect(status().isNotFound)

        mockMvc.perform(
            put("/api/v1/accounts/$cardId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Карта Мир","type":"CREDIT"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.name").value("Карта Мир"))
            .andExpect(jsonPath("$.type").value("CREDIT"))
            .andExpect(jsonPath("$.balance").value("10000.00"))

        mockMvc.perform(delete("/api/v1/accounts/$cashId").header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA"))
            .andExpect(status().isNoContent)
    }

    @Test
    fun `deleting account with transactions returns 409 ACCOUNT_HAS_TRANSACTIONS`() {
        val token = registerUserAndGetToken("acc_tx_${randomSuffix()}")
        val userId = fetchUserIdByToken(token)
        val cardId = createAccount(token, "Карта", "CARD", "500.00")
        val fallbackCatId = fetchSystemCategoryId(userId, "EXPENSE")

        jdbcClient
            .sql(
                """
                WITH inserted AS (
                    INSERT INTO transactions (id, user_id, type, account_id, category_id, amount, occurred_on, description)
                    VALUES (:id, :userId, 'EXPENSE', :accountId, :categoryId, 100.00, CURRENT_DATE, 'Test')
                    RETURNING id
                )
                INSERT INTO expense_allocations (id, transaction_id, category_id, amount)
                SELECT :allocationId, inserted.id, :categoryId, 100.00 FROM inserted
                """.trimIndent()
            )
            .param("id", UUID.randomUUID())
            .param("allocationId", UUID.randomUUID())
            .param("userId", userId)
            .param("accountId", UUID.fromString(cardId))
            .param("categoryId", fallbackCatId)
            .update()

        mockMvc.perform(delete("/api/v1/accounts/$cardId").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("ACCOUNT_HAS_TRANSACTIONS"))
    }

    @Test
    fun `categories validate budget limits and protect system categories`() {
        val token = registerUserAndGetToken("cat_${randomSuffix()}")
        val userId = fetchUserIdByToken(token)
        val systemExpenseId = fetchSystemCategoryId(userId, "EXPENSE")
        val systemIncomeId = fetchSystemCategoryId(userId, "INCOME")

        mockMvc.perform(
            post("/api/v1/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"name":"Бонус","type":"INCOME","color":"#4CAF50","icon":"star","monthlyLimit":"1000.00"}"""
                )
        ).andExpect(status().isBadRequest)

        val foodId = createExpenseCategory(token, "Продукты", "25000.00")

        mockMvc.perform(
            put("/api/v1/categories/$foodId/budget")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"monthlyLimit":"30000.00"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.monthlyLimit").value("30000.00"))

        mockMvc.perform(
            put("/api/v1/categories/$foodId/budget")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"monthlyLimit":null}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.monthlyLimit").isEmpty)

        mockMvc.perform(
            put("/api/v1/categories/$systemExpenseId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Другое","color":"#9E9E9E","icon":"category"}""")
        ).andExpect(status().isBadRequest)

        mockMvc.perform(
            delete("/api/v1/categories/$systemIncomeId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        )
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("SYSTEM_CATEGORY_PROTECTED"))
    }

    @Suppress("LongMethod")
    @Test
    fun `deleting category in use requires reassignToCategoryId and moves transactions`() {
        val token = registerUserAndGetToken("cat_del_${randomSuffix()}")
        val userId = fetchUserIdByToken(token)
        val systemExpenseId = fetchSystemCategoryId(userId, "EXPENSE")
        val foodId = createExpenseCategory(token, "Еда", "10000.00")
        val accountId = UUID.fromString(createAccount(token, "Card", "CARD", "0.00"))
        val txId = UUID.randomUUID()

        jdbcClient
            .sql(
                """
                WITH inserted AS (
                    INSERT INTO transactions (id, user_id, type, account_id, category_id, amount, occurred_on, description)
                    VALUES (:id, :userId, 'EXPENSE', :accountId, NULL, 500.00, CURRENT_DATE, 'Food')
                    RETURNING id
                )
                INSERT INTO expense_allocations (id, transaction_id, category_id, amount)
                SELECT :sourceAllocationId, inserted.id, :sourceCategoryId, 200.00 FROM inserted
                UNION ALL
                SELECT :targetAllocationId, inserted.id, :targetCategoryId, 300.00 FROM inserted
                """.trimIndent()
            )
            .param("id", txId)
            .param("sourceAllocationId", UUID.randomUUID())
            .param("targetAllocationId", UUID.randomUUID())
            .param("userId", userId)
            .param("accountId", accountId)
            .param("sourceCategoryId", UUID.fromString(foodId))
            .param("targetCategoryId", systemExpenseId)
            .update()

        mockMvc.perform(delete("/api/v1/categories/$foodId").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CATEGORY_IN_USE"))

        mockMvc.perform(
            delete("/api/v1/categories/$foodId")
                .param("reassignToCategoryId", systemExpenseId.toString())
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        ).andExpect(status().isNoContent)

        val mergedAllocation = jdbcClient
            .sql(
                "SELECT amount FROM expense_allocations " +
                    "WHERE transaction_id = :transactionId AND category_id = :categoryId"
            )
            .param("transactionId", txId)
            .param("categoryId", systemExpenseId)
            .query(BigDecimal::class.java)
            .single()
        assertThat(mergedAllocation).isEqualByComparingTo("500.00")
        val transactionCount = jdbcClient.sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId")
            .param("userId", userId)
            .query(Int::class.java)
            .single()
        val unchangedTimestampCount = jdbcClient.sql(
            "SELECT COUNT(*) FROM transactions " +
                "WHERE user_id = :userId AND id <> :transactionId AND updated_at < now() - INTERVAL '1 second'"
        ).param("userId", userId).param("transactionId", txId).query(Int::class.java).single()
        assertThat(transactionCount).isEqualTo(1)
        assertThat(unchangedTimestampCount).isZero()
        assertThat(
            jdbcClient.sql("SELECT COUNT(*) FROM expense_allocations WHERE transaction_id = :transactionId")
                .param("transactionId", txId)
                .query(Int::class.java)
                .single()
        ).isEqualTo(1)
    }

    @Test
    fun `category rules CRUD validates direction match, sorts by priority, and isolates users`() {
        val tokenA = registerUserAndGetToken("rule_a_${randomSuffix()}")
        val tokenB = registerUserAndGetToken("rule_b_${randomSuffix()}")
        val userAId = fetchUserIdByToken(tokenA)
        val expenseCatId = fetchSystemCategoryId(userAId, "EXPENSE")
        val incomeCatId = fetchSystemCategoryId(userAId, "INCOME")

        mockMvc.perform(
            post("/api/v1/category-rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"categoryId":"$expenseCatId","keyword":"зарплата","direction":"INCOME","priority":10}""")
        ).andExpect(status().isBadRequest)

        val ruleId = createRule(tokenA, expenseCatId, "пятерочка", "EXPENSE", 50)
        createRule(tokenA, incomeCatId, "зарплата", "INCOME", 10)

        mockMvc.perform(get("/api/v1/category-rules").header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].keyword").value("зарплата"))
            .andExpect(jsonPath("$[1].keyword").value("пятерочка"))

        mockMvc.perform(delete("/api/v1/category-rules/$ruleId").header(HttpHeaders.AUTHORIZATION, "Bearer $tokenB"))
            .andExpect(status().isNotFound)

        mockMvc.perform(
            put("/api/v1/category-rules/$ruleId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"categoryId":"$expenseCatId","keyword":"магнит","direction":"EXPENSE","priority":5}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.keyword").value("магнит"))
            .andExpect(jsonPath("$.priority").value(5))

        mockMvc.perform(delete("/api/v1/category-rules/$ruleId").header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA"))
            .andExpect(status().isNoContent)
    }

    private fun createAccount(token: String, name: String, type: String, initialBalance: String?): String {
        val balanceField = if (initialBalance != null) ""","initialBalance":"$initialBalance"""" else ""
        val res =
            mockMvc.perform(
                post("/api/v1/accounts")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name":"$name","type":"$type"$balanceField}""")
            )
                .andExpect(status().isCreated)
                .andReturn()
        return objectMapper.readTree(res.response.contentAsString)["id"].asText()
    }

    private fun createExpenseCategory(token: String, name: String, limit: String): String {
        val res =
            mockMvc.perform(
                post("/api/v1/categories")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"name":"$name","type":"EXPENSE","color":"#4CAF50","icon":"cart","monthlyLimit":"$limit"}"""
                    )
            )
                .andExpect(status().isCreated)
                .andReturn()
        return objectMapper.readTree(res.response.contentAsString)["id"].asText()
    }

    private fun createRule(token: String, categoryId: UUID, keyword: String, direction: String, priority: Int): String {
        val payload =
            """{"categoryId":"$categoryId","keyword":"$keyword","direction":"$direction","priority":$priority}"""
        val res =
            mockMvc.perform(
                post("/api/v1/category-rules")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload)
            )
                .andExpect(status().isCreated)
                .andReturn()
        return objectMapper.readTree(res.response.contentAsString)["id"].asText()
    }

    private fun registerUserAndGetToken(username: String): String {
        val result =
            mockMvc.perform(
                post("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"username":"$username","password":"secret123"}""")
            )
                .andExpect(status().isCreated)
                .andReturn()
        return objectMapper.readTree(result.response.contentAsString)["accessToken"].asText()
    }

    private fun fetchUserIdByToken(token: String): UUID {
        val result =
            mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
                .andExpect(status().isOk)
                .andReturn()
        return UUID.fromString(objectMapper.readTree(result.response.contentAsString)["id"].asText())
    }

    private fun fetchSystemCategoryId(userId: UUID, type: String): UUID = jdbcClient
        .sql("SELECT id FROM categories WHERE user_id = :userId AND type = :type AND is_system = TRUE")
        .param("userId", userId)
        .param("type", type)
        .query(UUID::class.java)
        .single()

    private fun randomSuffix(): String = UUID.randomUUID().toString().take(8)
}
