package com.finapp.csvimport

import com.finapp.common.BadRequestException
import com.finapp.common.NotFoundException
import com.finapp.transaction.TransactionEntity
import com.finapp.transaction.TransactionSource
import com.finapp.transaction.TransactionType
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile

@Service
class CsvImportService(
    private val parser: CsvStatementParser,
    private val autoMatcher: CategoryAutoMatcher,
    private val transferDescriptionMatcher: TransferDescriptionMatcher,
    private val importBatchRepository: ImportBatchRepository,
    private val persistenceRepository: CsvImportPersistenceRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate
) {
    @Transactional
    fun importCsv(userId: UUID, accountId: UUID, file: MultipartFile): ImportCsvResponse {
        val fileBytes = readFileBytes(file)
        val parsedRows = parser.parse(fileBytes)
        if (!persistenceRepository.lockUser(userId)) {
            throw NotFoundException("Пользователь не найден")
        }

        val initialRowsToInsert = filterNewRowsByMultisetDiff(userId, accountId, parsedRows)
        val fileName = sanitizeFileName(file.originalFilename)
        val now = Instant.now()
        val reconciliation = reconcileAndLock(userId, accountId, initialRowsToInsert, parsedRows, now)
        val request = ImportPersistenceRequest(
            userId = userId,
            accountId = accountId,
            fileName = fileName,
            parsedRows = parsedRows,
            batchId = UUID.randomUUID(),
            now = now,
            reconciliation = reconciliation
        )
        return persistImport(request)
    }

    private fun persistImport(request: ImportPersistenceRequest): ImportCsvResponse {
        val userId = request.userId
        val accountId = request.accountId
        val parsedRows = request.parsedRows
        val batchId = request.batchId
        val now = request.now
        val reconciliation = request.reconciliation
        val categorized =
            buildCategorizedTransactions(
                userId,
                accountId,
                batchId,
                reconciliation.rowsToInsert,
                now
            )
        val batch =
            ImportBatchEntity(
                id = batchId,
                userId = userId,
                accountId = accountId,
                fileName = request.fileName,
                totalRows = parsedRows.size,
                importedCount = categorized.transactions.size + reconciliation.convertedRowsCount,
                skippedDuplicatesCount =
                parsedRows.size - categorized.transactions.size - reconciliation.convertedRowsCount,
                autoCategorizedCount = categorized.autoCategorizedCount,
                uncategorizedCount = categorized.uncategorizedCount,
                createdAt = now
            )
        jdbcAggregateTemplate.insert(batch)
        persistenceRepository.batchInsertTransactions(categorized.transactions)
        persistenceRepository.batchInsertExpenseAllocations(categorized.transactions)
        reconciliation.balanceDeltas
            .filterKeys { it != accountId }
            .forEach { (affectedAccountId, delta) ->
                persistenceRepository.adjustAccountBalance(userId, affectedAccountId, delta)
            }
        val accountDelta = computeBalanceDelta(categorized.transactions)
            .add(reconciliation.balanceDeltas[accountId] ?: BigDecimal.ZERO)
        val newBalance = persistenceRepository.updateAccountBalanceAndFetch(userId, accountId, accountDelta)
        return batch.toResponse(newBalance)
    }

    private fun ImportBatchEntity.toResponse(newBalance: BigDecimal) = ImportCsvResponse(
        batchId = id,
        accountId = accountId,
        fileName = fileName,
        totalRows = totalRows,
        importedCount = importedCount,
        skippedDuplicatesCount = skippedDuplicatesCount,
        autoCategorizedCount = autoCategorizedCount,
        uncategorizedCount = uncategorizedCount,
        newAccountBalance = newBalance
    )

    private fun reconcileAndLock(
        userId: UUID,
        accountId: UUID,
        initialRows: List<ParsedCsvRow>,
        parsedRows: List<ParsedCsvRow>,
        now: Instant
    ): TransferReconciliation {
        val initial = reconcileTransferRows(userId, accountId, initialRows)
        val lockedAccountIds = persistenceRepository.lockAccountsInOrder(userId, initial.affectedAccountIds)
        if (lockedAccountIds.size != initial.affectedAccountIds.size) {
            throw NotFoundException("Счёт не найден")
        }

        val finalRows = filterNewRowsByMultisetDiff(userId, accountId, parsedRows)
        val final = reconcileTransferRows(userId, accountId, finalRows)
        if (!lockedAccountIds.containsAll(final.affectedAccountIds) ||
            final.pendingConversions.map { it.candidate.id } != initial.pendingConversions.map { it.candidate.id }
        ) {
            error("CSV transfer candidates changed after account locking")
        }
        final.pendingConversions.forEach { conversion ->
            if (
                persistenceRepository.convertToTransfer(
                    userId = userId,
                    candidate = conversion.candidate,
                    fromAccountId = conversion.fromAccountId,
                    toAccountId = conversion.toAccountId,
                    updatedAt = now
                ) != 1
            ) {
                error("CSV transfer candidate changed while locked")
            }
        }
        return final
    }

    private fun buildCategorizedTransactions(
        userId: UUID,
        accountId: UUID,
        batchId: UUID,
        rowsToInsert: List<ParsedCsvRow>,
        now: Instant
    ): CategorizedBatch {
        val orderedRules = persistenceRepository.findOrderedRules(userId)
        val fallbacks = persistenceRepository.findFallbackCategories(userId)
        var autoCategorizedCount = 0
        var uncategorizedCount = 0
        val transactions =
            rowsToInsert.map { row ->
                val match = autoMatcher.match(row.type, row.description, orderedRules, fallbacks)
                if (match.autoCategorized) autoCategorizedCount++ else uncategorizedCount++
                TransactionEntity(
                    id = UUID.randomUUID(),
                    userId = userId,
                    type = row.type,
                    accountId = accountId,
                    targetAccountId = null,
                    categoryId = match.categoryId,
                    amount = row.absAmount,
                    occurredOn = row.occurredOn,
                    description = row.description,
                    source = TransactionSource.CSV_IMPORT,
                    importBatchId = batchId,
                    createdAt = now,
                    updatedAt = now
                )
            }
        return CategorizedBatch(transactions, autoCategorizedCount, uncategorizedCount)
    }

    private data class ImportPersistenceRequest(
        val userId: UUID,
        val accountId: UUID,
        val fileName: String,
        val parsedRows: List<ParsedCsvRow>,
        val batchId: UUID,
        val now: Instant,
        val reconciliation: TransferReconciliation
    )

    private data class CategorizedBatch(
        val transactions: List<TransactionEntity>,
        val autoCategorizedCount: Int,
        val uncategorizedCount: Int
    )

    private fun reconcileTransferRows(userId: UUID, accountId: UUID, rows: List<ParsedCsvRow>): TransferReconciliation {
        val rowsToInsert = mutableListOf<ParsedCsvRow>()
        val pendingConversions = mutableListOf<PendingTransferConversion>()
        val claimedCandidateIds = mutableSetOf<UUID>()
        val balanceDeltas = mutableMapOf<UUID, BigDecimal>()
        for (row in rows) {
            val oppositeType =
                when (row.type) {
                    TransactionType.EXPENSE -> TransactionType.INCOME
                    TransactionType.INCOME -> TransactionType.EXPENSE
                    TransactionType.TRANSFER -> error("CSV rows cannot be transfers")
                }
            val candidateMatches =
                persistenceRepository
                    .findTransferCandidates(userId, accountId, oppositeType, row.absAmount)
                    .filter { transferDescriptionMatcher.matches(it.description, row.description) }

            if (candidateMatches.size != 1 || candidateMatches.single().id in claimedCandidateIds) {
                rowsToInsert += row
                continue
            }

            val candidate = candidateMatches.single()
            claimedCandidateIds += candidate.id
            val fromAccountId = if (row.type == TransactionType.EXPENSE) accountId else candidate.accountId
            val toAccountId = if (row.type == TransactionType.INCOME) accountId else candidate.accountId
            pendingConversions += PendingTransferConversion(candidate, fromAccountId, toAccountId)
            val rowDelta = if (row.type == TransactionType.EXPENSE) row.absAmount.negate() else row.absAmount
            balanceDeltas.merge(accountId, rowDelta, BigDecimal::add)
        }

        val affectedAccountIds =
            pendingConversions.flatMap { listOf(it.fromAccountId, it.toAccountId) }.toSet() + accountId
        return TransferReconciliation(
            rowsToInsert = rowsToInsert,
            pendingConversions = pendingConversions,
            affectedAccountIds = affectedAccountIds,
            convertedRowsCount = pendingConversions.size,
            balanceDeltas = balanceDeltas
        )
    }

    private fun transferRepresentsRow(transfer: ExistingTransferRow, accountId: UUID, type: TransactionType): Boolean =
        when (type) {
            TransactionType.EXPENSE -> transfer.accountId == accountId
            TransactionType.INCOME -> transfer.targetAccountId == accountId
            TransactionType.TRANSFER -> false
        }

    private data class PendingTransferConversion(
        val candidate: TransferCandidateRow,
        val fromAccountId: UUID,
        val toAccountId: UUID
    )

    private data class TransferReconciliation(
        val rowsToInsert: List<ParsedCsvRow>,
        val pendingConversions: List<PendingTransferConversion>,
        val affectedAccountIds: Set<UUID>,
        val convertedRowsCount: Int,
        val balanceDeltas: Map<UUID, BigDecimal>
    )

    fun getImportHistory(userId: UUID): List<ImportBatchDto> =
        importBatchRepository.findAllByUserIdOrderByCreatedAtDesc(userId).map { it.toDto() }

    private fun readFileBytes(file: MultipartFile): ByteArray {
        if (file.isEmpty) {
            throw BadRequestException(message = "CSV-файл пуст", code = "INVALID_CSV_FORMAT")
        }
        return try {
            file.bytes
        } catch (ex: IOException) {
            throw BadRequestException(
                message = "Не удалось прочитать загруженный CSV-файл",
                code = "INVALID_CSV_FORMAT"
            ).apply { initCause(ex) }
        }
    }

    private fun filterNewRowsByMultisetDiff(
        userId: UUID,
        accountId: UUID,
        parsedRows: List<ParsedCsvRow>
    ): List<ParsedCsvRow> {
        val minDate = parsedRows.minOf { it.occurredOn }
        val maxDate = parsedRows.maxOf { it.occurredOn }
        val existingCounts =
            persistenceRepository
                .findExistingKeysInRange(userId, accountId, minDate, maxDate)
                .groupingBy { dedupKey(it.occurredOn, it.type, it.amount, it.description) }
                .eachCount()

        val existingTransfers = persistenceRepository.findExistingTransfersForAccount(userId, accountId)
            .toMutableList()
        val transferMatchedRows = mutableSetOf<Int>()
        for ((index, row) in parsedRows.withIndex()) {
            val transferIndex = existingTransfers.indexOfFirst { transfer ->
                transfer.amount.compareTo(row.absAmount) == 0 &&
                    transferRepresentsRow(transfer, accountId, row.type) &&
                    transferDescriptionMatcher.matches(transfer.description, row.description)
            }
            if (transferIndex >= 0) {
                existingTransfers.removeAt(transferIndex)
                transferMatchedRows += index
            }
        }
        val remainingRows = parsedRows.filterIndexed { index, _ -> index !in transferMatchedRows }

        val groupedCsvRows =
            remainingRows.groupByTo(LinkedHashMap()) { row ->
                dedupKey(row.occurredOn, row.type, row.absAmount, row.description)
            }

        val rowsToInsert = mutableListOf<ParsedCsvRow>()
        for ((key, csvGroup) in groupedCsvRows) {
            val existingCount = existingCounts[key] ?: 0
            val toInsertCount = maxOf(0, csvGroup.size - existingCount)
            if (toInsertCount > 0) {
                rowsToInsert.addAll(csvGroup.take(toInsertCount))
            }
        }
        return rowsToInsert
    }

    private fun dedupKey(
        occurredOn: LocalDate,
        type: TransactionType,
        amount: BigDecimal,
        description: String
    ): DedupKey = DedupKey(
        occurredOn = occurredOn,
        type = type,
        absAmount = amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
        normalizedDescription = description.trim().replace(WHITESPACE_REGEX, " ")
    )

    private fun computeBalanceDelta(transactions: List<TransactionEntity>): BigDecimal = transactions
        .fold(BigDecimal.ZERO) { acc, tx ->
            when (tx.type) {
                TransactionType.INCOME -> acc.add(tx.amount)
                TransactionType.EXPENSE -> acc.subtract(tx.amount)
                TransactionType.TRANSFER -> acc
            }
        }
        .setScale(MONEY_SCALE, RoundingMode.HALF_UP)

    private fun sanitizeFileName(rawName: String?): String {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return DEFAULT_FILE_NAME
        }
        return trimmed.take(MAX_FILE_NAME_LENGTH)
    }

    private fun ImportBatchEntity.toDto(): ImportBatchDto = ImportBatchDto(
        id = id,
        accountId = accountId,
        fileName = fileName,
        totalRows = totalRows,
        importedCount = importedCount,
        skippedDuplicatesCount = skippedDuplicatesCount,
        autoCategorizedCount = autoCategorizedCount,
        uncategorizedCount = uncategorizedCount,
        createdAt = createdAt
    )

    private data class DedupKey(
        val occurredOn: LocalDate,
        val type: TransactionType,
        val absAmount: BigDecimal,
        val normalizedDescription: String
    )

    companion object {
        private const val MONEY_SCALE = 2
        private const val MAX_FILE_NAME_LENGTH = 255
        private const val DEFAULT_FILE_NAME = "statement.csv"
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}

data class ImportCsvResponse(
    val batchId: UUID,
    val accountId: UUID,
    val fileName: String,
    val totalRows: Int,
    val importedCount: Int,
    val skippedDuplicatesCount: Int,
    val autoCategorizedCount: Int,
    val uncategorizedCount: Int,
    val newAccountBalance: BigDecimal
)

data class ImportBatchDto(
    val id: UUID,
    val accountId: UUID,
    val fileName: String,
    val totalRows: Int,
    val importedCount: Int,
    val skippedDuplicatesCount: Int,
    val autoCategorizedCount: Int,
    val uncategorizedCount: Int,
    val createdAt: Instant
)
