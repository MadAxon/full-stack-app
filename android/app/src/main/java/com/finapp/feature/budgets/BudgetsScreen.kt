@file:Suppress("MagicNumber")

package com.finapp.feature.budgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.finapp.R
import com.finapp.core.network.dto.CategoryDto
import com.finapp.core.network.dto.CategoryRuleDto
import com.finapp.core.ui.MoneyFormatter
import com.finapp.core.ui.UiText
import com.finapp.ui.theme.FinAppTheme
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.koin.androidx.compose.koinViewModel

@Composable
fun BudgetsRoute(onNavigateToSettings: () -> Unit, viewModel: BudgetsViewModel = koinViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is BudgetsEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message.asString(context))
                    BudgetsEffect.NavigateToSettings -> onNavigateToSettings()
                }
            }
        }
    }

    BudgetsScreen(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onRefresh = viewModel::onRefresh,
        onPreviousMonth = { viewModel.onSelectMonth(uiState.selectedMonth.minusMonths(1)) },
        onNextMonth = { viewModel.onSelectMonth(uiState.selectedMonth.plusMonths(1)) },
        onSelectTab = viewModel::onSelectTab,
        onOpenSettings = viewModel::onOpenSettingsClick,
        onEditBudget = viewModel::onEditBudget,
        onSaveBudget = viewModel::onSaveBudget,
        onDismissBudgetEditor = viewModel::onDismissBudgetEditor,
        onCreateCategory = viewModel::onCreateCategoryClick,
        onEditCategory = viewModel::onEditCategoryClick,
        onSaveCategory = viewModel::onSaveCategory,
        onDismissCategoryEditor = viewModel::onDismissCategoryEditor,
        onRequestDeleteCategory = viewModel::onRequestDeleteCategory,
        onConfirmDeleteCategory = viewModel::onConfirmDeleteCategory,
        onCancelDeleteCategory = viewModel::onCancelDeleteCategory,
        onCreateRule = viewModel::onCreateRuleClick,
        onEditRule = viewModel::onEditRuleClick,
        onSaveRule = viewModel::onSaveRule,
        onDismissRule = viewModel::onDismissRuleEditor,
        onDeleteRule = viewModel::onDeleteRule
    )
}

@Suppress("CyclomaticComplexMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetsScreen(
    uiState: BudgetsUiState,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectTab: (BudgetsTab) -> Unit,
    onOpenSettings: () -> Unit,
    onEditBudget: (String) -> Unit,
    onSaveBudget: (String, String) -> Unit,
    onDismissBudgetEditor: () -> Unit,
    onCreateCategory: (String) -> Unit,
    onEditCategory: (CategoryDto) -> Unit,
    onSaveCategory: (String, String, String, String, String) -> Unit,
    onDismissCategoryEditor: () -> Unit,
    onRequestDeleteCategory: (CategoryDto) -> Unit,
    onConfirmDeleteCategory: (String?) -> Unit,
    onCancelDeleteCategory: () -> Unit,
    onCreateRule: () -> Unit,
    onEditRule: (CategoryRuleDto) -> Unit,
    onSaveRule: (String, String, String, String) -> Unit,
    onDismissRule: () -> Unit,
    onDeleteRule: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ready = uiState.content as? BudgetsContentState.Ready
    val context = LocalContext.current
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.budgets_title)) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.budgets_settings_short))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onPreviousMonth) { Text(stringResource(R.string.budgets_previous_month)) }
                Text(
                    uiState.selectedMonth
                        .format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru", "RU")))
                        .replaceFirstChar { it.titlecase(Locale("ru", "RU")) },
                    style = MaterialTheme.typography.titleMedium
                )
                TextButton(onClick = onNextMonth) { Text(stringResource(R.string.budgets_next_month)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BudgetsTab.entries.forEach { tab ->
                    FilterChip(
                        selected = uiState.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        label = { Text(stringResource(tab.titleRes())) }
                    )
                }
            }
            when (val content = uiState.content) {
                BudgetsContentState.Loading -> CircularProgressIndicator()
                BudgetsContentState.EmptySession -> Text(stringResource(R.string.budgets_empty_session))
                is BudgetsContentState.Error -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(content.message.asString(context), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRefresh) { Text(stringResource(R.string.action_retry)) }
                        if (content.isNetworkError) {
                            OutlinedButton(onClick = onOpenSettings) {
                                Text(stringResource(R.string.action_server_settings))
                            }
                        }
                    }
                }
                is BudgetsContentState.Ready -> when (uiState.selectedTab) {
                    BudgetsTab.BUDGETS -> BudgetsList(
                        state = uiState,
                        onEditBudget = onEditBudget
                    )
                    BudgetsTab.CATEGORIES -> CategoriesList(
                        categories = content.categories,
                        onCreateCategory = onCreateCategory,
                        onEditCategory = onEditCategory,
                        onDeleteCategory = onRequestDeleteCategory
                    )
                    BudgetsTab.RULES -> RulesList(
                        rules = content.rules,
                        onCreateRule = onCreateRule,
                        onEditRule = onEditRule,
                        onDeleteRule = onDeleteRule
                    )
                }
            }
        }
    }

    uiState.editingCategory?.takeIf { !uiState.isCategoryEditorVisible }?.let { category ->
        BudgetLimitDialog(
            category = category,
            onSave = { onSaveBudget(category.id, it) },
            onDismiss = onDismissBudgetEditor
        )
    }
    if (uiState.isCategoryEditorVisible) {
        CategoryEditorDialog(
            category = uiState.editingCategory,
            defaultType = uiState.newCategoryType,
            onSave = onSaveCategory,
            onDismiss = onDismissCategoryEditor
        )
    }
    uiState.pendingDeleteCategory?.let { category ->
        val alternatives = ready?.categories.orEmpty().filter { it.type == category.type && it.id != category.id }
        DeleteCategoryDialog(
            category = category,
            alternatives = alternatives,
            requiresReassignment = uiState.deleteRequiresReassignment,
            onConfirm = onConfirmDeleteCategory,
            onDismiss = onCancelDeleteCategory
        )
    }
    if (uiState.isRuleEditorVisible) {
        RuleEditorDialog(
            rule = uiState.editingRule,
            categories = ready?.categories.orEmpty(),
            onSave = onSaveRule,
            onDismiss = onDismissRule
        )
    }
}

