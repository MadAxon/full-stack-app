package com.finapp.feature.accounts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.finapp.R
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.ui.MoneyFormatter
import com.finapp.core.ui.UiText
import java.math.BigDecimal
import org.koin.androidx.compose.koinViewModel

@Suppress("SpreadOperator")
private fun UiText.asString(context: android.content.Context): String = when (this) {
    is UiText.Resource -> context.getString(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}

@Composable
@Suppress("SpreadOperator")
private fun UiText.asString(): String = when (this) {
    is UiText.Resource -> stringResource(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}

@Composable
fun AccountsRoute(
    onOpenTransactions: (String?) -> Unit,
    onOpenSettings: () -> Unit,
    onCreateTransaction: ((String?) -> Unit)? = null,
    onImportCsv: () -> Unit = {},
    viewModel: AccountsViewModel = koinViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is AccountsEffect.ShowSnackbar -> {
                        snackbarHostState.showSnackbar(effect.message.asString(context))
                    }
                }
            }
        }
    }

    AccountsScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onRefresh = viewModel::onRefresh,
        onOpenTransactions = onOpenTransactions,
        onCreateTransaction = onCreateTransaction,
        onImportCsv = onImportCsv,
        onOpenSettings = onOpenSettings,
        onCreateAccount = viewModel::onCreateAccountClick,
        onEditAccount = viewModel::onEditAccountClick,
        onRequestDelete = viewModel::onRequestDelete,
        onCancelEditor = viewModel::onCancelAccountEditor,
        onCancelDelete = viewModel::onCancelDelete,
        onSaveAccount = viewModel::onSaveAccount,
        onConfirmDelete = { account -> viewModel.onDeleteAccount(account.id) }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    uiState: AccountsUiState,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onOpenTransactions: (String?) -> Unit,
    onCreateTransaction: ((String?) -> Unit)?,
    onImportCsv: () -> Unit,
    onOpenSettings: () -> Unit,
    onCreateAccount: () -> Unit,
    onEditAccount: (AccountDto) -> Unit,
    onRequestDelete: (AccountDto) -> Unit,
    onCancelEditor: () -> Unit,
    onCancelDelete: () -> Unit,
    onSaveAccount: (String?, String, AccountType, String) -> Unit,
    onConfirmDelete: (AccountDto) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.account_screen_title))
                        uiState.displayName?.takeIf(String::isNotBlank)?.let { displayName ->
                            Text(displayName, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onCreateAccount) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.account_add))
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = stringResource(R.string.account_server_settings)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            when (val content = uiState.content) {
                AccountsContentState.Loading -> CircularProgressIndicator(modifier = Modifier.padding(24.dp))
                AccountsContentState.Empty -> EmptyAccounts(onCreateAccount = onCreateAccount)
                is AccountsContentState.Error -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(content.message.asString(), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRefresh) {
                            Text(stringResource(R.string.account_retry))
                        }
                        if (content.isNetworkError) {
                            OutlinedButton(onClick = onOpenSettings) {
                                Text(stringResource(R.string.account_server_settings))
                            }
                        }
                    }
                }
                is AccountsContentState.Ready -> {
                    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.account_total_balance),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                MoneyFormatter.formatRub(content.totalBalance),
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { (onCreateTransaction ?: onOpenTransactions)(null) },
                                    modifier = Modifier.padding(top = 8.dp)
                                ) {
                                    Text(stringResource(R.string.account_new_transaction))
                                }
                                OutlinedButton(onClick = onImportCsv, modifier = Modifier.padding(top = 8.dp)) {
                                    Text(stringResource(R.string.csv_import_shortcut))
                                }
                            }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(content.accounts, key = { it.id }) { account ->
                            AccountCard(
                                account = account,
                                onClick = { onOpenTransactions(account.id) },
                                onEdit = { onEditAccount(account) },
                                onDelete = { onRequestDelete(account) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (uiState.isCreateDialogVisible || uiState.editingAccount != null) {
        AccountEditorDialog(
            account = uiState.editingAccount,
            isSubmitting = uiState.isSubmitting,
            onDismiss = onCancelEditor,
            onSave = onSaveAccount
        )
    }
    uiState.accountPendingDelete?.let { account ->
        AlertDialog(
            onDismissRequest = onCancelDelete,
            title = { Text(stringResource(R.string.account_delete_title)) },
            text = { Text(stringResource(R.string.account_delete_confirmation, account.name)) },
            confirmButton = {
                TextButton(onClick = { onConfirmDelete(account) }, enabled = !uiState.isSubmitting) {
                    Text(stringResource(R.string.account_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelDelete) {
                    Text(stringResource(R.string.account_cancel))
                }
            }
        )
    }
}

@Composable
private fun EmptyAccounts(onCreateAccount: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(R.string.account_empty), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onCreateAccount, modifier = Modifier.padding(top = 16.dp)) {
            Text(stringResource(R.string.account_create_first))
        }
    }
}

@Composable
private fun AccountCard(account: AccountDto, onClick: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val accountIcon = when (AccountType.fromCode(account.type)) {
                AccountType.CARD -> Icons.Default.CreditCard
                AccountType.CASH -> Icons.Default.Payments
                AccountType.SAVINGS -> Icons.Default.Savings
                AccountType.CREDIT -> Icons.Default.AccountBalance
            }
            Icon(accountIcon, contentDescription = null, modifier = Modifier.padding(end = 12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.titleMedium)
                Text(accountTypeLabel(AccountType.fromCode(account.type)), style = MaterialTheme.typography.bodySmall)
                Text(MoneyFormatter.formatRub(account.balance), style = MaterialTheme.typography.bodyLarge)
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.account_edit))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.account_delete))
            }
        }
    }
}

