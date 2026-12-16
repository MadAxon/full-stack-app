package com.finapp.transaction

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/transactions")
class TransactionController(private val transactionService: TransactionService) {
    @GetMapping
    fun getTransactions(
        @AuthenticationPrincipal userId: UUID,
        @Valid params: TransactionSearchParams
    ): TransactionPageResponse = transactionService.getTransactions(
        filter =
        TransactionFilter(
            userId = userId,
            accountId = params.accountId,
            categoryId = params.categoryId,
            type = params.type,
            dateFrom = params.dateFrom,
            dateTo = params.dateTo,
            search = params.search
        ),
        page = params.page,
        size = params.size
    )

    @PostMapping
    fun createTransaction(
        @AuthenticationPrincipal userId: UUID,
        @Valid @RequestBody request: SaveTransactionRequest
    ): ResponseEntity<TransactionDto> =
        ResponseEntity.status(HttpStatus.CREATED).body(transactionService.createTransaction(userId, request))

    @PutMapping("/{id}")
    fun updateTransaction(
        @AuthenticationPrincipal userId: UUID,
        @PathVariable id: UUID,
        @Valid @RequestBody request: SaveTransactionRequest
    ): TransactionDto = transactionService.updateTransaction(userId, id, request)

    @DeleteMapping("/{id}")
    fun deleteTransaction(@AuthenticationPrincipal userId: UUID, @PathVariable id: UUID): ResponseEntity<Void> {
        transactionService.deleteTransaction(userId, id)
        return ResponseEntity.noContent().build()
    }
}

data class TransactionSearchParams(
    val accountId: UUID? = null,
    val categoryId: UUID? = null,
    val type: TransactionType? = null,
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
    val search: String? = null,
    @field:Min(0)
    val page: Int = 0,
    @field:Min(1)
    @field:Max(MAX_PAGE_SIZE)
    val size: Int = DEFAULT_PAGE_SIZE
) {
    companion object {
        private const val DEFAULT_PAGE_SIZE = 50
        private const val MAX_PAGE_SIZE = 200L
    }
}
