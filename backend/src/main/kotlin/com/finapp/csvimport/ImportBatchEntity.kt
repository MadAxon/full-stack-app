package com.finapp.csvimport

import java.time.Instant
import java.util.UUID
import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table

@Table("import_batches")
data class ImportBatchEntity(
    @Id
    val id: UUID,
    val userId: UUID,
    val accountId: UUID,
    val fileName: String,
    val totalRows: Int,
    val importedCount: Int,
    val skippedDuplicatesCount: Int,
    val autoCategorizedCount: Int,
    val uncategorizedCount: Int,
    val createdAt: Instant = Instant.now()
)
