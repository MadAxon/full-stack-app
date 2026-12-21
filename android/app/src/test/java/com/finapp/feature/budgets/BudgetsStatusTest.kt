package com.finapp.feature.budgets

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class BudgetsStatusTest {
    @Test
    fun `status thresholds follow inclusive warning bounds`() {
        assertEquals(BudgetStatus.OK, budgetStatus(BigDecimal("79.9")))
        assertEquals(BudgetStatus.WARNING, budgetStatus(BigDecimal("80.0")))
        assertEquals(BudgetStatus.WARNING, budgetStatus(BigDecimal("100.0")))
        assertEquals(BudgetStatus.EXCEEDED, budgetStatus(BigDecimal("100.1")))
    }
}
