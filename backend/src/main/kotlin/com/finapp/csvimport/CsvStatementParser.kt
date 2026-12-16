package com.finapp.csvimport

import com.finapp.common.BadRequestException
import com.finapp.common.ErrorDetail
import com.finapp.transaction.TransactionType
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import org.springframework.stereotype.Component

data class ParsedCsvRow(
    val lineNumber: Long,
    val occurredOn: LocalDate,
    val type: TransactionType,
    val absAmount: BigDecimal,
    val description: String
)

@Component
class CsvStatementParser {
    fun parse(bytes: ByteArray): List<ParsedCsvRow> {
        val content = decodeNonBlankContent(bytes)
        val nonEmptyRecords = parseCsvRecords(content).filterNot { isBlankRecord(it) }
        if (nonEmptyRecords.isEmpty()) {
            throw invalidCsv(1L, "Отсутствует заголовок date;amount;description")
        }

        validateHeader(nonEmptyRecords.first())
        val dataRecords = nonEmptyRecords.drop(1)
        if (dataRecords.isEmpty()) {
            throw invalidCsv(nonEmptyRecords.first().recordNumber, "CSV-файл не содержит ни одной операции")
        }
        return dataRecords.map { parseDataRecord(it) }
    }

    private fun decodeNonBlankContent(bytes: ByteArray): String {
        if (bytes.isEmpty()) {
            throw invalidCsv(1L, "CSV-файл пуст")
        }
        val content = decodeUtf8(bytes).removePrefix(UTF8_BOM)
        if (content.isBlank()) {
            throw invalidCsv(1L, "CSV-файл пуст")
        }
        return content
    }

    private fun decodeUtf8(bytes: ByteArray): String {
        val decoder =
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (ex: CharacterCodingException) {
            throw invalidCsv(1L, "Файл должен быть в кодировке UTF-8", ex)
        }
    }

    private fun parseCsvRecords(content: String): List<CSVRecord> {
        val format =
            CSVFormat.RFC4180
                .builder()
                .setDelimiter(';')
                .setIgnoreEmptyLines(false)
                .get()
        return try {
            format.parse(StringReader(content)).use { parser -> parser.records }
        } catch (ex: IOException) {
            throw invalidCsv(1L, "Некорректный синтаксис CSV", ex)
        } catch (ex: IllegalArgumentException) {
            throw invalidCsv(1L, "Некорректный синтаксис CSV", ex)
        }
    }

    private fun validateHeader(header: CSVRecord) {
        if (header.size() != EXPECTED_COLUMNS) {
            throw invalidCsv(
                header.recordNumber,
                "Ожидается заголовок из 3 колонок: date;amount;description"
            )
        }
        val columns = (0 until EXPECTED_COLUMNS).map { header.get(it).trim().lowercase() }
        if (columns != EXPECTED_HEADER) {
            throw invalidCsv(
                header.recordNumber,
                "Ожидается заголовок date;amount;description"
            )
        }
    }

    private fun parseDataRecord(record: CSVRecord): ParsedCsvRow {
        val lineNumber = record.recordNumber
        if (record.size() != EXPECTED_COLUMNS) {
            throw invalidCsv(lineNumber, "Ожидается ровно 3 колонки (date;amount;description)")
        }
        val occurredOn = parseDate(record.get(COL_DATE).trim(), lineNumber)
        val (type, absAmount) = parseSignedAmount(record.get(COL_AMOUNT).trim(), lineNumber)
        val description = record.get(COL_DESCRIPTION).trim()
        if (description.length > MAX_DESCRIPTION_LENGTH) {
            throw invalidCsv(lineNumber, "Описание превышает 500 символов")
        }
        return ParsedCsvRow(
            lineNumber = lineNumber,
            occurredOn = occurredOn,
            type = type,
            absAmount = absAmount,
            description = description
        )
    }

    private fun parseDate(rawDate: String, lineNumber: Long): LocalDate = try {
        LocalDate.parse(rawDate)
    } catch (ex: DateTimeParseException) {
        throw invalidCsv(lineNumber, "Некорректная дата '$rawDate', ожидается YYYY-MM-DD", ex)
    }

    private fun parseSignedAmount(rawAmount: String, lineNumber: Long): Pair<TransactionType, BigDecimal> {
        val parsed = parseDecimalAmount(rawAmount, lineNumber)
        val comparison = parsed.compareTo(BigDecimal.ZERO)
        if (comparison == 0) {
            throw invalidCsv(lineNumber, "Сумма операции не может быть равна 0.00")
        }
        val type = if (comparison < 0) TransactionType.EXPENSE else TransactionType.INCOME
        val absAmount = parsed.abs().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        return type to absAmount
    }

    private fun parseDecimalAmount(rawAmount: String, lineNumber: Long): BigDecimal {
        val normalized = rawAmount.replace(',', '.')
        val parsed =
            try {
                BigDecimal(normalized)
            } catch (ex: NumberFormatException) {
                throw invalidCsv(lineNumber, "Некорректная сумма '$rawAmount'", ex)
            }
        if (parsed.stripTrailingZeros().scale() > MONEY_SCALE) {
            throw invalidCsv(lineNumber, "Сумма '$rawAmount' содержит более 2 знаков после запятой")
        }
        return parsed
    }

    private fun isBlankRecord(record: CSVRecord): Boolean = (0 until record.size()).all { record.get(it).isBlank() }

    private fun invalidCsv(lineNumber: Long, reason: String, cause: Throwable? = null): BadRequestException =
        BadRequestException(
            message = "Некорректный CSV (строка $lineNumber): $reason",
            code = "INVALID_CSV_FORMAT",
            details = listOf(ErrorDetail(field = "line:$lineNumber", reason = reason))
        ).apply { cause?.let { initCause(it) } }

    companion object {
        private const val UTF8_BOM = "\uFEFF"
        private const val EXPECTED_COLUMNS = 3
        private const val COL_DATE = 0
        private const val COL_AMOUNT = 1
        private const val COL_DESCRIPTION = 2
        private const val MONEY_SCALE = 2
        private const val MAX_DESCRIPTION_LENGTH = 500
        private val EXPECTED_HEADER = listOf("date", "amount", "description")
    }
}
