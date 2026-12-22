package com.finapp.csvimport

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TransferDescriptionMatcherTest {
    private val matcher = TransferDescriptionMatcher()

    @Test
    fun `matches similar case-insensitive descriptions by token Jaccard similarity`() {
        assertThat(matcher.matches("Перевод между счетами", "ПЕРЕВОД между счетами"))
            .isTrue()
        assertThat(matcher.matches("Перевод на накопительный счет", "Перевод на накопительный счет"))
            .isTrue()
    }

    @Test
    fun `accepts similarity at threshold and rejects similarity below threshold`() {
        assertThat(matcher.matches("перевод между своими счетами", "перевод между"))
            .isTrue()
        assertThat(matcher.matches("перевод между своими счетами карта", "перевод между"))
            .isFalse()
    }

    @Test
    fun `does not match unrelated purchases or descriptions without useful tokens`() {
        assertThat(matcher.matches("Перевод между счетами", "Покупка ноутбука"))
            .isFalse()
        assertThat(matcher.matches("на в", "от из"))
            .isFalse()
    }
}