@Suppress("MagicNumber")
@Composable
private fun BudgetsList(state: BudgetsUiState, onEditBudget: (String) -> Unit) {
    val ready = state.content as? BudgetsContentState.Ready ?: return
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val progress = if (ready.totalLimit > BigDecimal.ZERO) {
                ready.totalSpent.divide(ready.totalLimit, 4, RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
            } else {
                0f
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.budgets_summary), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.budgets_summary_amount,
                            MoneyFormatter.formatRub(ready.totalSpent),
                            MoneyFormatter.formatRub(ready.totalLimit)
                        )
                    )
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        if (ready.budgetItems.isEmpty()) {
            item { Text(stringResource(R.string.budgets_empty), modifier = Modifier.padding(vertical = 16.dp)) }
        }
        items(ready.budgetItems, key = { it.categoryId }) { item ->
            val color = when (item.status) {
                BudgetStatus.OK -> Color(0xFF2E7D32)
                BudgetStatus.WARNING -> Color(0xFFED6C02)
                BudgetStatus.EXCEEDED -> Color(0xFFD32F2F)
            }
            Card(onClick = { onEditBudget(item.categoryId) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(item.categoryName, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(item.status.titleRes()), color = color)
                    }
                    Text(
                        stringResource(
                            R.string.budgets_item_progress,
                            MoneyFormatter.formatRub(item.spent),
                            MoneyFormatter.formatRub(item.monthlyLimit)
                        )
                    )
                    LinearProgressIndicator(
                        progress = {
                            item.percentUsed.divide(BigDecimal("100"), 4, RoundingMode.HALF_UP)
                                .toFloat().coerceIn(0f, 1f)
                        },
                        color = color,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(
                            R.string.budgets_remaining,
                            MoneyFormatter.formatRub(item.remaining),
                            item.percentUsed.stripTrailingZeros().toPlainString()
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoriesList(
    categories: List<CategoryDto>,
    onCreateCategory: (String) -> Unit,
    onEditCategory: (CategoryDto) -> Unit,
    onDeleteCategory: (CategoryDto) -> Unit
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onCreateCategory(CATEGORY_EXPENSE) }) {
                    Text(stringResource(R.string.budgets_add_expense_category))
                }
                OutlinedButton(onClick = { onCreateCategory(CATEGORY_INCOME) }) {
                    Text(stringResource(R.string.budgets_add_income_category))
                }
            }
        }
        items(categories, key = { it.id }) { category ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(category.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.budgets_category_metadata,
                            stringResource(
                                if (category.type ==
                                    CATEGORY_EXPENSE
                                ) {
                                    R.string.budgets_expense_type
                                } else {
                                    R.string.budgets_income_type
                                }
                            ),
                            category.color,
                            category.icon,
                            if (category.isSystem) stringResource(R.string.budgets_system_category) else ""
                        )
                    )
                    category.monthlyLimit?.let {
                        Text(stringResource(R.string.budgets_category_limit, MoneyFormatter.formatRub(it)))
                    }
                    Row {
                        TextButton(onClick = { onEditCategory(category) }) {
                            Text(stringResource(R.string.budgets_edit_category))
                        }
                        if (!category.isSystem) {
                            TextButton(onClick = { onDeleteCategory(category) }) {
                                Text(
                                    stringResource(R.string.budgets_delete_category),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RulesList(
    rules: List<CategoryRuleDto>,
    onCreateRule: () -> Unit,
    onEditRule: (CategoryRuleDto) -> Unit,
    onDeleteRule: (String) -> Unit
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(R.string.budgets_rule_priority_hint), style = MaterialTheme.typography.bodySmall)
            Button(onClick = onCreateRule) { Text(stringResource(R.string.budgets_add_rule)) }
        }
        if (rules.isEmpty()) item { Text(stringResource(R.string.budgets_rules_empty)) }
        items(rules, key = { it.id }) { rule ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(rule.keyword, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.budgets_rule_details,
                            stringResource(
                                if (rule.direction ==
                                    CATEGORY_EXPENSE
                                ) {
                                    R.string.budgets_expense_type
                                } else {
                                    R.string.budgets_income_type
                                }
                            ),
                            rule.categoryName,
                            rule.priority
                        )
                    )
                    Row {
                        TextButton(onClick = {
                            onEditRule(rule)
                        }) { Text(stringResource(R.string.budgets_edit_category)) }
                        TextButton(onClick = { onDeleteRule(rule.id) }) {
                            Text(
                                stringResource(R.string.budgets_delete_category),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetLimitDialog(category: CategoryDto, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var limit by remember(category.id) { mutableStateOf(category.monthlyLimit?.toPlainString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.budgets_edit_limit_title, category.name)) },
        text = {
            OutlinedTextField(
                value = limit,
                onValueChange = { limit = it },
                label = { Text(stringResource(R.string.budgets_limit_label)) },
                supportingText = { Text(stringResource(R.string.budgets_limit_reset_hint)) },
                singleLine = true
            )
        },
        confirmButton = { TextButton(onClick = { onSave(limit) }) { Text(stringResource(R.string.account_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.account_cancel)) } }
    )
}

@Composable
private fun CategoryEditorDialog(
    category: CategoryDto?,
    defaultType: String,
    onSave: (String, String, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(category?.id) { mutableStateOf(category?.name.orEmpty()) }
    var color by remember(category?.id) { mutableStateOf(category?.color ?: "#607D8B") }
    var icon by remember(category?.id) { mutableStateOf(category?.icon ?: "category") }
    var limit by remember(category?.id) { mutableStateOf(category?.monthlyLimit?.toPlainString().orEmpty()) }
    val type = category?.type ?: defaultType
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (category ==
                        null
                    ) {
                        R.string.budgets_category_create_title
                    } else {
                        R.string.budgets_category_edit_title
                    }
                )
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.budgets_category_name)) },
                    enabled = category?.isSystem != true,
                    singleLine = true
                )
                OutlinedTextField(value = color, onValueChange = {
                    color = it
                }, label = { Text(stringResource(R.string.budgets_category_color)) }, singleLine = true)
                OutlinedTextField(value = icon, onValueChange = {
                    icon = it
                }, label = { Text(stringResource(R.string.budgets_category_icon)) }, singleLine = true)
                if (type == CATEGORY_EXPENSE) {
                    OutlinedTextField(value = limit, onValueChange = {
                        limit = it
                    }, label = { Text(stringResource(R.string.budgets_limit_label)) }, singleLine = true)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, type, color, icon, limit) }) {
                Text(stringResource(R.string.account_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.account_cancel)) } }
    )
}

