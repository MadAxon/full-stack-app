package com.finapp.transaction

import com.finapp.common.BadRequestException
import com.finapp.common.ErrorDetail
import com.finapp.common.NotFoundException
import jakarta.validation.constraints.Size
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class TransactionService(
    private val transactionRepository: TransactionRepository,
    private val queryRepository: TransactionQueryRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate
) {
    fun getTransactions(filter: TransactionFilter, page: Int, size: Int): TransactionPageResponse =
        queryRepository.findPage(filter, page, size)

    @Transactional
    fun createTransaction(userId: UUID, request: SaveTransactionRequest): TransactionDto {
        val normalized = normalizeAndValidate(userId, request)
        lockAndVerifyAccounts(userId, affectedAccountIds(normalized.accountId, normalized.targetAccountId))

        val now = Instant.now()
        val entity =
            TransactionEntity(
                id = UUID.randomUUID(),
                userId = userId,
                type = normalized.type,
                accountId = normalized.accountId,
                targetAccountId = normalized.targetAccountId,
                categoryId = normalized.categoryId,
                amount = normalized.amount,
                occurredOn = normalized.occurredOn,
                description = normalized.description,
                source = TransactionSource.MANUAL,
                importBatchId = null,
                createdAt = now,
                updatedAt = now
            )

        val inserted = jdbcAggregateTemplate.insert(entity)
        val deltas = mutableMapOf<UUID, BigDecimal>()
        accumulateImpact(deltas, inserted, 1)
        applyBalanceDeltas(userId, deltas)

        return requireDto(inserted.id, userId)
    }

    @Transactional
    fun updateTransaction(userId: UUID, transactionId: UUID, request: SaveTransactionRequest): TransactionDto {
        val current =
            transactionRepository.findByIdAndUserIdForUpdate(transactionId, userId)
                ?: throw NotFoundException("Операция не найдена")
        val normalized = normalizeAndValidate(userId, request)

        val accountIdsToLock =
            affectedAccountIds(current.accountId, current.targetAccountId) +
                affectedAccountIds(normalized.accountId, normalized.targetAccountId)
        lockAndVerifyAccounts(userId, accountIdsToLock)

        val updatedEntity =
            current.copy(
                type = normalized.type,
                accountId = normalized.accountId,
                targetAccountId = normalized.targetAccountId,
                categoryId = normalized.categoryId,
                amount = normalized.amount,
                occurredOn = normalized.occurredOn,
                description = normalized.description
            )
        val deltas = mutableMapOf<UUID, BigDecimal>()
        accumulateImpact(deltas, current, -1)
        accumulateImpact(deltas, updatedEntity, 1)

        queryRepository.updateTransaction(updatedEntity)
        applyBalanceDeltas(userId, deltas)

        return requireDto(transactionId, userId)
    }

    @Transactional
    fun deleteTransaction(userId: UUID, transactionId: UUID) {
        val current =
            transactionRepository.findByIdAndUserIdForUpdate(transactionId, userId)
                ?: throw NotFoundException("Операция не найдена")
        lockAndVerifyAccounts(userId, affectedAccountIds(current.accountId, current.targetAccountId))

        transactionRepository.deleteByIdAndUserId(transactionId, userId)

        val deltas = mutableMapOf<UUID, BigDecimal>()
        accumulateImpact(deltas, current, -1)
        applyBalanceDeltas(userId, deltas)
    }

    private fun normalizeAndValidate(userId: UUID, request: SaveTransactionRequest): NormalizedTransaction {
        val scaledAmount = request.amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        if (scaledAmount <= BigDecimal.ZERO) {
            throw BadRequestException(
                message = "Сумма операции должна быть больше 0",
                details = listOf(ErrorDetail(field = "amount", reason = "must be greater than 0.00"))
            )
        }
        val description = request.description?.trim().orEmpty()
        if (description.length > MAX_DESCRIPTION_LENGTH) {
            throw BadRequestException(
                message = "Описание не должно превышать 500 символов",
                details = listOf(ErrorDetail(field = "description", reason = "length must be <= 500"))
            )
        }
        validateTypeConstraints(userId, request)
        return NormalizedTransaction(
            type = request.type,
            accountId = request.accountId,
            targetAccountId = request.targetAccountId,
            categoryId = request.categoryId,
            amount = scaledAmount,
            occurredOn = request.occurredOn,
            description = description
        )
    }

    private fun validateTypeConstraints(userId: UUID, request: SaveTransactionRequest) {
        if (request.type == TransactionType.TRANSFER) {
            validateTransfer(request)
            return
        }
        if (request.targetAccountId != null) {
            throw BadRequestException("Счёт зачисления указывается только для перевода")
        }
        val categoryId =
            request.categoryId
                ?: throw BadRequestException("Для операции дохода или расхода необходимо указать категорию")
        verifyCategoryMatchesType(userId, categoryId, request.type)
    }

    private fun verifyCategoryMatchesType(userId: UUID, categoryId: UUID, type: TransactionType) {
        val categoryType =
            queryRepository.findCategoryTypeByIdAndUserId(categoryId, userId)
                ?: throw NotFoundException("Категория не найдена")
        if (categoryType != type.name) {
            throw BadRequestException("Тип категории не соответствует типу операции")
        }
    }

    private fun validateTransfer(request: SaveTransactionRequest) {
        val targetId =
            request.targetAccountId
                ?: throw BadRequestException("Для перевода необходимо указать счёт зачисления")
        if (targetId == request.accountId || request.categoryId != null) {
            throw BadRequestException(
                if (targetId == request.accountId) {
                    "Счёт списания и счёт зачисления не должны совпадать"
                } else {
                    "Для перевода категория не указывается"
                }
            )
        }
    }

    private fun requireDto(id: UUID, userId: UUID): TransactionDto = queryRepository.findDtoByIdAndUserId(id, userId)
        ?: throw NotFoundException("Операция не найдена")

    private fun lockAndVerifyAccounts(userId: UUID, accountIds: Set<UUID>) {
        val locked = queryRepository.lockAccountsInOrder(userId, accountIds)
        if (locked.size != accountIds.size) {
            throw NotFoundException("Счёт не найден")
        }
    }

    private fun affectedAccountIds(accountId: UUID, targetAccountId: UUID?): Set<UUID> =
        if (targetAccountId != null) setOf(accountId, targetAccountId) else setOf(accountId)

    private fun accumulateImpact(deltas: MutableMap<UUID, BigDecimal>, tx: TransactionEntity, sign: Int) {
        val signedAmount = tx.amount.multiply(BigDecimal.valueOf(sign.toLong()))
        when (tx.type) {
            TransactionType.INCOME -> deltas.merge(tx.accountId, signedAmount, BigDecimal::add)
            TransactionType.EXPENSE -> deltas.merge(tx.accountId, signedAmount.negate(), BigDecimal::add)
            TransactionType.TRANSFER -> {
                deltas.merge(tx.accountId, signedAmount.negate(), BigDecimal::add)
                tx.targetAccountId?.let { targetId ->
                    deltas.merge(targetId, signedAmount, BigDecimal::add)
                }
            }
        }
    }

    private fun applyBalanceDeltas(userId: UUID, deltas: Map<UUID, BigDecimal>) {
        deltas.entries
            .sortedBy { it.key }
            .forEach { (accountId, delta) ->
                if (delta.compareTo(BigDecimal.ZERO) != 0) {
                    queryRepository.adjustAccountBalance(accountId, userId, delta)
                }
            }
    }

    private data class NormalizedTransaction(
        val type: TransactionType,
        val accountId: UUID,
        val targetAccountId: UUID?,
        val categoryId: UUID?,
        val amount: BigDecimal,
        val occurredOn: LocalDate,
        val description: String
    )

    companion object {
        private const val MONEY_SCALE = 2
        private const val MAX_DESCRIPTION_LENGTH = 500
    }
}

data class SaveTransactionRequest(
    val type: TransactionType,
    val accountId: UUID,
    val targetAccountId: UUID? = null,
    val categoryId: UUID? = null,
    val amount: BigDecimal,
    val occurredOn: LocalDate,
    @field:Size(max = 500, message = "описание не должно превышать 500 символов")
    val description: String? = null
)

data class TransactionDto(
    val id: UUID,
    val type: TransactionType,
    val accountId: UUID,
    val accountName: String,
    val targetAccountId: UUID?,
    val targetAccountName: String?,
    val categoryId: UUID?,
    val categoryName: String?,
    val categoryColor: String?,
    val categoryIcon: String?,
    val amount: BigDecimal,
    val occurredOn: LocalDate,
    val description: String,
    val source: TransactionSource,
    val createdAt: Instant
)

data class TransactionPageResponse(
    val items: List<TransactionDto>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int
)
