package com.finapp

import java.nio.charset.StandardCharsets
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class CsvDeduplicationIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Test
    fun `re-import preserves split allocations and split expense is not reconciled as transfer`() {
        val token = registerUser("csv_split_${randomSuffix()}")
        val userId = fetchUserId(token)
        val cardId = createAccount(token, "Карта", "CARD", "1000.00")
        val secondAccountId = createAccount(token, "Вторая карта", "CARD", "0.00")
        val foodId = createExpenseCategory(token, "Продукты")
        val homeId = createExpenseCategory(token, "Дом")
        val csv = "date;amount;description\n2026-09-10;-180.00;Покупка из чека\n"
        uploadCsv(token, cardId, "split.csv", csv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(1))

        val transactionId = jdbcClient.sql(
            "SELECT id FROM transactions WHERE user_id = :userId AND account_id = :accountId AND type = 'EXPENSE'"
        ).param("userId", userId).param("accountId", UUID.fromString(cardId)).query(UUID::class.java).single()
        mockMvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/transactions/$transactionId"
            )
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"EXPENSE","accountId":"$cardId","allocations":[""" +
                        """{"categoryId":"$foodId","amount":"100.00"},{"categoryId":"$homeId","amount":"80.00"}],""" +
                        """"amount":"180.00","occurredOn":"2026-09-10","description":"Покупка из чека"}"""
                )
        ).andExpect(status().isOk)

        uploadCsv(token, cardId, "split-again.csv", csv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(0))
            .andExpect(jsonPath("$.skippedDuplicatesCount").value(1))
        assertThat(
            jdbcClient.sql("SELECT COUNT(*) FROM expense_allocations WHERE transaction_id = :transactionId")
                .param("transactionId", transactionId).query(Int::class.java).single()
        ).isEqualTo(2)

        uploadCsv(
            token,
            secondAccountId,
            "matching-income.csv",
            "date;amount;description\n2026-09-11;180.00;Покупка из чека\n"
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(1))
        assertThat(
            jdbcClient.sql("SELECT type FROM transactions WHERE id = :transactionId")
                .param("transactionId", transactionId).query(String::class.java).single()
        ).isEqualTo("EXPENSE")
        assertThat(
            jdbcClient.sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId AND type = 'TRANSFER'")
                .param("userId", userId).query(Int::class.java).single()
        ).isZero()
    }

    @Test
    fun `preserves two identical purchases in one day and skips all on re-import`() {
        val token = registerUser("csv_dup_${randomSuffix()}")
        val accountId = createAccount(token, "Карта", "CARD", "1000.00")
        val coffeeCatId = createExpenseCategory(token, "Кафе")
        createRule(token, coffeeCatId, "кофе", "EXPENSE", 10)

        val csv =
            "\uFEFFdate;amount;description\n" +
                "2026-09-10;-180.00;Кофе\n" +
                "2026-09-10;-180.00;Кофе\n" +
                "2026-09-10;-500.00;Аптека\n"

        uploadCsv(token, accountId, "sep.csv", csv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalRows").value(3))
            .andExpect(jsonPath("$.importedCount").value(3))
            .andExpect(jsonPath("$.skippedDuplicatesCount").value(0))
            .andExpect(jsonPath("$.autoCategorizedCount").value(2))
            .andExpect(jsonPath("$.uncategorizedCount").value(1))
            .andExpect(jsonPath("$.newAccountBalance").value("140.00"))

        uploadCsv(token, accountId, "sep.csv", csv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalRows").value(3))
            .andExpect(jsonPath("$.importedCount").value(0))
            .andExpect(jsonPath("$.skippedDuplicatesCount").value(3))
            .andExpect(jsonPath("$.newAccountBalance").value("140.00"))

        mockMvc.perform(get("/api/v1/imports").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].importedCount").value(0))
            .andExpect(jsonPath("$[1].importedCount").value(3))
    }

    @Test
    fun `overlapping statement inserts only missing operations including manual ones`() {
        val token = registerUser("csv_ovl_${randomSuffix()}")
        val userId = fetchUserId(token)
        val accountId = createAccount(token, "Карта", "CARD", "1000.00")
        val expenseCatId = fetchSystemCategoryId(userId, "EXPENSE")

        // Morning manual purchase of 1 coffee
        mockMvc.perform(
            post("/api/v1/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"EXPENSE","accountId":"$accountId","categoryId":"$expenseCatId",""" +
                        """"amount":"180.00","occurredOn":"2026-09-10","description":"  Кофе  "}"""
                )
        ).andExpect(status().isCreated)

        val extendedCsv =
            "date;amount;description\n" +
                "2026-09-10;-180.00;Кофе\n" +
                "2026-09-10;-180.00;Кофе\n" +
                "2026-09-11;2000.00;Возврат\n"

        uploadCsv(token, accountId, "extended.csv", extendedCsv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalRows").value(3))
            .andExpect(jsonPath("$.importedCount").value(2))
            .andExpect(jsonPath("$.skippedDuplicatesCount").value(1))
            .andExpect(jsonPath("$.newAccountBalance").value("2640.00"))
    }

    @Suppress("LongMethod")
    @Test
    fun `reconciles matching transfers and keeps a same-amount purchase`() {
        val token = registerUser("csv_transfer_${randomSuffix()}")
        val userId = fetchUserId(token)
        val spendingAccountId = createAccount(token, "Основной счёт", "CARD", "20000.00")
        val savingsAccountId = createAccount(token, "Накопительный счёт", "SAVINGS", "10000.00")
        val purchaseCategoryId = createExpenseCategory(token, "Покупки", "10000.00")
        createRule(token, purchaseCategoryId, "покупка", "EXPENSE", 10)
        val expenseTransferDescription = "Перевод на свой счет"
        val incomeTransferDescription = "Перевод со своего счета"
        val expenseCsv =
            "date;amount;description\n" +
                "2026-10-10;-5000.00;$expenseTransferDescription\n" +
                "2026-10-10;-5000.00;Покупка ноутбука\n"
        val incomeCsv = "date;amount;description\n2026-10-11;5000.00;$incomeTransferDescription\n"

        uploadCsv(token, spendingAccountId, "spending.csv", expenseCsv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(2))
            .andExpect(jsonPath("$.newAccountBalance").value("10000.00"))
        uploadCsv(token, savingsAccountId, "savings.csv", incomeCsv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(1))
            .andExpect(jsonPath("$.skippedDuplicatesCount").value(0))
            .andExpect(jsonPath("$.newAccountBalance").value("15000.00"))

        val transferCount = jdbcClient
            .sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId AND type = 'TRANSFER'")
            .param("userId", userId)
            .query(Int::class.java)
            .single()
        val expenseCount = jdbcClient
            .sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId AND type = 'EXPENSE'")
            .param("userId", userId)
            .query(Int::class.java)
            .single()
        assertThat(transferCount).isEqualTo(1)
        assertThat(expenseCount).isEqualTo(1)

        mockMvc.perform(
            get("/api/v1/reports/monthly")
                .param("month", "2026-10")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalIncome").value("0.00"))
            .andExpect(jsonPath("$.totalExpense").value("5000.00"))
            .andExpect(jsonPath("$.transfersTotal").value("5000.00"))
        mockMvc.perform(
            get("/api/v1/budgets")
                .param("month", "2026-10")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalSpent").value("5000.00"))

        uploadCsv(token, savingsAccountId, "savings.csv", incomeCsv)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(0))
            .andExpect(jsonPath("$.skippedDuplicatesCount").value(1))
            .andExpect(jsonPath("$.newAccountBalance").value("15000.00"))
    }

    @Suppress("LongMethod")
    @Test
    fun `does not reconcile manual or ambiguous transfers`() {
        val token = registerUser("csv_ambiguous_${randomSuffix()}")
        val userId = fetchUserId(token)
        val incomeAccountId = createAccount(token, "Доходы", "CARD", "0.00")
        val firstExpenseAccountId = createAccount(token, "Первая карта", "CARD", "10000.00")
        val secondExpenseAccountId = createAccount(token, "Вторая карта", "CARD", "10000.00")
        val manualExpenseAccountId = createAccount(token, "Наличные", "CASH", "10000.00")
        val expenseCategoryId = fetchSystemCategoryId(userId, "EXPENSE")
        val description = "Перевод между своими счетами"

        uploadCsv(
            token,
            firstExpenseAccountId,
            "first.csv",
            "date;amount;description\n2026-10-10;-5000.00;$description\n"
        )
            .andExpect(status().isOk)
        uploadCsv(
            token,
            secondExpenseAccountId,
            "second.csv",
            "date;amount;description\n2026-10-10;-5000.00;$description\n"
        )
            .andExpect(status().isOk)
        mockMvc.perform(
            post("/api/v1/transactions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"type":"EXPENSE","accountId":"$manualExpenseAccountId","categoryId":"$expenseCategoryId",""" +
                        """"amount":"7000.00","occurredOn":"2026-10-10","description":"$description"}"""
                )
        ).andExpect(status().isCreated)

        uploadCsv(
            token,
            incomeAccountId,
            "manual-income.csv",
            "date;amount;description\n2026-10-12;7000.00;$description\n"
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(1))
            .andExpect(jsonPath("$.newAccountBalance").value("7000.00"))

        uploadCsv(
            token,
            incomeAccountId,
            "ambiguous-income.csv",
            "date;amount;description\n2026-10-11;5000.00;$description\n"
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.importedCount").value(1))
            .andExpect(jsonPath("$.newAccountBalance").value("12000.00"))

        val transferCount = jdbcClient
            .sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId AND type = 'TRANSFER'")
            .param("userId", userId)
            .query(Int::class.java)
            .single()
        assertThat(transferCount).isZero()
        val incomeCount = jdbcClient
            .sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId AND type = 'INCOME'")
            .param("userId", userId)
            .query(Int::class.java)
            .single()
        assertThat(incomeCount).isEqualTo(2)
    }

    @Test
    fun `rejects invalid CSV atomically and isolates target account by user`() {
        val tokenA = registerUser("csv_a_${randomSuffix()}")
        val tokenB = registerUser("csv_b_${randomSuffix()}")
        val accountA = createAccount(tokenA, "Карта A", "CARD", "500.00")

        val invalidCsv =
            "date;amount;description\n" +
                "2026-09-10;-100.00;Valid\n" +
                "2026-09-11;0.00;InvalidZero\n"

        uploadCsv(tokenA, accountA, "bad.csv", invalidCsv)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("INVALID_CSV_FORMAT"))

        val countTx =
            jdbcClient
                .sql("SELECT COUNT(*) FROM transactions WHERE account_id = :accountId")
                .param("accountId", UUID.fromString(accountA))
                .query(Int::class.java)
                .single()
        assertThat(countTx).isZero()

        uploadCsv(tokenB, accountA, "hack.csv", "date;amount;description\n2026-09-10;-10.00;Test\n")
            .andExpect(status().isNotFound)
    }

    private fun uploadCsv(token: String, accountId: String, fileName: String, content: String) = mockMvc.perform(
        multipart("/api/v1/imports/csv")
            .file(MockMultipartFile("file", fileName, "text/csv", content.toByteArray(StandardCharsets.UTF_8)))
            .param("accountId", accountId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
    )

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

    private fun createExpenseCategory(token: String, name: String, monthlyLimit: String? = null): UUID {
        val limitPart = monthlyLimit?.let { "\"monthlyLimit\":\"$it\"," } ?: ""
        val res =
            mockMvc.perform(
                post("/api/v1/categories")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name":"$name","type":"EXPENSE",$limitPart"color":"#FF9800","icon":"coffee"}""")
            ).andExpect(status().isCreated).andReturn()
        return UUID.fromString(objectMapper.readTree(res.response.contentAsString)["id"].asText())
    }

    private fun createRule(token: String, categoryId: UUID, keyword: String, direction: String, priority: Int) {
        val payload =
            """{"categoryId":"$categoryId","keyword":"$keyword","direction":"$direction","priority":$priority}"""
        mockMvc.perform(
            post("/api/v1/category-rules")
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

    private fun fetchSystemCategoryId(userId: UUID, type: String): UUID = jdbcClient
        .sql("SELECT id FROM categories WHERE user_id = :userId AND type = :type AND is_system = TRUE")
        .param("userId", userId)
        .param("type", type)
        .query(UUID::class.java)
        .single()

    private fun randomSuffix(): String = UUID.randomUUID().toString().take(8)
}
