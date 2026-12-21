package com.finapp

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.feature.accounts.AccountsRoute
import com.finapp.feature.auth.AuthRoute
import com.finapp.feature.budgets.BudgetsRoute
import com.finapp.feature.csvimport.CsvImportRoute
import com.finapp.feature.report.MonthlyReportRoute
import com.finapp.feature.settings.SettingsRoute
import com.finapp.feature.transactions.TransactionsRoute
import com.finapp.ui.theme.FinAppTheme
import kotlinx.coroutines.flow.map
import org.koin.android.ext.android.inject

@Composable
fun FinAppContent(preferencesRepository: AppPreferencesRepository) {
    val preferencesFlow = remember(preferencesRepository) {
        preferencesRepository.preferencesFlow.map<AppPreferences, AppPreferences?> { it }
    }
    val preferencesState = preferencesFlow.collectAsStateWithLifecycle(initialValue = null)
    val currentPreferences = preferencesState.value
    if (currentPreferences == null) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
            }
        }
    } else {
        AppNavigation(currentPreferences)
    }
}

@Composable
private fun AppNavigation(preferences: AppPreferences) {
    key(preferences.authToken != null) {
        AuthAwareNavHost(preferences = preferences)
    }
}

@Composable
private fun AuthAwareNavHost(preferences: AppPreferences) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val startDestination = if (preferences.authToken == null) AUTH_ROUTE else MAIN_ROUTE
    val showMainNavigation = preferences.authToken != null && currentRoute !in HIDDEN_NAV_ROUTES
    val onOpenSettings = { navController.navigate(SETTINGS_ROUTE) { launchSingleTop = true } }

    Scaffold(
        bottomBar = {
            if (showMainNavigation) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentRoute == MAIN_ROUTE,
                        onClick = { navController.navigate(MAIN_ROUTE) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.AccountBalance, contentDescription = null) },
                        label = { Text(stringResource(R.string.account_screen_title)) }
                    )
                    NavigationBarItem(
                        selected = currentRoute?.startsWith(TRANSACTIONS_ROUTE) == true,
                        onClick = { navController.navigate(TRANSACTIONS_DEFAULT_ROUTE) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.ReceiptLong, contentDescription = null) },
                        label = { Text(stringResource(R.string.transactions_screen_title)) }
                    )
                    NavigationBarItem(
                        selected = currentRoute == BUDGETS_ROUTE,
                        onClick = { navController.navigate(BUDGETS_ROUTE) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.Savings, contentDescription = null) },
                        label = { Text(stringResource(R.string.budgets_title)) }
                    )
                    NavigationBarItem(
                        selected = currentRoute == REPORT_ROUTE,
                        onClick = { navController.navigate(REPORT_ROUTE) { launchSingleTop = true } },
                        icon = { Icon(Icons.Default.Assessment, contentDescription = null) },
                        label = { Text(stringResource(R.string.report_title)) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(padding)
        ) {
            composable(AUTH_ROUTE) { AuthRoute() }
            composable(MAIN_ROUTE) {
                AccountsRoute(
                    onOpenTransactions = { accountId -> navController.navigate(transactionRoute(accountId)) },
                    onOpenSettings = onOpenSettings,
                    onCreateTransaction = { accountId ->
                        navController.navigate(transactionRoute(accountId, openCreate = true))
                    },
                    onImportCsv = { navController.navigate(CSV_IMPORT_ROUTE) }
                )
            }
            composable(BUDGETS_ROUTE) {
                BudgetsRoute(onNavigateToSettings = onOpenSettings)
            }
            composable(REPORT_ROUTE) {
                MonthlyReportRoute(
                    onNavigateToSettings = onOpenSettings,
                    onOpenTransactions = { categoryId, month ->
                        navController.navigate(transactionRoute(categoryId = categoryId, month = month.toString()))
                    }
                )
            }
            composable(SETTINGS_ROUTE) {
                SettingsRoute(onNavigateBack = { navController.popBackStack() })
            }
            composable(CSV_IMPORT_ROUTE) {
                CsvImportRoute(
                    onOpenAccounts = { navController.popBackStack(MAIN_ROUTE, false) },
                    onOpenTransactions = { accountId -> navController.navigate(transactionRoute(accountId)) },
                    onOpenSettings = onOpenSettings
                )
            }
            composable(
                route = TRANSACTIONS_PATTERN,
                arguments = listOf(
                    navArgument(ACCOUNT_ID_ARGUMENT) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(CREATE_ARGUMENT) {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                    navArgument(CATEGORY_ID_ARGUMENT) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(MONTH_ARGUMENT) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                TransactionsRoute(
                    initialAccountId = entry.arguments?.getString(ACCOUNT_ID_ARGUMENT),
                    initialCategoryId = entry.arguments?.getString(CATEGORY_ID_ARGUMENT),
                    initialMonth = entry.arguments?.getString(MONTH_ARGUMENT),
                    openCreateOnLaunch = entry.arguments?.getBoolean(CREATE_ARGUMENT) == true,
                    onNavigateToSettings = onOpenSettings,
                    onNavigateToAccounts = { navController.popBackStack(MAIN_ROUTE, false) },
                    onNavigateToCsvImport = { navController.navigate(CSV_IMPORT_ROUTE) }
                )
            }
        }
    }
}

private fun transactionRoute(
    accountId: String? = null,
    openCreate: Boolean = false,
    categoryId: String? = null,
    month: String? = null
): String = buildString {
    append(TRANSACTIONS_ROUTE)
    append("?accountId=")
    append(accountId.orEmpty())
    append("&create=")
    append(openCreate)
    append("&categoryId=")
    append(categoryId.orEmpty())
    append("&month=")
    append(month.orEmpty())
}

private const val AUTH_ROUTE = "auth"
private const val MAIN_ROUTE = "main"
private const val TRANSACTIONS_ROUTE = "transactions"
private const val CSV_IMPORT_ROUTE = "csv-import"
private const val BUDGETS_ROUTE = "budgets"
private const val REPORT_ROUTE = "report"
private const val SETTINGS_ROUTE = "settings"
private const val TRANSACTIONS_DEFAULT_ROUTE = "transactions?accountId=&create=false&categoryId=&month="
private const val TRANSACTIONS_PATTERN =
    "transactions?accountId={accountId}&create={create}&categoryId={categoryId}&month={month}"
private const val ACCOUNT_ID_ARGUMENT = "accountId"
private const val CREATE_ARGUMENT = "create"
private const val CATEGORY_ID_ARGUMENT = "categoryId"
private const val MONTH_ARGUMENT = "month"
private val HIDDEN_NAV_ROUTES = setOf(AUTH_ROUTE, SETTINGS_ROUTE, CSV_IMPORT_ROUTE)

class MainActivity : ComponentActivity() {
    private val preferencesRepository: AppPreferencesRepository by inject()

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FinAppTheme {
                FinAppContent(preferencesRepository)
            }
        }
    }
}
