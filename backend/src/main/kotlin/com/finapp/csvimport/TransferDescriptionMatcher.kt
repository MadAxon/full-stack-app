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
        .filter { it.length >= MIN_TOKEN_LENGTH }
        .toSet()

    companion object {
        private const val MIN_TOKEN_LENGTH = 3
        private const val MIN_JACCARD_SIMILARITY = 0.5
        private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
    }
}
