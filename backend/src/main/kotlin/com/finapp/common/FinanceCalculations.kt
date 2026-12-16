package com.finapp.common

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.time.format.DateTimeParseException

object FinanceCalculations {
    private const val PERCENT_SCALE = 1
    private val HUNDRED = BigDecimal("100")

    fun parseMonthOrCurrent(month: String?): YearMonth {
        if (month == null) {
            return YearMonth.now()
        }
        val trimmed = month.trim()
        return try {
            YearMonth.parse(trimmed)
        } catch (ex: DateTimeParseException) {
            throw BadRequestException(
                message = "Некорректный формат месяца '$month', ожидается YYYY-MM",
                details = listOf(ErrorDetail(field = "month", reason = "expected YYYY-MM"))
            ).apply { initCause(ex) }
        }
    }

    fun percent(part: BigDecimal, whole: BigDecimal): Double {
        if (whole.compareTo(BigDecimal.ZERO) == 0) {
            return 0.0
        }
        return part
            .multiply(HUNDRED)
            .divide(whole, PERCENT_SCALE, RoundingMode.HALF_UP)
            .toDouble()
    }
}