@Composable
private fun DeleteCategoryDialog(
    category: CategoryDto,
    alternatives: List<CategoryDto>,
    requiresReassignment: Boolean,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedId by remember(category.id) { mutableStateOf(alternatives.firstOrNull()?.id.orEmpty()) }
    var expanded by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.budgets_delete_category_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.budgets_delete_category_confirmation, category.name))
                if (requiresReassignment) {
                    Text(stringResource(R.string.budgets_reassign_required))
                    OutlinedButton(onClick = { expanded = true }, enabled = alternatives.isNotEmpty()) {
                        Text(
                            alternatives.firstOrNull { it.id == selectedId }?.name
                                ?: stringResource(R.string.transactions_select_option)
                        )
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        alternatives.forEach { item ->
                            DropdownMenuItem(text = { Text(item.name) }, onClick = {
                                selectedId = item.id
                                expanded =
                                    false
                            })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(if (requiresReassignment) selectedId.takeIf(String::isNotBlank) else null) },
                enabled = !requiresReassignment || selectedId.isNotBlank()
            ) { Text(stringResource(R.string.budgets_delete_category)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.account_cancel)) } }
    )
}

@Composable
private fun RuleEditorDialog(
    rule: CategoryRuleDto?,
    categories: List<CategoryDto>,
    onSave: (String, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var keyword by remember(rule?.id) { mutableStateOf(rule?.keyword.orEmpty()) }
    var direction by remember(rule?.id) { mutableStateOf(rule?.direction ?: CATEGORY_EXPENSE) }
    var categoryId by remember(rule?.id) { mutableStateOf(rule?.categoryId.orEmpty()) }
    var priority by remember(rule?.id) { mutableStateOf(rule?.priority?.toString() ?: "100") }
    var expanded by remember { mutableStateOf(false) }
    val eligibleCategories = categories.filter { it.type == direction }
    if (eligibleCategories.none { it.id == categoryId }) categoryId = eligibleCategories.firstOrNull()?.id.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (rule ==
                        null
                    ) {
                        R.string.budgets_rule_create_title
                    } else {
                        R.string.budgets_rule_edit_title
                    }
                )
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = keyword, onValueChange = {
                    keyword = it
                }, label = { Text(stringResource(R.string.budgets_rule_keyword)) }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = direction == CATEGORY_EXPENSE, onClick = {
                        direction = CATEGORY_EXPENSE
                    }, label = { Text(stringResource(R.string.budgets_expense_type)) })
                    FilterChip(selected = direction == CATEGORY_INCOME, onClick = {
                        direction = CATEGORY_INCOME
                    }, label = { Text(stringResource(R.string.budgets_income_type)) })
                }
                OutlinedButton(onClick = { expanded = true }, enabled = eligibleCategories.isNotEmpty()) {
                    Text(
                        eligibleCategories.firstOrNull { it.id == categoryId }?.name
                            ?: stringResource(R.string.transactions_select_option)
                    )
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    eligibleCategories.forEach { category ->
                        DropdownMenuItem(text = { Text(category.name) }, onClick = {
                            categoryId = category.id
                            expanded =
                                false
                        })
                    }
                }
                OutlinedTextField(value = priority, onValueChange = {
                    priority = it
                }, label = { Text(stringResource(R.string.budgets_rule_priority)) }, singleLine = true)
                Text(stringResource(R.string.budgets_rule_priority_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(keyword, direction, categoryId, priority)
            }) { Text(stringResource(R.string.account_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.account_cancel)) } }
    )
}

