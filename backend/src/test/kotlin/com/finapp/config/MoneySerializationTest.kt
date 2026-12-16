package com.finapp.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.exc.InvalidFormatException
import com.fasterxml.jackson.databind.exc.MismatchedInputException
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.math.BigDecimal
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class MoneySerializationTest {
    private val objectMapper =
        ObjectMapper()
            .registerKotlinModule()
            .registerModule(WebConfig().moneyJacksonModule())

    private data class MoneyPayload(val amount: BigDecimal)

    @Test
    fun `serializes BigDecimal as decimal string with scale 2 and HALF_UP`() {
        assertThat(objectMapper.writeValueAsString(MoneyPayload(BigDecimal("1250"))))
            .isEqualTo("""{"amount":"1250.00"}""")
        assertThat(objectMapper.writeValueAsString(MoneyPayload(BigDecimal("1250.5"))))
            .isEqualTo("""{"amount":"1250.50"}""")
        assertThat(objectMapper.writeValueAsString(MoneyPayload(BigDecimal("1250.555"))))
            .isEqualTo("""{"amount":"1250.56"}""")
    }

    @Test
    fun `deserializes valid decimal strings to BigDecimal with scale 2`() {
        val exact = objectMapper.readValue<MoneyPayload>("""{"amount":"1250.00"}""")
        assertThat(exact.amount).isEqualByComparingTo("1250.00")
        assertThat(exact.amount.scale()).isEqualTo(2)

        val shortScale = objectMapper.readValue<MoneyPayload>("""{"amount":" 42.5 "}""")
        assertThat(shortScale.amount).isEqualByComparingTo("42.50")
        assertThat(shortScale.amount.scale()).isEqualTo(2)
    }

    @Test
    fun `rejects non-string numbers, blank strings, invalid strings, and more than 2 decimals`() {
        assertThatThrownBy { objectMapper.readValue<MoneyPayload>("""{"amount":1250.00}""") }
            .isInstanceOf(MismatchedInputException::class.java)

        assertThatThrownBy { objectMapper.readValue<MoneyPayload>("""{"amount":""}""") }
            .isInstanceOf(InvalidFormatException::class.java)

        assertThatThrownBy { objectMapper.readValue<MoneyPayload>("""{"amount":"abc"}""") }
            .isInstanceOf(InvalidFormatException::class.java)

        assertThatThrownBy { objectMapper.readValue<MoneyPayload>("""{"amount":"12.345"}""") }
            .isInstanceOf(InvalidFormatException::class.java)
    }
}
