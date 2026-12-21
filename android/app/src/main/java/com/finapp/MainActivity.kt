package com.finapp

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.finapp.core.network.ApiResult
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.feature.accounts.AccountsRoute
import com.finapp.feature.auth.AuthRepository
import com.finapp.feature.auth.AuthRoute
import com.finapp.feature.budgets.BudgetsRoute
import com.finapp.feature.csvimport.CsvImportRoute
import com.finapp.feature.transactions.TransactionsRoute
import com.finapp.ui.theme.FinAppTheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.compose.koinInject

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
        AppNavigation(preferencesRepository, currentPreferences)
    }
}

@Composable
private fun AppNavigation(preferencesRepository: AppPreferencesRepository, preferences: AppPreferences) {
    var isSettingsVisible by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    key(preferences.authToken != null) {
        AuthAwareNavHost(
            preferences = preferences,
            onOpenSettings = { isSettingsVisible = true }
        )
    }
    if (isSettingsVisible && preferences.authToken != null) {
        ServerSettingsDialog(
            preferences = preferences,
            preferencesRepository = preferencesRepository,
            onDismiss = { isSettingsVisible = false },
            onLogout = {
                isSettingsVisible = false
                coroutineScope.launch { preferencesRepository.clearSession() }
            }
        )
    }
}

@Composable
private fun AuthAwareNavHost(preferences: AppPreferences, onOpenSettings: () -> Unit) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val startDestination = if (preferences.authToken == null) AUTH_ROUTE else MAIN_ROUTE
    val showMainNavigation = preferences.authToken != null && currentRoute != AUTH_ROUTE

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
                    onOpenTransactions = { accountId ->
                        navController.navigate(transactionRoute(accountId))
                    },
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
                    }
                )
            ) { entry ->
                TransactionsRoute(
                    initialAccountId = entry.arguments?.getString(ACCOUNT_ID_ARGUMENT),
                    openCreateOnLaunch = entry.arguments?.getBoolean(CREATE_ARGUMENT) == true,
                    onNavigateToSettings = onOpenSettings,
                    onNavigateToAccounts = { navController.popBackStack(MAIN_ROUTE, false) },
                    onNavigateToCsvImport = { navController.navigate(CSV_IMPORT_ROUTE) }
                )
            }
        }
    }
}

@Composable
private fun ServerSettingsDialog(
    preferences: AppPreferences,
    preferencesRepository: AppPreferencesRepository,
    onDismiss: () -> Unit,
    onLogout: () -> Unit
) {
    val authRepository: AuthRepository = koinInject()
    val coroutineScope = rememberCoroutineScope()
    var serverUrl by remember(preferences.serverUrl) { mutableStateOf(preferences.serverUrl) }
    var isChecking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.auth_server_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(preferences.currentDisplayName.orEmpty())
                Text(preferences.currentUsername?.let { "@$it" }.orEmpty())
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = {
                        serverUrl = it
                        statusMessage = null
                    },
                    label = { Text(stringResource(R.string.auth_server_url)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true
                )
                TextButton(
                    onClick = {
                        coroutineScope.launch {
                            isChecking = true
                            preferencesRepository.updateServerUrl(serverUrl)
                            statusMessage = when (val result = authRepository.checkHealth()) {
                                is ApiResult.Success -> result.value.status
                                is ApiResult.Error -> result.message
                            }
                            isChecking = false
                        }
                    },
                    enabled = !isChecking
                ) {
                    Text(stringResource(R.string.auth_check_connection))
                }
                if (isChecking) CircularProgressIndicator()
                statusMessage?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    coroutineScope.launch {
                        preferencesRepository.updateServerUrl(serverUrl)
                        onDismiss()
                    }
                }
            ) { Text(stringResource(R.string.account_save)) }
        },
        dismissButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onLogout) { Text(stringResource(R.string.main_logout)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.account_cancel)) }
            }
        }
    )
}

private fun transactionRoute(accountId: String?, openCreate: Boolean = false): String = buildString {
    append(TRANSACTIONS_ROUTE)
    append("?accountId=")
    append(accountId.orEmpty())
    append("&create=")
    append(openCreate)
}

private const val AUTH_ROUTE = "auth"
private const val MAIN_ROUTE = "main"
private const val TRANSACTIONS_ROUTE = "transactions"
private const val CSV_IMPORT_ROUTE = "csv-import"
private const val BUDGETS_ROUTE = "budgets"
private const val TRANSACTIONS_DEFAULT_ROUTE = "transactions?accountId=&create=false"
private const val TRANSACTIONS_PATTERN = "transactions?accountId={accountId}&create={create}"
private const val ACCOUNT_ID_ARGUMENT = "accountId"
private const val CREATE_ARGUMENT = "create"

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