@Composable
private fun AccountEditorDialog(
    account: AccountDto?,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSave: (String?, String, AccountType, String) -> Unit
) {
    var name by rememberSaveable(account?.id) { mutableStateOf(account?.name.orEmpty()) }
    var type by rememberSaveable(account?.id) {
        mutableStateOf(AccountType.fromCode(account?.type ?: AccountType.CARD.code))
    }
    var initialBalance by rememberSaveable(account?.id) { mutableStateOf("0.00") }
    var typeMenuExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (account == null) R.string.account_create_title else R.string.account_edit_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.account_name)) },
                    singleLine = true,
                    enabled = !isSubmitting
                )
                Column {
                    OutlinedButton(onClick = { typeMenuExpanded = true }, enabled = !isSubmitting) {
                        Text(stringResource(R.string.account_type_label, accountTypeLabel(type)))
                    }
                    DropdownMenu(
                        expanded = typeMenuExpanded,
                        onDismissRequest = { typeMenuExpanded = false }
                    ) {
                        AccountType.entries.forEach { choice ->
                            DropdownMenuItem(
                                text = { Text(accountTypeLabel(choice)) },
                                onClick = {
                                    type = choice
                                    typeMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                if (account == null) {
                    OutlinedTextField(
                        value = initialBalance,
                        onValueChange = { initialBalance = it },
                        label = { Text(stringResource(R.string.account_initial_balance)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        enabled = !isSubmitting
                    )
                    Text(
                        stringResource(R.string.account_initial_balance_hint),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(account?.id, name, type, initialBalance) },
                enabled = !isSubmitting
            ) {
                Text(stringResource(R.string.account_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) {
                Text(stringResource(R.string.account_cancel))
            }
        }
    )
}

@Composable
private fun accountTypeLabel(type: AccountType): String = when (type) {
    AccountType.CARD -> stringResource(R.string.account_type_card)
    AccountType.CASH -> stringResource(R.string.account_type_cash)
    AccountType.SAVINGS -> stringResource(R.string.account_type_savings)
    AccountType.CREDIT -> stringResource(R.string.account_type_credit)
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
private fun AccountsScreenPreview() {
    AccountsScreen(
        uiState = AccountsUiState(
            displayName = "Пользователь",
            content = AccountsContentState.Ready(
                totalBalance = BigDecimal("12500.50"),
                accounts = listOf(AccountDto("sample", "Основная карта", "CARD", BigDecimal("12500.50")))
            )
        ),
        snackbarHostState = SnackbarHostState(),
        onRefresh = {},
        onOpenTransactions = {},
        onCreateTransaction = null,
        onImportCsv = {},
        onOpenSettings = {},
        onCreateAccount = {},
        onEditAccount = {},
        onRequestDelete = {},
        onCancelEditor = {},
        onCancelDelete = {},
        onSaveAccount = { _, _, _, _ -> },
        onConfirmDelete = {}
    )
}
