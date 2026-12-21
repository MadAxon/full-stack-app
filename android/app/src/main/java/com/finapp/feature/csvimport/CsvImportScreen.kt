package com.finapp.feature.csvimport

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.finapp.R
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.ImportBatchDto
import com.finapp.core.network.dto.ImportCsvResponse
import com.finapp.core.ui.MoneyFormatter
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.koin.androidx.compose.koinViewModel

private val csvMimeTypes = arrayOf("text/csv", "text/comma-separated-values", "application/csv", "*/*")

@Composable
fun CsvImportRoute(
    onOpenAccounts: () -> Unit,
    onOpenTransactions: (String) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: CsvImportViewModel = koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.onFileSelected(it.toString()) }
    }
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is CsvImportEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message.resolve(context))
                }
            }
        }
    }
    CsvImportScreen(
        uiState = state,
        snackbarHostState = snackbarHostState,
        onRetry = viewModel::onRetryClick,
        onSelectAccount = viewModel::onSelectAccount,
        onPickFile = { documentPicker.launch(csvMimeTypes) },
        onOpenAccounts = onOpenAccounts,
        onOpenTransactions = onOpenTransactions,
        onOpenSettings = onOpenSettings
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CsvImportScreen(
    uiState: CsvImportUiState,
    snackbarHostState: SnackbarHostState,
    onRetry: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onPickFile: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenTransactions: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.csv_import_title)) }) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (uiState.isLoading) {
            CircularProgressIndicator(modifier = Modifier.padding(padding).padding(24.dp))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        stringResource(R.string.csv_import_account_label),
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (uiState.accounts.isEmpty()) {
                        if (uiState.error == null) {
                            Text(
                                stringResource(R.string.csv_import_no_accounts),
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                            Button(onClick = onOpenAccounts) {
                                Text(stringResource(R.string.csv_import_create_account))
                            }
                        }
                    } else {
                        AccountSelector(
                            accounts = uiState.accounts,
                            selectedId = uiState.selectedAccountId,
                            enabled = !uiState.isUploading,
                            onSelect = onSelectAccount
                        )
                        Button(
                            onClick = onPickFile,
                            enabled = !uiState.isUploading && uiState.selectedAccountId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        ) {
                            Text(stringResource(R.string.csv_import_pick_file))
                        }
                    }
                }
                if (uiState.isUploading) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator()
                            Text(stringResource(R.string.csv_import_uploading))
                        }
                    }
                }
                uiState.error?.let { error ->
                    item {
                        Text(error.resolve(context), color = MaterialTheme.colorScheme.error)
                        if (uiState.isRetryAvailable || uiState.isNetworkError) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (uiState.isRetryAvailable) {
                                    OutlinedButton(onClick = onRetry) {
                                        Text(stringResource(R.string.action_retry))
                                    }
                                }
                                if (uiState.isNetworkError) {
                                    OutlinedButton(onClick = onOpenSettings) {
                                        Text(stringResource(R.string.action_server_settings))
                                    }
                                }
                            }
                        }
                    }
                }
                uiState.result?.let { result ->
                    item { ImportResultCard(result, onOpenTransactions) }
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                stringResource(R.string.csv_import_format_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(stringResource(R.string.csv_import_format_description))
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.csv_import_history_title), style = MaterialTheme.typography.titleLarge)
                }
                if (uiState.importHistory.isEmpty()) {
                    item { Text(stringResource(R.string.csv_import_history_empty)) }
                } else {
                    items(uiState.importHistory, key = { it.id }) { batch -> ImportHistoryItem(batch) }
                }
            }
        }
    }
}

@Composable
private fun AccountSelector(
    accounts: List<AccountDto>,
    selectedId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = accounts.firstOrNull { it.id == selectedId }
    Column {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(selected?.name ?: stringResource(R.string.csv_import_select_account))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            accounts.forEach { account ->
                DropdownMenuItem(
                    text = { Text(account.name) },
                    enabled = enabled,
                    onClick = {
                        onSelect(account.id)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ImportResultCard(result: ImportCsvResponse, onOpenTransactions: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.csv_import_result_title), style = MaterialTheme.typography.titleMedium)
            ResultLine(R.string.csv_import_total_rows, result.totalRows)
            ResultLine(R.string.csv_import_imported, result.importedCount)
            ResultLine(R.string.csv_import_duplicates, result.skippedDuplicatesCount)
            ResultLine(R.string.csv_import_auto_categorized, result.autoCategorizedCount)
            ResultLine(R.string.csv_import_uncategorized, result.uncategorizedCount)
            Text(stringResource(R.string.csv_import_new_balance, MoneyFormatter.formatRub(result.newAccountBalance)))
            Button(onClick = { onOpenTransactions(result.accountId) }) {
                Text(stringResource(R.string.csv_import_open_transactions))
            }
        }
    }
}

@Composable
private fun ResultLine(label: Int, count: Int) {
    Text(stringResource(label, count))
}

@Composable
private fun ImportHistoryItem(batch: ImportBatchDto) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(batch.fileName, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.csv_import_history_date, batch.createdAt.toDisplayDate()))
            Text(stringResource(R.string.csv_import_history_summary, batch.totalRows, batch.importedCount))
            Text(stringResource(R.string.csv_import_duplicates, batch.skippedDuplicatesCount))
            Text(stringResource(R.string.csv_import_auto_categorized, batch.autoCategorizedCount))
            Text(stringResource(R.string.csv_import_uncategorized, batch.uncategorizedCount))
        }
    }
}

private fun String.toDisplayDate(): String = runCatching {
    Instant.parse(this).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale("ru", "RU")))
}.getOrDefault(this)

@Preview(showBackground = true)
@Composable
private fun CsvImportScreenPreview() {
    val account = AccountDto("sample", "Основная карта", "CARD", BigDecimal("12500.50"))
    CsvImportScreen(
        uiState = CsvImportUiState(accounts = listOf(account), selectedAccountId = account.id),
        snackbarHostState = SnackbarHostState(),
        onRetry = {},
        onSelectAccount = {},
        onPickFile = {},
        onOpenAccounts = {},
        onOpenTransactions = {},
        onOpenSettings = {}
    )
}

@Suppress("SpreadOperator")
private fun UiText.resolve(context: android.content.Context): String = when (this) {
    is UiText.Resource -> context.getString(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}
