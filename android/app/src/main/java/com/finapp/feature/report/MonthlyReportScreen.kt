@file:Suppress("MagicNumber", "SpreadOperator")

package com.finapp.feature.report

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.finapp.R
import com.finapp.core.network.dto.AccountDto
import com.finapp.core.network.dto.CategoryBreakdownDto
import com.finapp.core.ui.MoneyFormatter
import com.finapp.core.ui.UiText
import com.finapp.ui.theme.FinAppTheme
import java.math.BigDecimal
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.koin.androidx.compose.koinViewModel

@Composable
fun MonthlyReportRoute(
    onNavigateToSettings: () -> Unit,
    onOpenTransactions: (String, YearMonth) -> Unit,
    viewModel: MonthlyReportViewModel = koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is MonthlyReportEffect.NavigateToTransactions ->
                        onOpenTransactions(effect.categoryId, effect.month)
                }
            }
        }
    }
    MonthlyReportScreen(
        uiState = state,
        onPreviousMonth = { viewModel.onSelectMonth(state.selectedMonth.minusMonths(1)) },
        onNextMonth = { viewModel.onSelectMonth(state.selectedMonth.plusMonths(1)) },
        onSelectAccount = viewModel::onSelectAccount,
        onToggleBreakdown = viewModel::onToggleBreakdown,
        onOpenCategory = viewModel::onOpenCategory,
        onRefresh = viewModel::onRefresh,
        onOpenSettings = onNavigateToSettings
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonthlyReportScreen(
    uiState: MonthlyReportUiState,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectAccount: (String?) -> Unit,
    onToggleBreakdown: (Boolean) -> Unit,
    onOpenCategory: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.report_title)) },
                actions = {
                    IconButton(onClick = onOpenSettings) { Text(stringResource(R.string.report_settings)) }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MonthSelector(uiState.selectedMonth, onPreviousMonth, onNextMonth)
            if (uiState.content !is MonthlyReportContentState.EmptySession) {
                AccountSelector(uiState.accounts, uiState.selectedAccountId, onSelectAccount)
            }
            when (val content = uiState.content) {
                MonthlyReportContentState.Loading -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.report_loading))
                    }
                }
                MonthlyReportContentState.EmptySession -> Text(stringResource(R.string.report_empty_session))
                is MonthlyReportContentState.Error -> {
                    Text(content.message.asString(), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRefresh) { Text(stringResource(R.string.action_retry)) }
                        if (content.isNetworkError) {
                            OutlinedButton(onClick = onOpenSettings) {
                                Text(stringResource(R.string.action_server_settings))
                            }
                        }
                    }
                }
                is MonthlyReportContentState.Ready -> {
                    SummaryCards(content.report)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = uiState.showExpenses,
                            onClick = { onToggleBreakdown(true) },
                            label = { Text(stringResource(R.string.report_expenses)) }
                        )
                        FilterChip(
                            selected = !uiState.showExpenses,
                            onClick = { onToggleBreakdown(false) },
                            label = { Text(stringResource(R.string.report_income)) }
                        )
                    }
                    val breakdown = if (uiState.showExpenses) {
                        content.report.expenseBreakdown
                    } else {
                        content.report.incomeBreakdown
                    }
                    if (breakdown.isEmpty()) {
                        Text(stringResource(R.string.report_empty_breakdown))
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            item {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    DonutChart(breakdown)
                                }
                            }
                            items(breakdown, key = { it.categoryId }) { item ->
                                BreakdownRow(
                                    item = item,
                                    isExpense = uiState.showExpenses,
                                    hasAccountFilter = uiState.selectedAccountId != null,
                                    onClick = onOpenCategory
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
private fun MonthSelector(month: YearMonth, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.material3.TextButton(onClick = onPrevious) {
            Text(stringResource(R.string.report_previous_month))
        }
        Text(
            month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru", "RU")))
                .replaceFirstChar { it.titlecase(Locale("ru", "RU")) },
            style = MaterialTheme.typography.titleMedium
        )
        androidx.compose.material3.TextButton(onClick = onNext) {
            Text(stringResource(R.string.report_next_month))
        }
    }
}

@Composable
private fun AccountSelector(accounts: List<AccountDto>, selectedId: String?, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = accounts.firstOrNull { it.id == selectedId }?.name
        ?: stringResource(R.string.report_all_accounts)
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(selectedLabel) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.report_all_accounts)) },
                onClick = {
                    expanded = false
                    onSelect(null)
                }
            )
            accounts.forEach { account ->
                DropdownMenuItem(
                    text = { Text(account.name) },
                    onClick = {
                        expanded = false
                        onSelect(account.id)
                    }
                )
            }
        }
    }
}

