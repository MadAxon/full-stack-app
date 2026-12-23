@file:Suppress("TooManyFunctions")

package com.finapp.feature.transactions

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.finapp.R
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.TransactionDto
import com.finapp.core.ui.MoneyFormatter
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.koin.androidx.compose.koinViewModel

private const val PAGINATION_PREFETCH_DISTANCE = 4

@Composable
fun TransactionsRoute(
    initialAccountId: String? = null,
    initialCategoryId: String? = null,
    initialMonth: String? = null,
    openCreateOnLaunch: Boolean = false,
    onNavigateToSettings: () -> Unit,
    onNavigateToAccounts: () -> Unit = {},
    onNavigateToCsvImport: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    viewModel: TransactionsViewModel = koinViewModel()
) {
    LaunchedEffect(initialAccountId, initialCategoryId, initialMonth, openCreateOnLaunch) {
        viewModel.onInitialAccountId(initialAccountId)
        viewModel.onInitialReportFilter(initialCategoryId, initialMonth)
        if (openCreateOnLaunch) viewModel.onOpenCreateEditor()
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is TransactionsEffect.ShowSnackbar -> snackbarHostState.showSnackbar(
                        effect.message.resolve(context)
                    )
                    TransactionsEffect.NavigateToSettings -> onNavigateToSettings()
                    TransactionsEffect.NavigateToAccounts -> onNavigateToAccounts()
                }
            }
        }
    }
    TransactionsScreen(
        uiState = state,
        snackbarHostState = snackbarHostState,
        onRetry = viewModel::onRetryClick,
        onOpenSettings = viewModel::onOpenSettingsClick,
        onFiltersChanged = viewModel::onFiltersChanged,
        onSearchChanged = viewModel::onSearchChanged,
        onLoadNextPage = viewModel::onLoadNextPage,
        onCreate = viewModel::onOpenCreateEditor,
        onEdit = viewModel::onOpenEditEditor,
        onEditorChanged = viewModel::onEditorChanged,
        onSaveEditor = viewModel::onSaveEditor,
        onDeleteEditor = viewModel::onDeleteEditorTransaction,
        onCloseEditor = viewModel::onCloseEditor,
        onOpenCsvImport = onNavigateToCsvImport,
        modifier = Modifier.fillMaxSize()
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    uiState: TransactionsUiState,
    snackbarHostState: SnackbarHostState,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onFiltersChanged: (TransactionFilters) -> Unit,
    onSearchChanged: (String) -> Unit,
    onLoadNextPage: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (TransactionDto) -> Unit,
    onEditorChanged: (TransactionEditorState) -> Unit,
    onSaveEditor: () -> Unit,
    onDeleteEditor: () -> Unit,
    onCloseEditor: () -> Unit,
    onOpenCsvImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreate, modifier = Modifier.testTag("transactions-create")) {
                Text(stringResource(R.string.transactions_add))
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            TransactionFiltersPanel(uiState, onFiltersChanged, onSearchChanged)
            OutlinedButton(onClick = onOpenCsvImport, modifier = Modifier.padding(vertical = 8.dp)) {
                Text(stringResource(R.string.csv_import_shortcut))
            }
            when (val content = uiState.content) {
                TransactionsContentState.Loading -> CircularProgressIndicator(modifier = Modifier.padding(24.dp))
                TransactionsContentState.Empty -> Text(
                    stringResource(R.string.transactions_empty),
                    modifier = Modifier.padding(top = 24.dp)
                )
                is TransactionsContentState.Error -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(content.message.resolve(), color = MaterialTheme.colorScheme.error)
                    Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                    if (content.isNetworkError) {
                        OutlinedButton(onClick = onOpenSettings) {
                            Text(stringResource(R.string.action_server_settings))
                        }
                    }
                }
                is TransactionsContentState.Ready -> {
                    val listState = rememberLazyListState()
                    LaunchedEffect(listState, content.items.size) {
                        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                            .collect { lastIndex ->
                                if (lastIndex >= 0 &&
                                    listState.layoutInfo.totalItemsCount > 0 &&
                                    lastIndex >= listState.layoutInfo.totalItemsCount - PAGINATION_PREFETCH_DISTANCE
                                ) {
                                    onLoadNextPage()
                                }
                            }
                    }
                    val grouped = content.items.groupBy { it.occurredOn }
                    LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                        grouped.forEach { (date, entries) ->
                            item(key = "date-$date") {
                                Text(
                                    dateTitle(date),
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            items(entries, key = { it.id }) { transaction ->
                                TransactionRow(transaction, onClick = { onEdit(transaction) })
                                Divider()
                            }
                        }
                        if (content.isLoadingMore) {
                            item {
                                CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                            }
                        }
                        content.appendError?.let { error ->
                            item {
                                Text(error.resolve(), color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = onLoadNextPage) { Text(stringResource(R.string.action_retry)) }
                            }
                        }
                    }
                }
            }
            uiState.editor?.let { editor ->
                TransactionEditorDialog(
                    state = editor,
                    accounts = uiState.accounts,
                    categories = uiState.categories,
                    error = uiState.validationError,
                    isSaving = uiState.isSaving,
                    isDeleting = uiState.isDeleting,
                    onChanged = onEditorChanged,
                    onSave = onSaveEditor,
                    onDelete = onDeleteEditor,
                    onDismiss = onCloseEditor
                )
            }
        }
    }
}

