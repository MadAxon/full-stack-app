package com.finapp

import java.util.UUID
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class BudgetAndReportIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Test
    fun `expense allocations distribute budget and report totals by category while total is counted once`() {
        val token = registerUser("split_rep_${randomSuffix()}")
        val cardId = createAccount(token, "Карта", "CARD", "5000.00")
        val foodId = createExpenseCategory(token, "Продукты", "1000.00")
        val homeId = createExpenseCategory(token, "Дом", "1000.00")
        val payload =
            """{"type":"EXPENSE","accountId":"$cardId","allocations":[""" +
                """{"categoryId":"$foodId","amount":"200.00"},{"categoryId":"$homeId","amount":"300.00"}],""" +
                """"amount":"500.00","occurredOn":"2026-12-05","description":"Общий чек"}"""
        mockMvc.perform(
            post("/api/v1/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload)
        ).andExpect(status().isCreated)

        mockMvc.perform(
            get("/api/v1/budgets")
                .param("month", "2026-12")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.totalSpent").value("500.00"))
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].spent").value("300.00"))
            .andExpect(jsonPath("$.items[1].spent").value("200.00"))

        mockMvc.perform(
            get("/api/v1/reports/monthly")
                .param("month", "2026-12")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.totalExpense").value("500.00"))
            .andExpect(jsonPath("$.expenseBreakdown.length()").value(2))
            .andExpect(jsonPath("$.expenseBreakdown[0].amount").value("300.00"))
            .andExpect(jsonPath("$.expenseBreakdown[1].amount").value("200.00"))
            .andExpect(jsonPath("$.expenseBreakdown[0].sharePercent").value(60.0))
            .andExpect(jsonPath("$.expenseBreakdown[1].sharePercent").value(40.0))
    }

    @Test
    fun `budgets calculate OK, WARNING, EXCEEDED, exclude TRANSFER, and support includeUnbudgeted`() {
        val token = registerUser("bdg_${randomSuffix()}")
        val cardId = createAccount(token, "Карта", "CARD", "50000.00")
        val savingsId = createAccount(token, "Сбережения", "SAVINGS", "10000.00")
        val foodId = createExpenseCategory(token, "Продукты", "10000.00")
        val cafeId = createExpenseCategory(token, "Кафе", "5000.00")
        val transportId = createExpenseCategory(token, "Транспорт", "4000.00")

        createTx(token, "EXPENSE", cardId, foodId, "8500.00", "2026-12-05")
        createTx(token, "EXPENSE", cardId, cafeId, "5500.00", "2026-12-06")
        createTx(token, "EXPENSE", cardId, transportId, "1000.00", "2026-12-07")
        createTx(token, "EXPENSE", cardId, transportId, "2500.00", "2026-11-30")
        createTransfer(token, cardId, savingsId, "20000.00", "2026-12-10")

        mockMvc.perform(
            get("/api/v1/budgets")
                .param("month", "2026-12")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.month").value("2026-12"))
            .andExpect(jsonPath("$.totalLimit").value("19000.00"))
            .andExpect(jsonPath("$.totalSpent").value("15000.00"))
            .andExpect(jsonPath("$.items.length()").value(3))
            .andExpect(jsonPath("$.items[0].categoryName").value("Продукты"))
            .andExpect(jsonPath("$.items[0].percentUsed").value(85.0))
            .andExpect(jsonPath("$.items[0].status").value("WARNING"))
            .andExpect(jsonPath("$.items[1].categoryName").value("Кафе"))
            .andExpect(jsonPath("$.items[1].remaining").value("-500.00"))
            .andExpect(jsonPath("$.items[1].percentUsed").value(110.0))
            .andExpect(jsonPath("$.items[1].status").value("EXCEEDED"))
            .andExpect(jsonPath("$.items[2].categoryName").value("Транспорт"))
            .andExpect(jsonPath("$.items[2].status").value("OK"))

        mockMvc.perform(
            get("/api/v1/budgets")
                .param("month", "2026-12")
                .param("includeUnbudgeted", "true")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(4))
            .andExpect(jsonPath("$.items[3].categoryName").value("Прочее"))
            .andExpect(jsonPath("$.items[3].monthlyLimit").isEmpty)
    }

    @Test
    fun `monthly report excludes TRANSFER, computes sharePercent, and filters by accountId`() {
        val tokenA = registerUser("rep_a_${randomSuffix()}")
        val tokenB = registerUser("rep_b_${randomSuffix()}")
        val userAId = fetchUserId(tokenA)
        val cardId = createAccount(tokenA, "Карта", "CARD", "0.00")
        val cashId = createAccount(tokenA, "Наличные", "CASH", "0.00")
        val foodId = createExpenseCategory(tokenA, "Продукты", "20000.00")
        val cafeId = createExpenseCategory(tokenA, "Кафе", null)
        val incomeCatId = fetchSystemCategoryId(userAId, "INCOME")

        createTx(tokenA, "INCOME", cardId, incomeCatId, "100000.00", "2026-12-01")
        createTx(tokenA, "EXPENSE", cardId, foodId, "15000.00", "2026-12-03")
        createTx(tokenA, "EXPENSE", cashId, cafeId, "5000.00", "2026-12-04")
        createTransfer(tokenA, cardId, cashId, "25000.00", "2026-12-05")

        mockMvc.perform(
            get("/api/v1/reports/monthly")
                .param("month", "2026-12")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalIncome").value("100000.00"))
            .andExpect(jsonPath("$.totalExpense").value("20000.00"))
            .andExpect(jsonPath("$.netCashflow").value("80000.00"))
            .andExpect(jsonPath("$.transfersTotal").value("25000.00"))
            .andExpect(jsonPath("$.expenseBreakdown.length()").value(2))
            .andExpect(jsonPath("$.expenseBreakdown[0].categoryName").value("Продукты"))
            .andExpect(jsonPath("$.expenseBreakdown[0].sharePercent").value(75.0))
            .andExpect(jsonPath("$.expenseBreakdown[0].budgetPercentUsed").value(75.0))
            .andExpect(jsonPath("$.expenseBreakdown[1].sharePercent").value(25.0))

        // Filtered by cashId: includes incoming transfer in transfersTotal, omits budgetPercentUsed
        mockMvc.perform(
            get("/api/v1/reports/monthly")
                .param("month", "2026-12")
                .param("accountId", cashId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalIncome").value("0.00"))
            .andExpect(jsonPath("$.totalExpense").value("5000.00"))
            .andExpect(jsonPath("$.netCashflow").value("-5000.00"))
            .andExpect(jsonPath("$.transfersTotal").value("25000.00"))
            .andExpect(jsonPath("$.expenseBreakdown[0].sharePercent").value(100.0))
            .andExpect(jsonPath("$.expenseBreakdown[0].budgetPercentUsed").isEmpty)
    }

    @Test
    fun `budgets and reports reject invalid month and isolate accountId with 404`() {
        val tokenA = registerUser("rep_val_a_${randomSuffix()}")
        val tokenB = registerUser("rep_val_b_${randomSuffix()}")
        val cardA = createAccount(tokenA, "Карта", "CARD", "0.00")

        mockMvc.perform(
            get("/api/v1/budgets")
                .param("month", "2026-99")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        ).andExpect(status().isBadRequest)

        mockMvc.perform(
            get("/api/v1/reports/monthly")
                .param("month", "2026-13")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenA")
        ).andExpect(status().isBadRequest)

        mockMvc.perform(
            get("/api/v1/reports/monthly")
                .param("month", "2026-12")
                .param("accountId", cardA)
                .header(HttpHeaders.AUTHORIZATION, "Bearer $tokenB")
        ).andExpect(status().isNotFound)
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

    private fun createExpenseCategory(token: String, name: String, limit: String?): String {
        val limitPart = if (limit != null) ""","monthlyLimit":"$limit"""" else ""
        val res =
            mockMvc.perform(
                post("/api/v1/categories")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name":"$name","type":"EXPENSE","color":"#4CAF50","icon":"cart"$limitPart}""")
            ).andExpect(status().isCreated).andReturn()
        return objectMapper.readTree(res.response.contentAsString)["id"].asText()
    }

    private fun createTx(
        token: String,
        type: String = "EXPENSE",
        accountId: String,
        categoryId: String,
        amount: String,
        date: String
    ) {
        val payload =
            """{"type":"$type","accountId":"$accountId","categoryId":"$categoryId",""" +
                """"amount":"$amount","occurredOn":"$date","description":"op"}"""
        mockMvc.perform(
            post("/api/v1/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload)
        ).andExpect(status().isCreated)
    }

    private fun createTransfer(token: String, fromId: String, toId: String, amount: String, date: String) {
        val payload =
            """{"type":"TRANSFER","accountId":"$fromId","targetAccountId":"$toId",""" +
                """"amount":"$amount","occurredOn":"$date","description":"transfer"}"""
        mockMvc.perform(
            post("/api/v1/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload)
        ).andExpect(status().isCreated)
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

    private fun fetchSystemCategoryId(userId: UUID, type: String): String = jdbcClient
        .sql("SELECT id FROM categories WHERE user_id = :userId AND type = :type AND is_system = TRUE")
        .param("userId", userId)
        .param("type", type)
        .query(UUID::class.java)
        .single()
        .toString()

    private fun randomSuffix(): String = UUID.randomUUID().toString().take(8)
}
