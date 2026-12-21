package com.finapp.feature.csvimport

import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.ImportBatchDto
import com.finapp.core.network.dto.ImportCsvResponse
import com.finapp.core.ui.UiText

data class CsvImportUiState(
    val accounts: List<AccountDto> = emptyList(),
    val selectedAccountId: String = "",
    val importHistory: List<ImportBatchDto> = emptyList(),
    val result: ImportCsvResponse? = null,
    val isLoading: Boolean = true,
    val isUploading: Boolean = false,
    val isRetryAvailable: Boolean = true,
    val error: UiText? = null,
    val isNetworkError: Boolean = false
)

sealed interface CsvImportEffect {
    data class ShowMessage(val message: UiText) : CsvImportEffect
}

internal const val CSV_IMPORT_FILE_TOO_LARGE = "CSV_IMPORT_FILE_TOO_LARGE"
internal const val CSV_IMPORT_FILE_UNAVAILABLE = "CSV_IMPORT_FILE_UNAVAILABLE"
