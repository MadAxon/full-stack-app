package com.finapp.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.finapp.R
import com.finapp.core.ui.UiText
import org.koin.androidx.compose.koinViewModel

@Composable
fun AuthRoute(viewModel: AuthViewModel = koinViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    AuthScreen(
        uiState = uiState,
        onUsernameChanged = viewModel::onUsernameChanged,
        onPasswordChanged = viewModel::onPasswordChanged,
        onDisplayNameChanged = viewModel::onDisplayNameChanged,
        onServerUrlChanged = viewModel::onServerUrlChanged,
        onToggleRegistrationMode = viewModel::onToggleRegistrationMode,
        onFillDemoCredentials = viewModel::onFillDemoCredentials,
        onSubmit = viewModel::onSubmit,
        onCheckConnection = viewModel::onCheckConnection
    )
}

@Composable
fun AuthScreen(
    uiState: AuthUiState,
    onUsernameChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onDisplayNameChanged: (String) -> Unit,
    onServerUrlChanged: (String) -> Unit,
    onToggleRegistrationMode: () -> Unit,
    onFillDemoCredentials: () -> Unit,
    onSubmit: () -> Unit,
    onCheckConnection: () -> Unit
) {
    var isPasswordVisible by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(
                if (uiState.isRegistrationMode) R.string.auth_register_title else R.string.auth_login_title
            ),
            style = MaterialTheme.typography.headlineMedium
        )
        OutlinedTextField(
            value = uiState.username,
            onValueChange = onUsernameChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.auth_username)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
        )
        OutlinedTextField(
            value = uiState.password,
            onValueChange = onPasswordChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.auth_password)) },
            singleLine = true,
            visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                    Text(
                        stringResource(
                            if (isPasswordVisible) R.string.auth_hide_password else R.string.auth_show_password
                        )
                    )
                }
            }
        )
        if (uiState.isRegistrationMode) {
            OutlinedTextField(
                value = uiState.displayName,
                onValueChange = onDisplayNameChanged,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.auth_display_name)) },
                singleLine = true
            )
        }
        uiState.error?.let {
            AuthFeedback(it, isError = true, onRetry = onSubmit, retryEnabled = !uiState.isSubmitting)
        }
        uiState.healthMessage?.let {
            AuthFeedback(
                it,
                isError = false,
                onRetry = onCheckConnection,
                retryEnabled = !uiState.isCheckingConnection
            )
        }
        Button(
            onClick = onSubmit,
            modifier = Modifier.fillMaxWidth(),
            enabled = !uiState.isSubmitting
        ) {
            if (uiState.isSubmitting) {
                CircularProgressIndicator()
            } else {
                Text(
                    stringResource(
                        if (uiState.isRegistrationMode) R.string.auth_register_action else R.string.auth_login_action
                    )
                )
            }
        }
        OutlinedButton(onClick = onToggleRegistrationMode, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(
                    if (uiState.isRegistrationMode) R.string.auth_switch_to_login else R.string.auth_switch_to_register
                )
            )
        }
        TextButton(onClick = onFillDemoCredentials) {
            Text(stringResource(R.string.auth_fill_demo))
        }
        Spacer(Modifier.height(8.dp))
        Text(text = stringResource(R.string.auth_server_settings), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = uiState.serverUrl,
            onValueChange = onServerUrlChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.auth_server_url)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
        )
        OutlinedButton(
            onClick = onCheckConnection,
            modifier = Modifier.fillMaxWidth(),
            enabled = !uiState.isCheckingConnection
        ) {
            if (uiState.isCheckingConnection) {
                CircularProgressIndicator()
            } else {
                Text(stringResource(R.string.auth_check_connection))
            }
        }
    }
}

@Composable
private fun AuthFeedback(message: UiText, isError: Boolean, onRetry: () -> Unit, retryEnabled: Boolean) {
    Text(
        text = message.asString(),
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    )
    if (message.isAuthNetworkError()) {
        TextButton(onClick = onRetry, enabled = retryEnabled) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

private fun UiText.isAuthNetworkError(): Boolean = this is UiText.Resource && resourceId == R.string.auth_network_error

@Composable
private fun UiText.asString(): String = when (this) {
    is UiText.Dynamic -> value
    is UiText.Resource -> if (arguments.isEmpty()) {
        stringResource(resourceId)
    } else {
        stringResource(resourceId, arguments.first().toString())
    }
}

@Composable
@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
private fun AuthScreenPreview() {
    AuthScreen(
        uiState = AuthUiState(),
        onUsernameChanged = {},
        onPasswordChanged = {},
        onDisplayNameChanged = {},
        onServerUrlChanged = {},
        onToggleRegistrationMode = {},
        onFillDemoCredentials = {},
        onSubmit = {},
        onCheckConnection = {}
    )
}
