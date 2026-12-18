package com.finapp.core.network

import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.UpdateCategoryBudgetRequest
import java.math.BigDecimal
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BigDecimalSerializerTest {
    private val json = Json

    @Test
    fun deserializeKeepsExactDecimalValue() {
        val amount = json.decodeFromString(BigDecimalSerializer, "\"180.00\"")

        assertEquals(BigDecimal("180.00"), amount)
        assertEquals(2, amount.scale())
    }

    @Test
    fun serializeWritesTwoDecimalPlacesAsString() {
        val encoded = json.encodeToString(BigDecimalSerializer, BigDecimal("180"))

        assertEquals("\"180.00\"", encoded)
    }

    @Test
    fun serializeRoundsHalfUpToTwoPlaces() {
        val encoded = json.encodeToString(BigDecimalSerializer, BigDecimal("1.235"))

        assertEquals("\"1.24\"", encoded)
    }

    @Test
    fun budgetRequestSerializesExplicitNullWhenResettingLimit() {
        val encoded = json.encodeToString(UpdateCategoryBudgetRequest(monthlyLimit = null))

        assertEquals("""{"monthlyLimit":null}""", encoded)
    }

    @Test
    fun accountDtoUsesDecimalStringForBalance() {
        val account = AccountDto(
            id = "account-id",
            name = "Основной",
            type = "CARD",
            balance = BigDecimal("1250.00")
        )

        val encoded = json.encodeToString(account)

        assertTrue(encoded.contains("\"balance\":\"1250.00\""))
    }
}
