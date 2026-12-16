package com.finapp.csvimport

import com.finapp.common.BadRequestException
import com.finapp.transaction.TransactionType
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CsvStatementParserTest {
    private val parser = CsvStatementParser()

    @Test
    fun `parses UTF-8 BOM, semicolon delimiter, RFC 4180 quotes with semicolon, and blank lines`() {
        val csv =
            "\uFEFF" +
                "date;amount;description\r\n" +
                "\r\n" +
                "2026-09-10;-180.00;\"Кофе; круассан\"\r\n" +
                "2026-09-11;75000,5;Зарплата за сентябрь\n" +
                "\n" +
                "2026-09-12;-1450.50;\n"

        val rows = parser.parse(csv.toByteArray(StandardCharsets.UTF_8))
        assertThat(rows).hasSize(3)

        assertThat(rows[0].occurredOn).isEqualTo(LocalDate.of(2026, 9, 10))
        assertThat(rows[0].type).isEqualTo(TransactionType.EXPENSE)
        assertThat(rows[0].absAmount).isEqualByComparingTo("180.00")
        assertThat(rows[0].description).isEqualTo("Кофе; круассан")

        assertThat(rows[1].type).isEqualTo(TransactionType.INCOME)
        assertThat(rows[1].absAmount).isEqualByComparingTo("75000.50")

        assertThat(rows[2].description).isEqualTo("")
    }

    @Test
    fun `rejects invalid date, zero amount, more than 2 decimals, extra columns, and empty file`() {
        assertInvalid("date;amount;description\n2026-13-40;-100.00;Test")
        assertInvalid("date;amount;description\n2026-09-10;0.00;Zero")
        assertInvalid("date;amount;description\n2026-09-10;-10.123;Too precise")
        assertInvalid("date;amount;description\n2026-09-10;-10.00;Extra;Column")
        assertInvalid("wrong;header;cols\n2026-09-10;-10.00;Test")
        assertInvalid("date;amount;description\n")
        assertInvalid("")

        val invalidUtf8 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x01)
        assertThatThrownBy { parser.parse(invalidUtf8) }
            .isInstanceOf(BadRequestException::class.java)
            .extracting("code")
            .isEqualTo("INVALID_CSV_FORMAT")
    }

    private fun assertInvalid(csv: String) {
        assertThatThrownBy { parser.parse(csv.toByteArray(StandardCharsets.UTF_8)) }
            .isInstanceOf(BadRequestException::class.java)
            .extracting("code")
            .isEqualTo("INVALID_CSV_FORMAT")
    }
}
