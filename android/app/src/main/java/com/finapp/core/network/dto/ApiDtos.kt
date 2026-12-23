package com.finapp.core.network.dto

import com.finapp.core.network.BigDecimalSerializer
import java.math.BigDecimal
import kotlinx.serialization.Serializable

@Serializable
data class AccountRequest(
    val name: String,
    val type: String,
    @Serializable(with = BigDecimalSerializer::class)
    val initialBalance: BigDecimal? = null
)

@Serializable
data class UpdateAccountRequest(val name: String, val type: String)

@Serializable
data class UpdateCategoryBudgetRequest(
    @Serializable(with = BigDecimalSerializer::class)
    val monthlyLimit: BigDecimal?
)

@Serializable
data class CategoryRequest(
    val name: String,
    val type: String,
    val color: String,
    val icon: String,
    @Serializable(with = BigDecimalSerializer::class)
    val monthlyLimit: BigDecimal? = null
)

@Serializable
data class UpdateCategoryRequest(
    val name: String,
    val color: String,
    val icon: String,
    @Serializable(with = BigDecimalSerializer::class)
    val monthlyLimit: BigDecimal? = null
)

@Serializable
data class CategoryRuleRequest(val categoryId: String, val keyword: String, val direction: String, val priority: Int)

@Serializable
data class ExpenseAllocationRequest(
    val categoryId: String,
    @Serializable(with = BigDecimalSerializer::class)
    val amount: BigDecimal
)

@Serializable
data class TransactionRequest(
    val type: String,
    val accountId: String,
    val categoryId: String? = null,
    val targetAccountId: String? = null,
    @Serializable(with = BigDecimalSerializer::class)
    val amount: BigDecimal,
    val occurredOn: String,
    val description: String,
    val allocations: List<ExpenseAllocationRequest>? = null
)

@Serializable
data class UserDto(val id: String, val username: String, val displayName: String, val currency: String)

@Serializable
data class AuthResponse(val accessToken: String, val tokenType: String, val expiresInSeconds: Long, val user: UserDto)

@Serializable
data class LoginRequest(val username: String, val password: String)

@Serializable
data class RegisterRequest(val username: String, val password: String, val displayName: String? = null)

@Serializable
data class AccountDto(
    val id: String,
    val name: String,
    val type: String,
    @Serializable(with = BigDecimalSerializer::class)
    val balance: BigDecimal,
    val createdAt: String? = null
)

@Serializable
data class AccountsResponse(
    @Serializable(with = BigDecimalSerializer::class)
    val totalBalance: BigDecimal,
    val accounts: List<AccountDto>
)

@Serializable
data class CategoryDto(
    val id: String,
    val name: String,
    val type: String,
    val color: String,
    val icon: String,
    val isSystem: Boolean,
    @Serializable(with = BigDecimalSerializer::class)
    val monthlyLimit: BigDecimal?
)

@Serializable
data class BudgetItemDto(
    val categoryId: String,
    val categoryName: String,
    val color: String,
    val icon: String,
    @Serializable(with = BigDecimalSerializer::class)
    val monthlyLimit: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val spent: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val remaining: BigDecimal,
    val percentUsed: Double,
    val status: String
)

@Serializable
data class BudgetsResponse(
    val month: String,
    @Serializable(with = BigDecimalSerializer::class)
    val totalLimit: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val totalSpent: BigDecimal,
    val items: List<BudgetItemDto>
)

@Serializable
data class CategoryRuleDto(
    val id: String,
    val categoryId: String,
    val categoryName: String,
    val keyword: String,
    val direction: String,
    val priority: Int
)

@Serializable
data class TransactionDto(
    val id: String,
    val type: String,
    val accountId: String,
    val accountName: String,
    val targetAccountId: String? = null,
    val targetAccountName: String? = null,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val categoryColor: String? = null,
    val categoryIcon: String? = null,
    @Serializable(with = BigDecimalSerializer::class)
    val amount: BigDecimal,
    val occurredOn: String,
    val description: String,
    val source: String,
    val createdAt: String? = null,
    val allocations: List<ExpenseAllocationDto>? = null
)

@Serializable
data class ExpenseAllocationDto(
    val categoryId: String,
    val categoryName: String,
    val categoryColor: String,
    val categoryIcon: String,
    @Serializable(with = BigDecimalSerializer::class)
    val amount: BigDecimal
)

@Serializable
data class TransactionsResponse(
    val items: List<TransactionDto>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int
)

@Serializable
data class CategoryBreakdownDto(
    val categoryId: String,
    val categoryName: String,
    val color: String,
    val icon: String,
    @Serializable(with = BigDecimalSerializer::class)
    val amount: BigDecimal,
    val sharePercent: Double,
    @Serializable(with = BigDecimalSerializer::class)
    val monthlyLimit: BigDecimal? = null,
    val budgetPercentUsed: Double? = null
)

@Serializable
data class MonthlyReportResponse(
    val month: String,
    val accountId: String? = null,
    @Serializable(with = BigDecimalSerializer::class)
    val totalIncome: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val totalExpense: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val netCashflow: BigDecimal,
    @Serializable(with = BigDecimalSerializer::class)
    val transfersTotal: BigDecimal,
    val expenseBreakdown: List<CategoryBreakdownDto>,
    val incomeBreakdown: List<CategoryBreakdownDto>
)

@Serializable
data class ImportCsvResponse(
    val batchId: String,
    val accountId: String,
    val fileName: String,
    val totalRows: Int,
    val importedCount: Int,
    val skippedDuplicatesCount: Int,
    val autoCategorizedCount: Int,
    val uncategorizedCount: Int,
    @Serializable(with = BigDecimalSerializer::class)
    val newAccountBalance: BigDecimal
)

@Serializable
data class ImportBatchDto(
    val id: String,
    val accountId: String,
    val fileName: String,
    val totalRows: Int,
    val importedCount: Int,
    val skippedDuplicatesCount: Int,
    val autoCategorizedCount: Int,
    val uncategorizedCount: Int,
    val createdAt: String
)

@Serializable
data class HealthResponse(val status: String)
