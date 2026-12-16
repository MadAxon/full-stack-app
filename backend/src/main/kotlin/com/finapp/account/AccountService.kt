package com.finapp.account

import com.finapp.common.ConflictException
import com.finapp.common.NotFoundException
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AccountService(
    private val accountRepository: AccountRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate
) {
    fun getAccounts(userId: UUID): AccountsListResponse {
        val accounts = accountRepository.findAllByUserId(userId)
        val totalBalance =
            accounts
                .fold(BigDecimal.ZERO) { acc, entity -> acc.add(entity.balance) }
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        return AccountsListResponse(
            totalBalance = totalBalance,
            accounts = accounts.map { it.toDto() }
        )
    }

    @Transactional
    fun createAccount(userId: UUID, request: CreateAccountRequest): AccountDto {
        val trimmedName = request.name.trim()
        if (accountRepository.existsByUserIdAndNameIgnoreCase(userId, trimmedName)) {
            throw accountNameConflict()
        }
        val initialBalance = (request.initialBalance ?: BigDecimal.ZERO).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        val entity =
            AccountEntity(
                id = UUID.randomUUID(),
                userId = userId,
                name = trimmedName,
                type = request.type,
                balance = initialBalance,
                createdAt = Instant.now()
            )
        return saveHandlingDuplicateName { jdbcAggregateTemplate.insert(entity) }.toDto()
    }

    @Transactional
    fun updateAccount(userId: UUID, accountId: UUID, request: UpdateAccountRequest): AccountDto {
        requireAccount(accountId, userId)
        val trimmedName = request.name.trim()
        if (accountRepository.existsByUserIdAndNameIgnoreCaseExcludingId(userId, trimmedName, accountId)) {
            throw accountNameConflict()
        }
        val updated =
            saveHandlingDuplicateName {
                accountRepository.updateNameAndType(accountId, userId, trimmedName, request.type)
                requireAccount(accountId, userId)
            }
        return updated.toDto()
    }

    private fun requireAccount(accountId: UUID, userId: UUID): AccountEntity =
        accountRepository.findByIdAndUserId(accountId, userId)
            ?: throw NotFoundException("Счёт не найден")

    @Transactional
    fun deleteAccount(userId: UUID, accountId: UUID) {
        if (accountRepository.findByIdAndUserId(accountId, userId) == null) {
            throw NotFoundException("Счёт не найден")
        }
        if (accountRepository.hasTransactions(userId, accountId)) {
            throw accountHasTransactionsConflict()
        }
        deleteAccountCheckingConstraint(accountId, userId)
    }

    private fun deleteAccountCheckingConstraint(accountId: UUID, userId: UUID) {
        try {
            accountRepository.deleteByIdAndUserId(accountId, userId)
        } catch (ex: DataIntegrityViolationException) {
            throw accountHasTransactionsConflict(ex)
        }
    }

    private fun saveHandlingDuplicateName(action: () -> AccountEntity): AccountEntity = try {
        action()
    } catch (ex: DuplicateKeyException) {
        throw accountNameConflict(ex)
    }

    private fun accountNameConflict(cause: Throwable? = null): ConflictException = ConflictException(
        message = "Счёт с таким названием уже существует",
        code = "ACCOUNT_NAME_ALREADY_EXISTS"
    ).apply { cause?.let { initCause(it) } }

    private fun accountHasTransactionsConflict(cause: Throwable? = null): ConflictException = ConflictException(
        message = "Невозможно удалить счёт, так как по нему есть операции",
        code = "ACCOUNT_HAS_TRANSACTIONS"
    ).apply { cause?.let { initCause(it) } }

    private fun AccountEntity.toDto(): AccountDto = AccountDto(
        id = id,
        name = name,
        type = type,
        balance = balance.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
        createdAt = createdAt
    )

    companion object {
        private const val MONEY_SCALE = 2
    }
}

data class CreateAccountRequest(
    @field:NotBlank(message = "название счёта не должно быть пустым")
    @field:Size(max = 100, message = "название счёта не должно превышать 100 символов")
    val name: String,
    val type: AccountType,
    val initialBalance: BigDecimal? = null
)

data class UpdateAccountRequest(
    @field:NotBlank(message = "название счёта не должно быть пустым")
    @field:Size(max = 100, message = "название счёта не должно превышать 100 символов")
    val name: String,
    val type: AccountType
)

data class AccountDto(
    val id: UUID,
    val name: String,
    val type: AccountType,
    val balance: BigDecimal,
    val createdAt: Instant
)

data class AccountsListResponse(val totalBalance: BigDecimal, val accounts: List<AccountDto>)
