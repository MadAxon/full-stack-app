package com.finapp

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.finapp.core.preferences.AppPreferences
import com.finapp.core.preferences.AppPreferencesRepository
import com.finapp.feature.auth.AuthRoute
import com.finapp.ui.theme.FinAppTheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
        AppNavigation(preferencesRepository, currentPreferences)
    }
}

@Composable
private fun AppNavigation(preferencesRepository: AppPreferencesRepository, preferences: AppPreferences) {
    key(preferences.authToken != null) {
        AuthAwareNavHost(preferencesRepository, preferences)
    }
}

@Composable
private fun AuthAwareNavHost(preferencesRepository: AppPreferencesRepository, preferences: AppPreferences) {
    val navController = rememberNavController()
    val coroutineScope = rememberCoroutineScope()
    val startDestination = if (preferences.authToken == null) AUTH_ROUTE else MAIN_ROUTE

    NavHost(navController = navController, startDestination = startDestination) {
        composable(AUTH_ROUTE) { AuthRoute() }
        composable(MAIN_ROUTE) {
            MainStagePlaceholder(
                displayName = preferences.currentDisplayName.orEmpty(),
                onLogout = { coroutineScope.launch { preferencesRepository.clearSession() } }
            )
        }
    }
}

@Composable
private fun MainStagePlaceholder(displayName: String, onLogout: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = stringResource(R.string.main_stage_title))
        if (displayName.isNotBlank()) Text(text = displayName)
        Button(onClick = onLogout) { Text(text = stringResource(R.string.main_logout)) }
    }
}

private const val AUTH_ROUTE = "auth"
private const val MAIN_ROUTE = "main"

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
