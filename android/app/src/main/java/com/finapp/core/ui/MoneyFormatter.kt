package com.finapp.core.ui

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

object MoneyFormatter {
    fun formatRub(amount: BigDecimal): String {
        val formatter = NumberFormat.getCurrencyInstance(RUSSIAN_LOCALE).apply {
            minimumFractionDigits = MONEY_SCALE
            maximumFractionDigits = MONEY_SCALE
            roundingMode = RoundingMode.HALF_UP
        }
        return formatter.format(amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP))
    }

    private const val MONEY_SCALE = 2
    private val RUSSIAN_LOCALE = Locale("ru", "RU")
}