private fun BudgetsTab.titleRes(): Int = when (this) {
    BudgetsTab.BUDGETS -> R.string.budgets_tab_budgets
    BudgetsTab.CATEGORIES -> R.string.budgets_tab_categories
    BudgetsTab.RULES -> R.string.budgets_tab_rules
}

private fun BudgetStatus.titleRes(): Int = when (this) {
    BudgetStatus.OK -> R.string.budgets_status_ok
    BudgetStatus.WARNING -> R.string.budgets_status_warning
    BudgetStatus.EXCEEDED -> R.string.budgets_status_exceeded
}

@Preview(showBackground = true)
@Composable
private fun BudgetsScreenPreview() {
    FinAppTheme {
        BudgetsScreen(
            uiState = BudgetsUiState(
                selectedMonth = YearMonth.of(2026, 12),
                content = BudgetsContentState.Ready(
                    totalLimit = BigDecimal("96000.00"),
                    totalSpent = BigDecimal("64200.00"),
                    budgetItems = listOf(
                        BudgetItemUi(
                            categoryId = "food",
                            categoryName = "Продукты",
                            color = "#4CAF50",
                            icon = "shopping_cart",
                            monthlyLimit = BigDecimal("25000.00"),
                            spent = BigDecimal("21500.00"),
                            remaining = BigDecimal("3500.00"),
                            percentUsed = BigDecimal("86.0"),
                            status = BudgetStatus.WARNING
                        )
                    ),
                    categories = emptyList(),
                    rules = emptyList()
                )
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onRefresh = {},
            onPreviousMonth = {},
            onNextMonth = {},
            onSelectTab = {},
            onOpenSettings = {},
            onEditBudget = {},
            onSaveBudget = { _, _ -> },
            onDismissBudgetEditor = {},
            onCreateCategory = {},
            onEditCategory = {},
            onSaveCategory = { _, _, _, _, _ -> },
            onDismissCategoryEditor = {},
            onRequestDeleteCategory = {},
            onConfirmDeleteCategory = {},
            onCancelDeleteCategory = {},
            onCreateRule = {},
            onEditRule = {},
            onSaveRule = { _, _, _, _ -> },
            onDismissRule = {},
            onDeleteRule = {}
        )
    }
}

@Suppress("SpreadOperator")
private fun UiText.asString(context: android.content.Context): String = when (this) {
    is UiText.Resource -> context.getString(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}
