@file:Suppress("SpreadOperator")

package com.finapp.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.finapp.R
import com.finapp.core.ui.UiText
import com.finapp.ui.theme.FinAppTheme
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsRoute(onNavigateBack: () -> Unit, viewModel: SettingsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is SettingsEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message.resolve(context))
                }
            }
        }
    }
    SettingsScreen(
        uiState = state,
        snackbarHostState = snackbarHostState,
        onServerUrlChanged = viewModel::onServerUrlChanged,
        onSelectPreset = viewModel::onSelectPreset,
        onSaveServerUrl = viewModel::onSaveServerUrl,
        onCheckConnection = viewModel::onCheckConnection,
        onLogout = viewModel::onLogout,
        onNavigateBack = onNavigateBack
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    snackbarHostState: SnackbarHostState,
    onServerUrlChanged: (String) -> Unit,
    onSelectPreset: (String) -> Unit,
    onSaveServerUrl: () -> Unit,
    onCheckConnection: () -> Unit,
    onLogout: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_title)) }) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(uiState.displayName, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.settings_username, uiState.username))
            Text(stringResource(R.string.settings_server_section), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = uiState.serverUrl,
                onValueChange = onServerUrlChanged,
                label = { Text(stringResource(R.string.settings_server_url)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = false,
                    onClick = { onSelectPreset(EMULATOR_URL) },
                    label = { Text(stringResource(R.string.settings_emulator_preset)) }
                )
                FilterChip(
                    selected = false,
                    onClick = { onSelectPreset(LOCALHOST_URL) },
                    label = { Text(stringResource(R.string.settings_localhost_preset)) }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSaveServerUrl) { Text(stringResource(R.string.settings_save_url)) }
                Button(onClick = onCheckConnection, enabled = !uiState.isChecking) {
                    Text(stringResource(R.string.settings_check_connection))
                }
            }
            if (uiState.isChecking) CircularProgressIndicator()
            uiState.error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
            uiState.healthMessage?.let {
                Text(
                    it.resolve(),
                    color = if (uiState.healthFailed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }
            TextButton(onClick = onLogout) { Text(stringResource(R.string.main_logout)) }
            TextButton(onClick = onNavigateBack) { Text(stringResource(R.string.settings_back)) }
        }
    }
}

@Composable
private fun UiText.resolve(): String = when (this) {
    is UiText.Resource -> stringResource(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}

private fun UiText.resolve(context: android.content.Context): String = when (this) {
    is UiText.Resource -> context.getString(resourceId, *arguments.toTypedArray())
    is UiText.Dynamic -> value
}

private const val EMULATOR_URL = "http://10.0.2.2:8080"
private const val LOCALHOST_URL = "http://127.0.0.1:8080"

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    FinAppTheme {
        SettingsScreen(
            uiState = SettingsUiState(
                serverUrl = EMULATOR_URL,
                username = "demo",
                displayName = stringResource(R.string.auth_login_title)
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onServerUrlChanged = {},
            onSelectPreset = {},
            onSaveServerUrl = {},
            onCheckConnection = {},
            onLogout = {},
            onNavigateBack = {}
        )
    }
}
