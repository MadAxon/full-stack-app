package com.finapp.csvimport

import java.util.Locale
import org.springframework.stereotype.Component

@Component
class TransferDescriptionMatcher {
    fun matches(first: String, second: String): Boolean {
        val firstTokens = tokens(first)
        val secondTokens = tokens(second)
        if (firstTokens.isEmpty() || secondTokens.isEmpty()) return false
        val intersectionSize = firstTokens.intersect(secondTokens).size
        val unionSize = firstTokens.union(secondTokens).size
        return intersectionSize.toDouble() / unionSize >= MIN_JACCARD_SIMILARITY
    }

    private fun tokens(description: String): Set<String> = TOKEN_SPLIT_REGEX
        .split(description.lowercase(Locale.ROOT))
        .asSequence()
        .filter { it.length >= MIN_TOKEN_LENGTH }
        .map { token ->
            token.replace('ё', 'е').let { normalized -> TOKEN_CANONICAL_FORMS[normalized] ?: normalized }
        }
        .toSet()

    companion object {
        private const val MIN_TOKEN_LENGTH = 3
        private const val MIN_JACCARD_SIMILARITY = 0.5
        private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
        private val ACCOUNT_FORMS =
            setOf(
                "счет", "счета", "счету", "счетом", "счете", "счетов", "счетам", "счетами", "счетах"
            )
        private val OWNERSHIP_FORMS =
            setOf(
                "свой", "своя", "свое", "свои", "своего", "своей", "своему", "свою", "своим", "своем",
                "своих", "своими", "своею"
            )
        private val TRANSFER_FORMS =
            setOf(
                "перевод", "перевода", "переводу", "переводом", "переводе", "переводы", "переводов",
                "переводам", "переводами", "переводах"
            )

        private val TOKEN_CANONICAL_FORMS =
            buildMap {
                addCanonicalForms("счет", ACCOUNT_FORMS)
                addCanonicalForms("свой", OWNERSHIP_FORMS)
                addCanonicalForms("перевод", TRANSFER_FORMS)
            }

        private fun MutableMap<String, String>.addCanonicalForms(canonical: String, forms: Set<String>) {
            forms.forEach { put(it, canonical) }
        }
    }
}
