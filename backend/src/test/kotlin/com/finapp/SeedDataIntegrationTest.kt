package com.finapp

import com.finapp.auth.SeedDataInitializer
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class SeedDataIntegrationTest : IntegrationTestBase() {
    @Autowired
    private lateinit var jdbcClient: JdbcClient

    @Autowired
    private lateinit var seedDataInitializer: SeedDataInitializer

    @Test
    fun `seed creates demo and clean users and is idempotent on repeated run`() {
        val demoCountBefore = countUserTransactions(SeedDataInitializer.DEMO_USER_ID)
        val cleanAccountsBefore = countUserAccounts(SeedDataInitializer.CLEAN_USER_ID)

        seedDataInitializer.seedIfEmpty()

        assertThat(countUserTransactions(SeedDataInitializer.DEMO_USER_ID)).isEqualTo(demoCountBefore)
        assertThat(countUserAccounts(SeedDataInitializer.CLEAN_USER_ID)).isEqualTo(cleanAccountsBefore)

        val seededUsernames =
            jdbcClient
                .sql("SELECT username FROM users WHERE id IN (:demoId, :cleanId) ORDER BY username")
                .param("demoId", SeedDataInitializer.DEMO_USER_ID)
                .param("cleanId", SeedDataInitializer.CLEAN_USER_ID)
                .query(String::class.java)
                .list()
        assertThat(seededUsernames).containsExactly("clean", "demo")
    }

    @Suppress("LongMethod")
    @Test
    fun `demo user has at least 220 operations over 6 months and consistent account balances`() {
        val demoId = SeedDataInitializer.DEMO_USER_ID
        val txCount = countUserTransactions(demoId)
        assertThat(txCount).isGreaterThanOrEqualTo(220)
        assertThat(countUserAccounts(demoId)).isEqualTo(3)
        val invalidExpenseAllocations = jdbcClient
            .sql(
                """
                SELECT COUNT(*)
                FROM transactions t
                LEFT JOIN expense_allocations ea ON ea.transaction_id = t.id
                WHERE t.user_id = :userId AND t.type = 'EXPENSE'
                GROUP BY t.id, t.amount
                HAVING COUNT(ea.id) = 0 OR SUM(ea.amount) <> t.amount
                """.trimIndent()
            )
            .param("userId", demoId)
            .query(Int::class.java)
            .list()
        assertThat(invalidExpenseAllocations).isEmpty()

        val minDate =
            jdbcClient
                .sql("SELECT MIN(occurred_on) FROM transactions WHERE user_id = :userId")
                .param("userId", demoId)
                .query { rs, _ -> rs.getDate(1).toLocalDate() }
                .single()
        val maxDate =
            jdbcClient
                .sql("SELECT MAX(occurred_on) FROM transactions WHERE user_id = :userId")
                .param("userId", demoId)
                .query { rs, _ -> rs.getDate(1).toLocalDate() }
                .single()

        val today = LocalDate.now()
        assertThat(minDate).isEqualTo(today.minusMonths(5).withDayOfMonth(1))
        assertThat(maxDate).isBeforeOrEqualTo(today)

        val mismatchedBalances =
            jdbcClient
                .sql(
                    """
                    SELECT COUNT(*)
                    FROM accounts a
                    WHERE a.user_id = :userId
                      AND a.balance <> COALESCE((
                          SELECT SUM(
                              CASE
                                  WHEN t.type = 'INCOME' AND t.account_id = a.id THEN t.amount
                                  WHEN t.type = 'EXPENSE' AND t.account_id = a.id THEN -t.amount
                                  WHEN t.type = 'TRANSFER' AND t.account_id = a.id THEN -t.amount
                                  WHEN t.type = 'TRANSFER' AND t.target_account_id = a.id THEN t.amount
                                  ELSE 0.00
                              END
                          )
                          FROM transactions t
                          WHERE t.user_id = a.user_id
                      ), 0.00)
                    """.trimIndent()
                )
                .param("userId", demoId)
                .query(Int::class.java)
                .single()
        assertThat(mismatchedBalances).isZero()
    }

    @Test
    fun `clean user has zero accounts and transactions, only two fallback categories, and can log in`() {
        val cleanId = SeedDataInitializer.CLEAN_USER_ID
        assertThat(countUserAccounts(cleanId)).isZero()
        assertThat(countUserTransactions(cleanId)).isZero()

        val cleanCategories =
            jdbcClient
                .sql(
                    """
                    SELECT name || ':' || type || ':' || is_system
                    FROM categories
                    WHERE user_id = :userId
                    ORDER BY type
                    """.trimIndent()
                )
                .param("userId", cleanId)
                .query(String::class.java)
                .list()
        assertThat(cleanCategories).containsExactly("Прочее:EXPENSE:true", "Прочие доходы:INCOME:true")

        mockMvc.perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"clean","password":"clean1234"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.user.id").value(cleanId.toString()))
    }

    @Test
    fun `demo account logs in and has positive totalBalance`() {
        mockMvc.perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"demo","password":"demo1234"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.user.id").value(SeedDataInitializer.DEMO_USER_ID.toString()))

        val demoTotalBalance =
            jdbcClient
                .sql("SELECT SUM(balance) FROM accounts WHERE user_id = :userId")
                .param("userId", SeedDataInitializer.DEMO_USER_ID)
                .query(BigDecimal::class.java)
                .single()
        assertThat(demoTotalBalance).isPositive()
    }

    private fun countUserAccounts(userId: UUID): Int = jdbcClient
        .sql("SELECT COUNT(*) FROM accounts WHERE user_id = :userId")
        .param("userId", userId)
        .query(Int::class.java)
        .single()

    private fun countUserTransactions(userId: UUID): Int = jdbcClient
        .sql("SELECT COUNT(*) FROM transactions WHERE user_id = :userId")
        .param("userId", userId)
        .query(Int::class.java)
        .single()
}
