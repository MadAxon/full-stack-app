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
    private val importBatchRepository: ImportBatchRepository,
    private val persistenceRepository: CsvImportPersistenceRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate
) {
    @Transactional
    fun importCsv(userId: UUID, accountId: UUID, file: MultipartFile): ImportCsvResponse {
        val parsedRows = parser.parse(readFileBytes(file))
        val sanitizedFileName = sanitizeFileName(file.originalFilename)
        if (!persistenceRepository.lockAccount(userId, accountId)) {
            throw NotFoundException("Счёт не найден")
        }

        val rowsToInsert = filterNewRowsByMultisetDiff(userId, accountId, parsedRows)
        val skippedDuplicatesCount = parsedRows.size - rowsToInsert.size
        val batchId = UUID.randomUUID()
        val now = Instant.now()
        val categorized = buildCategorizedTransactions(userId, accountId, batchId, rowsToInsert, now)

        val batch =
            ImportBatchEntity(
                id = batchId,
                userId = userId,
                accountId = accountId,
                fileName = sanitizedFileName,
                totalRows = parsedRows.size,
                importedCount = categorized.transactions.size,
                skippedDuplicatesCount = skippedDuplicatesCount,
                autoCategorizedCount = categorized.autoCategorizedCount,
                uncategorizedCount = categorized.uncategorizedCount,
                createdAt = now
            )
        jdbcAggregateTemplate.insert(batch)
        persistenceRepository.batchInsertTransactions(categorized.transactions)

        val newBalance =
            persistenceRepository.updateAccountBalanceAndFetch(
                userId,
                accountId,
                computeBalanceDelta(categorized.transactions)
            )
        return ImportCsvResponse(
            batchId = batch.id,
            accountId = batch.accountId,
            fileName = batch.fileName,
            totalRows = batch.totalRows,
            importedCount = batch.importedCount,
            skippedDuplicatesCount = batch.skippedDuplicatesCount,
            autoCategorizedCount = batch.autoCategorizedCount,
            uncategorizedCount = batch.uncategorizedCount,
            newAccountBalance = newBalance
        )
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

    private data class CategorizedBatch(
        val transactions: List<TransactionEntity>,
        val autoCategorizedCount: Int,
        val uncategorizedCount: Int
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

        val groupedCsvRows =
            parsedRows.groupByTo(LinkedHashMap()) { row ->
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