@Composable
private fun SummaryCards(report: com.finapp.core.network.dto.MonthlyReportResponse) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryCard(
                title = stringResource(R.string.report_income),
                value = MoneyFormatter.formatRub(report.totalIncome),
                modifier = Modifier.weight(1f),
                accentColor = Color(0xFF2E7D32)
            )
            SummaryCard(
                title = stringResource(R.string.report_expenses),
                value = MoneyFormatter.formatRub(report.totalExpense),
                modifier = Modifier.weight(1f),
                accentColor = Color(0xFFD32F2F)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryCard(
                stringResource(R.string.report_net_cashflow),
                MoneyFormatter.formatRub(report.netCashflow),
                Modifier.weight(1f)
            )
            SummaryCard(
                stringResource(R.string.report_transfers),
                MoneyFormatter.formatRub(report.transfersTotal),
                Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SummaryCard(title: String, value: String, modifier: Modifier = Modifier, accentColor: Color? = null) {
    Card(modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(
                title,
                color = accentColor ?: MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                value,
                color = accentColor ?: MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
private fun DonutChart(items: List<CategoryBreakdownDto>) {
    val total = items.fold(BigDecimal.ZERO) { sum, item -> sum + item.amount }
    Canvas(Modifier.size(190.dp)) {
        if (total <= BigDecimal.ZERO) return@Canvas
        var startAngle = -90f
        val strokeWidth = size.minDimension * 0.2f
        items.forEach { item ->
            val sweepAngle = item.sharePercent.toFloat() * 3.6f
            drawArc(
                color = parseCategoryColor(item.color),
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
            )
            startAngle += sweepAngle
        }
    }
}

@Composable
private fun BreakdownRow(
    item: CategoryBreakdownDto,
    isExpense: Boolean,
    hasAccountFilter: Boolean,
    onClick: (String) -> Unit
) {
    val share = java.text.NumberFormat.getNumberInstance(Locale("ru", "RU")).format(item.sharePercent)
    Card(Modifier.fillMaxWidth().clickable { onClick(item.categoryId) }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = categoryVector(item.icon),
                contentDescription = item.categoryName,
                tint = parseCategoryColor(item.color)
            )
            Column(Modifier.weight(1f)) {
                Text(item.categoryName, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.report_share, share))
                if (isExpense && item.monthlyLimit != null) {
                    if (hasAccountFilter) {
                        Text(
                            stringResource(
                                R.string.report_budget_all_accounts,
                                MoneyFormatter.formatRub(item.amount),
                                MoneyFormatter.formatRub(item.monthlyLimit)
                            )
                        )
                    } else {
                        Text(
                            stringResource(
                                R.string.report_budget_info,
                                MoneyFormatter.formatRub(item.amount),
                                MoneyFormatter.formatRub(item.monthlyLimit),
                                item.budgetPercentUsed?.let {
                                    java.text.NumberFormat.getNumberInstance(Locale("ru", "RU")).format(it)
                                } ?: stringResource(R.string.report_not_available)
                            )
                        )
                    }
                }
            }
            Text(MoneyFormatter.formatRub(item.amount), style = MaterialTheme.typography.titleSmall)
        }
    }
}

private fun categoryVector(icon: String) = when (icon) {
    "home" -> Icons.Default.Home
    "shopping_cart" -> Icons.Default.ShoppingCart
    "payments" -> Icons.Default.Payments
    "flight" -> Icons.Default.Flight
    else -> Icons.Default.Category
}

private fun parseCategoryColor(value: String): Color = runCatching { Color(android.graphics.Color.parseColor(value)) }
    .getOrDefault(Color.Gray)

@Composable
private fun UiText.asString(): String = when (this) {
    is UiText.Resource -> stringResource(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}

@Preview(showBackground = true)
@Composable
private fun MonthlyReportScreenPreview() {
    FinAppTheme {
        MonthlyReportScreen(
            uiState = MonthlyReportUiState(content = MonthlyReportContentState.EmptySession),
            onPreviousMonth = {},
            onNextMonth = {},
            onSelectAccount = {},
            onToggleBreakdown = {},
            onOpenCategory = {},
            onRefresh = {},
            onOpenSettings = {}
        )
    }
}