@Composable
private fun TransactionFiltersPanel(
    uiState: TransactionsUiState,
    onFiltersChanged: (TransactionFilters) -> Unit,
    onSearchChanged: (String) -> Unit
) {
    val filters = uiState.filters
    val filterCategories = when (filters.type) {
        TransactionType.INCOME, TransactionType.EXPENSE -> uiState.categories.filter { it.type == filters.type }
        TransactionType.TRANSFER -> emptyList()
        else -> uiState.categories
    }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(
            null to R.string.transactions_type_all,
            TransactionType.EXPENSE to R.string.transactions_type_expense,
            TransactionType.INCOME to R.string.transactions_type_income,
            TransactionType.TRANSFER to R.string.transactions_type_transfer
        ).forEach { (type, label) ->
            FilterChip(
                selected = filters.type == type,
                onClick = { onFiltersChanged(filters.copy(type = type, categoryId = null)) },
                label = { Text(stringResource(label)) }
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SimplePicker(
            label = stringResource(R.string.transactions_filter_account),
            selected = uiState.accounts.firstOrNull { it.id == filters.accountId }?.name
                ?: stringResource(R.string.transactions_filter_all),
            options =
            listOf(null to stringResource(R.string.transactions_filter_all)) +
                uiState.accounts.map { it.id to it.name },
            onSelect = { onFiltersChanged(filters.copy(accountId = it)) },
            modifier = Modifier.weight(1f)
        )
        SimplePicker(
            label = stringResource(R.string.transactions_filter_category),
            selected = filterCategories.firstOrNull { it.id == filters.categoryId }?.name
                ?: stringResource(R.string.transactions_filter_all),
            options =
            listOf(null to stringResource(R.string.transactions_filter_all)) +
                filterCategories.map { it.id to it.name },
            onSelect = { onFiltersChanged(filters.copy(categoryId = it)) },
            modifier = Modifier.weight(1f)
        )
    }
    DateRangeFilter(
        dateFrom = filters.dateFrom,
        dateTo = filters.dateTo,
        onDateRangeSelected = { from, to -> onFiltersChanged(filters.copy(dateFrom = from, dateTo = to)) }
    )
    OutlinedTextField(
        value = filters.search,
        onValueChange = onSearchChanged,
        label = { Text(stringResource(R.string.transactions_search)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    TextButton(onClick = { onFiltersChanged(TransactionFilters()) }) {
        Text(stringResource(R.string.transactions_clear_filters))
    }
}

@Composable
@Suppress("CyclomaticComplexMethod")
private fun TransactionRow(transaction: TransactionDto, onClick: () -> Unit) {
    val amount = when (transaction.type) {
        TransactionType.EXPENSE -> stringResource(
            R.string.transactions_amount_expense,
            MoneyFormatter.formatRub(transaction.amount)
        )
        TransactionType.INCOME -> stringResource(
            R.string.transactions_amount_income,
            MoneyFormatter.formatRub(transaction.amount)
        )
        else -> MoneyFormatter.formatRub(transaction.amount)
    }
    Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (transaction.type == TransactionType.TRANSFER) {
                    Icon(
                        imageVector = Icons.Default.SwapHoriz,
                        contentDescription = stringResource(R.string.transactions_type_transfer)
                    )
                } else if (transaction.categoryIcon?.isNotBlank() == true) {
                    Icon(
                        imageVector = transactionCategoryVector(transaction.categoryIcon),
                        contentDescription = transaction.categoryName,
                        tint = transaction.categoryColor?.let(::parseTransactionColor)
                            ?: MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    transaction.description.ifBlank { stringResource(R.string.transactions_no_description) },
                    fontWeight = FontWeight.Medium
                )
            }
            Text(
                amount,
                color = when (transaction.type) {
                    TransactionType.INCOME -> MaterialTheme.colorScheme.primary
                    TransactionType.EXPENSE -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
        }
        val accountText = if (transaction.type == TransactionType.TRANSFER) {
            stringResource(
                R.string.transactions_transfer_accounts,
                transaction.accountName,
                transaction.targetAccountName.orEmpty()
            )
        } else {
            transaction.accountName
        }
        val transactionCategoryName = when {
            transaction.type == TransactionType.EXPENSE && transaction.allocations.orEmpty().size > 1 ->
                stringResource(R.string.transactions_allocation_category_count, transaction.allocations.orEmpty().size)
            else -> transaction.categoryName.orEmpty()
        }
        val details = transactionCategoryName.takeIf(String::isNotBlank)?.let {
            stringResource(R.string.transactions_category_account, it, accountText)
        } ?: accountText
        Text(details, style = MaterialTheme.typography.bodySmall)
        if (transaction.source == "CSV_IMPORT") {
            Text(stringResource(R.string.transactions_csv_badge), style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun transactionCategoryVector(icon: String) = when (icon) {
    "home" -> Icons.Default.Home
    "shopping_cart" -> Icons.Default.ShoppingCart
    "payments" -> Icons.Default.Payments
    "flight" -> Icons.Default.Flight
    else -> Icons.Default.Category
}

private fun parseTransactionColor(value: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(value)) }.getOrDefault(Color.Gray)

@Composable
@Suppress("CyclomaticComplexMethod")
private fun TransactionEditorDialog(
    state: TransactionEditorState,
    accounts: List<AccountDto>,
    categories: List<CategoryDto>,
    error: UiText?,
    isSaving: Boolean,
    isDeleting: Boolean,
    onChanged: (TransactionEditorState) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val categoryChoices = categories.filter { it.type == state.type }
    val amountIsPositive = remember(state.amount) {
        runCatching {
            state.amount.trim().replace(',', '.').toBigDecimal()
                .setScale(2, RoundingMode.HALF_UP) > BigDecimal.ZERO
        }.getOrDefault(false)
    }
    val allocationTotal = remember(state.allocations) {
        state.allocations.fold(BigDecimal.ZERO) { total, allocation ->
            total + runCatching {
                BigDecimal(allocation.amount.trim().replace(',', '.')).setScale(2, RoundingMode.HALF_UP)
            }.getOrDefault(BigDecimal.ZERO)
        }
    }
    val operationAmount = remember(state.amount) {
        runCatching { BigDecimal(state.amount.trim().replace(',', '.')).setScale(2, RoundingMode.HALF_UP) }
            .getOrDefault(BigDecimal.ZERO)
    }
    val remainder = operationAmount - allocationTotal
    val isEditorValid = TransactionValidator.validate(state).isValid
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (state.id ==
                        null
                    ) {
                        R.string.transactions_editor_create
                    } else {
                        R.string.transactions_editor_edit
                    }
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.height(440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TransactionType.values.forEach { type ->
                        FilterChip(
                            selected = state.type == type,
                            onClick = {
                                if (state.type != type) {
                                    onChanged(
                                        state.copy(
                                            type = type,
                                            categoryId = "",
                                            allocations = if (type == TransactionType.EXPENSE) {
                                                listOf(TransactionAllocationEditorState())
                                            } else {
                                                emptyList()
                                            }
                                        )
                                    )
                                }
                            },
                            label = { Text(typeLabel(type)) },
                            modifier = Modifier.testTag("transaction-editor-type-$type")
                        )
                    }
                }
                OutlinedTextField(
                    value = state.amount,
                    onValueChange = { onChanged(state.copy(amount = it)) },
                    label = { Text(stringResource(R.string.transactions_amount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = state.amount.isNotBlank() && !amountIsPositive,
                    singleLine = true,
                    modifier = Modifier.testTag("transaction-editor-amount")
                )
                if (state.amount.isNotBlank() && !amountIsPositive) {
                    Text(
                        stringResource(R.string.transactions_error_amount_positive),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                SimplePicker(
                    label = stringResource(R.string.transactions_account),
                    selected = accounts.firstOrNull { it.id == state.accountId }?.name.orEmpty(),
                    options = accounts.map { it.id to it.name },
                    onSelect = { onChanged(state.copy(accountId = it.orEmpty())) },
                    buttonTestTag = "transaction-editor-account"
                )
                if (state.type == TransactionType.TRANSFER) {
                    SimplePicker(
                        label = stringResource(R.string.transactions_target_account),
                        selected = accounts.firstOrNull { it.id == state.targetAccountId }?.name.orEmpty(),
                        options = accounts.map { it.id to it.name },
                        onSelect = { onChanged(state.copy(targetAccountId = it.orEmpty())) }
                    )
                } else if (state.type == TransactionType.INCOME) {
                    SimplePicker(
                        label = stringResource(R.string.transactions_category),
                        selected = categoryChoices.firstOrNull { it.id == state.categoryId }?.name.orEmpty(),
                        options = categoryChoices.map { it.id to it.name },
                        onSelect = { onChanged(state.copy(categoryId = it.orEmpty())) },
                        buttonTestTag = "transaction-editor-category"
                    )
                } else {
                    Text(
                        stringResource(R.string.transactions_allocation_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    state.allocations.forEachIndexed { index, allocation ->
                        val otherCategoryIds = state.allocations.mapIndexedNotNull { rowIndex, row ->
                            row.categoryId.takeIf { rowIndex != index && it.isNotBlank() }
                        }.toSet()
                        val options = categoryChoices.filter { it.id !in otherCategoryIds }
                        SimplePicker(
                            label = stringResource(R.string.transactions_category),
                            selected = options.firstOrNull { it.id == allocation.categoryId }?.name.orEmpty(),
                            options = options.map { it.id to it.name },
                            onSelect = { selectedId ->
                                onChanged(
                                    state.copy(
                                        allocations = state.allocations.mapIndexed { rowIndex, row ->
                                            if (rowIndex == index) row.copy(categoryId = selectedId.orEmpty()) else row
                                        }
                                    )
                                )
                            },
                            buttonTestTag = "transaction-editor-allocation-category-$index"
                        )
                        OutlinedTextField(
                            value = allocation.amount,
                            onValueChange = { value ->
                                onChanged(
                                    state.copy(
                                        allocations = state.allocations.mapIndexed { rowIndex, row ->
                                            if (rowIndex == index) row.copy(amount = value) else row
                                        }
                                    )
                                )
                            },
                            label = { Text(stringResource(R.string.transactions_allocation_amount)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.testTag("transaction-editor-allocation-amount-$index")
                        )
                        if (state.allocations.size > 1) {
                            TextButton(
                                onClick = {
                                    onChanged(
                                        state.copy(
                                            allocations = state.allocations.filterIndexed { rowIndex, _ ->
                                                rowIndex !=
                                                    index
                                            }
                                        )
                                    )
                                }
                            ) {
                                Text(stringResource(R.string.transactions_allocation_remove))
                            }
                        }
                    }
                    TextButton(
                        onClick = {
                            onChanged(
                                state.copy(
                                    allocations =
                                    state.allocations + TransactionAllocationEditorState()
                                )
                            )
                        },
                        modifier = Modifier.testTag("transaction-editor-add-allocation")
                    ) {
                        Text(stringResource(R.string.transactions_allocation_add))
                    }
                    Text(
                        stringResource(R.string.transactions_allocation_sum, MoneyFormatter.formatRub(allocationTotal)),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        stringResource(R.string.transactions_allocation_remainder, MoneyFormatter.formatRub(remainder)),
                        color = if (remainder ==
                            BigDecimal.ZERO
                        ) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                SingleDatePicker(
                    value = state.occurredOn,
                    onDateSelected = { onChanged(state.copy(occurredOn = it)) }
                )
                OutlinedTextField(
                    value = state.description,
                    onValueChange = { onChanged(state.copy(description = it)) },
                    label = { Text(stringResource(R.string.transactions_description)) },
                    singleLine = true
                )
                error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                enabled = !isSaving && isEditorValid,
                modifier = Modifier.testTag("transaction-editor-save")
            ) {
                Text(stringResource(R.string.transactions_save))
            }
        },
        dismissButton = {
            Row {
                if (state.id != null) {
                    TextButton(onClick = onDelete, enabled = !isDeleting) {
                        Text(stringResource(R.string.transactions_delete))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.transactions_cancel)) }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeFilter(dateFrom: String, dateTo: String, onDateRangeSelected: (String, String) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }
    val start = runCatching { LocalDate.parse(dateFrom) }.getOrNull()
    val end = runCatching { LocalDate.parse(dateTo) }.getOrNull()
    OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
        Text(
            when {
                start != null && end != null -> stringResource(
                    R.string.transactions_date_range_value,
                    formatDate(start),
                    formatDate(end)
                )
                start != null -> stringResource(R.string.transactions_date_from_value, formatDate(start))
                end != null -> stringResource(R.string.transactions_date_to_value, formatDate(end))
                else -> stringResource(R.string.transactions_date_range)
            }
        )
    }
    if (showPicker) {
        val pickerState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = start?.toEpochMillis(),
            initialSelectedEndDateMillis = end?.toEpochMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    onDateRangeSelected(
                        pickerState.selectedStartDateMillis?.toLocalDate()?.toString().orEmpty(),
                        pickerState.selectedEndDateMillis?.toLocalDate()?.toString().orEmpty()
                    )
                    showPicker = false
                }) { Text(stringResource(R.string.transactions_date_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.transactions_cancel)) }
            }
        ) { DateRangePicker(state = pickerState, modifier = Modifier.height(500.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SingleDatePicker(value: String, onDateSelected: (String) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }
    val date = runCatching { LocalDate.parse(value) }.getOrDefault(LocalDate.now())
    OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(
                R.string.transactions_picker_value,
                stringResource(R.string.transactions_date),
                formatDate(date)
            )
        )
    }
    if (showPicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = date.toEpochMillis())
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { onDateSelected(it.toLocalDate().toString()) }
                    showPicker = false
                }) { Text(stringResource(R.string.transactions_date_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.transactions_cancel)) }
            }
        ) { DatePicker(state = pickerState) }
    }
}

@Composable
private fun SimplePicker(
    label: String,
    selected: String,
    options: List<Pair<String?, String>>,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    buttonTestTag: String? = null
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().then(buttonTestTag?.let { Modifier.testTag(it) } ?: Modifier)
        ) {
            Text(
                stringResource(
                    R.string.transactions_picker_value,
                    label,
                    selected.ifBlank {
                        stringResource(R.string.transactions_select_option)
                    }
                )
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (id, title) ->
                DropdownMenuItem(text = { Text(title) }, onClick = {
                    onSelect(id)
                    expanded = false
                })
            }
        }
    }
}

@Composable
private fun typeLabel(type: String): String = when (type) {
    TransactionType.INCOME -> stringResource(R.string.transactions_type_income)
    TransactionType.EXPENSE -> stringResource(R.string.transactions_type_expense)
    else -> stringResource(R.string.transactions_type_transfer)
}

@Composable
private fun dateTitle(value: String): String {
    val date = runCatching { LocalDate.parse(value) }.getOrNull() ?: return value
    return when (date) {
        LocalDate.now() -> stringResource(R.string.transactions_today)
        LocalDate.now().minusDays(1) -> stringResource(R.string.transactions_yesterday)
        else -> formatDate(date)
    }
}

private fun formatDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru", "RU")))
private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Suppress("SpreadOperator")
private fun UiText.resolve(context: Context): String = when (this) {
    is UiText.Resource -> context.getString(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}

@Composable
@Suppress("SpreadOperator")
private fun UiText.resolve(): String = when (this) {
    is UiText.Resource -> stringResource(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}
