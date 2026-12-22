package com.finapp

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

class TransactionBalanceIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Test
    fun `create INCOME, EXPENSE, and TRANSFER atomically update account balances`() {
        val token = registerUser("tx_bal_${randomSuffix()}")
        val userId = fetchUserId(token)
        val cardId = createAccount(token, "Карта", "CARD", "1000.00")
        val savingsId = createAccount(token, "Накопительный", "SAVINGS", "500.00")
        val incomeCatId = fetchSystemCategoryId(userId, "INCOME")
        val expenseCatId = fetchSystemCategoryId(userId, "EXPENSE")

        postTx(
            token,
            """{"type":"INCOME","accountId":"$cardId","categoryId":"$incomeCatId",""" +
                """"amount":"2500.00","occurredOn":"2026-12-01","description":"Зарплата"}"""
        ).andExpect(status().isCreated)

        postTx(
            token,
            """{"type":"EXPENSE","accountId":"$cardId","categoryId":"$expenseCatId",""" +
                """"amount":"450.50","occurredOn":"2026-12-02","description":"Обед"}"""
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.allocations.length()").value(1))

        postTx(
            token,
            """{"type":"TRANSFER","accountId":"$cardId","targetAccountId":"$savingsId",""" +
                """"amount":"1000.00","occurredOn":"2026-12-03","description":"Перевод"}"""
        ).andExpect(status().isCreated)

        assertThat(fetchBalance(token, cardId)).isEqualTo("2049.50")
        assertThat(fetchBalance(token, savingsId)).isEqualTo("1500.00")

        // Account with transactions cannot be deleted
        mockMvc.perform(delete("/api/v1/accounts/$savingsId").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("ACCOUNT_HAS_TRANSACTIONS"))
    }

    @Test
    fun `expense allocations are returned filtered replaced and deleted without multiplying balance impact`() {
        val token = registerUser("tx_alloc_${randomSuffix()}")
        val cardId = createAccount(token, "Карта", "CARD", "1000.00")
        val foodId = createExpenseCategory(token, "Продукты")
        val homeId = createExpenseCategory(token, "Дом")

        val created = postTx(
            token,
            """{"type":"EXPENSE","accountId":"$cardId","allocations":[""" +
                """{"categoryId":"$foodId","amount":"200.00"},{"categoryId":"$homeId","amount":"300.00"}],""" +
                """"amount":"500.00","occurredOn":"2026-12-05","description":"Чек"}"""
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.categoryId").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.allocations.length()").value(2))
            .andReturn()
        val txId = objectMapper.readTree(created.response.contentAsString)["id"].asText()
        assertThat(fetchBalance(token, cardId)).isEqualTo("500.00")

        mockMvc.perform(
            get("/api/v1/transactions")
                .param("categoryId", homeId.toString())
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].id").value(txId))

        mockMvc.perform(
            put("/api/v1/transactions/$txId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"EXPENSE","accountId":"$cardId","allocations":[""" +
                        """{"categoryId":"$foodId","amount":"250.00"},{"categoryId":"$homeId","amount":"350.00"}],""" +
                        """"amount":"600.00","occurredOn":"2026-12-05","description":"Чек обновлён"}"""
                )
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.allocations.length()").value(2))
        assertThat(fetchBalance(token, cardId)).isEqualTo("400.00")

        postTx(
            token,
            """{"type":"EXPENSE","accountId":"$cardId","allocations":[""" +
                """{"categoryId":"$foodId","amount":"100.00"},{"categoryId":"$homeId","amount":"100.00"}],""" +
                """"amount":"300.00","occurredOn":"2026-12-05","description":"Несходящаяся сумма"}"""
        ).andExpect(status().isBadRequest)
        assertThat(fetchBalance(token, cardId)).isEqualTo("400.00")

        mockMvc.perform(delete("/api/v1/transactions/$txId").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isNoContent)
        assertThat(fetchBalance(token, cardId)).isEqualTo("1000.00")
        assertThat(
            jdbcClient.sql("SELECT COUNT(*) FROM expense_allocations WHERE transaction_id = :transactionId")
                .param("transactionId", UUID.fromString(txId))
                .query(Int::class.java)
                .single()
        ).isZero()
    }

    @Test
    fun `update and delete transaction revert old balance impact and apply new impact`() {
        val token = registerUser("tx_upd_${randomSuffix()}")
        val userId = fetchUserId(token)
        val cardId = createAccount(token, "Карта", "CARD", "1000.00")
        val cashId = createAccount(token, "Наличные", "CASH", "200.00")
        val incomeCatId = fetchSystemCategoryId(userId, "INCOME")
        val expenseCatId = fetchSystemCategoryId(userId, "EXPENSE")

        val res =
            postTx(
                token,
                """{"type":"EXPENSE","accountId":"$cardId","categoryId":"$expenseCatId",""" +
                    """"amount":"300.00","occurredOn":"2026-12-05","description":"Покупка"}"""
            )
                .andExpect(status().isCreated)
                .andReturn()
        val txId = objectMapper.readTree(res.response.contentAsString)["id"].asText()
        assertThat(fetchBalance(token, cardId)).isEqualTo("700.00")

        // Change EXPENSE 300 on card -> TRANSFER 150 from cash to card
        mockMvc.perform(
            put("/api/v1/transactions/$txId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"TRANSFER","accountId":"$cashId","targetAccountId":"$cardId",""" +
                        """"amount":"150.00","occurredOn":"2026-12-06","description":"Пополнение"}"""
                )
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.type").value("TRANSFER"))
            .andExpect(jsonPath("$.amount").value("150.00"))

        assertThat(fetchBalance(token, cardId)).isEqualTo("1150.00")
        assertThat(fetchBalance(token, cashId)).isEqualTo("50.00")

        // Change TRANSFER -> INCOME 400 on cash
        mockMvc.perform(
            put("/api/v1/transactions/$txId")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"INCOME","accountId":"$cashId","categoryId":"$incomeCatId",""" +
                        """"amount":"400.00","occurredOn":"2026-12-06","description":"Возврат"}"""
                )
        ).andExpect(status().isOk)

        assertThat(fetchBalance(token, cardId)).isEqualTo("1000.00")
        assertThat(fetchBalance(token, cashId)).isEqualTo("600.00")

        mockMvc.perform(delete("/api/v1/transactions/$txId").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isNoContent)
        assertThat(fetchBalance(token, cashId)).isEqualTo("200.00")
    }

    @Test
    fun `transactions support filtering by accountId and search, and reject page size above 200`() {
        val tokenA = registerUser("tx_flt_${randomSuffix()}")
        val userAId = fetchUserId(tokenA)
        val cardA = createAccount(tokenA, "Карта A", "CARD", "5000.00")
        val cashA = createAccount(tokenA, "Наличные A", "CASH", "1000.00")
        val expenseCatA = fetchSystemCategoryId(userAId, "EXPENSE")

        val txRes =
            postTx(
                tokenA,
                """{"type":"EXPENSE","accountId":"$cardA","categoryId":"$expenseCatA",""" +
                    """"amount":"120.00","occurredOn":"2026-12-10","description":"Кофе в парке"}"""
            ).andExpect(status().isCreated).andReturn()
        val txId = objectMapper.readTree(txRes.response.contentAsString)["id"].asText()

        postTx(
            tokenA,
            """{"type":"TRANSFER","accountId":"$cardA","targetAccountId":"$cashA",""" +
                """"amount":"200.00","occurredOn":"2026-12-11","description":"Снятие"}"""
        ).andExpect(status().isCreated)

        mockMvc.perform(
            get("/api/v1/transactions")
                .param("accountId", cashA)
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].type").value("TRANSFER"))

        mockMvc.perform(
            get("/api/v1/transactions")
                .param("search", "кофе")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].id").value(txId))

        mockMvc.perform(
            get("/api/v1/transactions")
                .param("size", "201")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
    }

    @Test
    fun `transactions reject incompatible category type and isolate users with 404`() {
        val tokenA = registerUser("tx_a_${randomSuffix()}")
        val tokenB = registerUser("tx_b_${randomSuffix()}")
        val userAId = fetchUserId(tokenA)
        val userBId = fetchUserId(tokenB)
        val cardA = createAccount(tokenA, "Карта A", "CARD", "5000.00")
        val expenseCatA = fetchSystemCategoryId(userAId, "EXPENSE")
        val incomeCatA = fetchSystemCategoryId(userAId, "INCOME")
        val expenseCatB = fetchSystemCategoryId(userBId, "EXPENSE")

        postTx(
            tokenA,
            """{"type":"EXPENSE","accountId":"$cardA","categoryId":"$incomeCatA",""" +
                """"amount":"100.00","occurredOn":"2026-12-01","description":"bad"}"""
        ).andExpect(status().isBadRequest)

        val txRes =
            postTx(
                tokenA,
                """{"type":"EXPENSE","accountId":"$cardA","categoryId":"$expenseCatA",""" +
                    """"amount":"120.00","occurredOn":"2026-12-10","description":"Кофе"}"""
            ).andExpect(status().isCreated).andReturn()
        val txId = objectMapper.readTree(txRes.response.contentAsString)["id"].asText()

        mockMvc.perform(delete("/api/v1/transactions/$txId").header(HttpHeaders.AUTHORIZATION, "Bearer $tokenB"))
            .andExpect(status().isNotFound)

        postTx(
            tokenB,
            """{"type":"EXPENSE","accountId":"$cardA","categoryId":"$expenseCatB",""" +
                """"amount":"50.00","occurredOn":"2026-12-10","description":"hack"}"""
        ).andExpect(status().isNotFound)
    }

    private fun postTx(token: String, json: String) = mockMvc.perform(
        post("/api/v1/transactions")
            .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json)
    )

    private fun createExpenseCategory(token: String, name: String): UUID {
        val response = mockMvc.perform(
            post("/api/v1/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"$name","type":"EXPENSE","color":"#4CAF50","icon":"category"}""")
        ).andExpect(status().isCreated).andReturn()
        return UUID.fromString(objectMapper.readTree(response.response.contentAsString)["id"].asText())
    }

    private fun createAccount(token: String, name: String, type: String, balance: String): String {
        val res =
            mockMvc.perform(
                post("/api/v1/accounts")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name":"$name","type":"$type","initialBalance":"$balance"}""")
            ).andExpect(status().isCreated).andReturn()
        return objectMapper.readTree(res.response.contentAsString)["id"].asText()
    }

    private fun fetchBalance(token: String, accountId: String): String {
        val res =
            mockMvc.perform(get("/api/v1/accounts").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
                .andExpect(status().isOk)
                .andReturn()
        val accounts = objectMapper.readTree(res.response.contentAsString)["accounts"]
        return accounts.first { it["id"].asText() == accountId }["balance"].asText()
    }

    private fun registerUser(username: String): String {
        val res =
            mockMvc.perform(
                post("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"username":"$username","password":"secret123"}""")
            ).andExpect(status().isCreated).andReturn()
        return objectMapper.readTree(res.response.contentAsString)["accessToken"].asText()
    }

    private fun fetchUserId(token: String): UUID {
        val res =
            mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
                .andExpect(status().isOk)
                .andReturn()
        return UUID.fromString(objectMapper.readTree(res.response.contentAsString)["id"].asText())
    }

    private fun fetchSystemCategoryId(userId: UUID, type: String): UUID = jdbcClient
        .sql("SELECT id FROM categories WHERE user_id = :userId AND type = :type AND is_system = TRUE")
        .param("userId", userId)
        .param("type", type)
        .query(UUID::class.java)
        .single()

    private fun randomSuffix(): String = UUID.randomUUID().toString().take(8)
}
