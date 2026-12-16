package com.finapp.feature.budgets

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.finapp.R
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import java.math.BigDecimal
import java.time.YearMonth
import java.util.UUID

// --- 0. Shared UiText Wrapper (App Strings in strings.xml vs Backend Strings) ---

sealed interface UiText {
    data class Resource(
        @StringRes val resId: Int,
        val args: List<Any> = emptyList(),
    ) : UiText

    // Used strictly for dynamic text returned from the backend (e.g., ErrorResponse.message, category names)
    data class Dynamic(val value: String) : UiText

    fun asString(context: Context): String = when (this) {
        is Resource -> context.getString(resId, *args.toTypedArray())
        is Dynamic -> value
    }

    @Composable
    fun asString(): String = when (this) {
        is Resource -> stringResource(resId, *args.toTypedArray())
        is Dynamic -> value
    }
}

// --- 1. Contract: UiState & One-Off Effects ---

enum class BudgetStatus { OK, WARNING, EXCEEDED }

data class BudgetItemUi(
    val categoryId: UUID,
    val categoryName: String,
    val monthlyLimit: BigDecimal,
    val spent: BigDecimal,
    val remaining: BigDecimal,
    val percentUsed: Float,
    val status: BudgetStatus,
)

sealed interface BudgetsContentState {
    data object Loading : BudgetsContentState
    data object Empty : BudgetsContentState
    data class Error(
        val message: UiText,
        val isNetworkError: Boolean,
    ) : BudgetsContentState

    data class Ready(
        val totalLimit: BigDecimal,
        val totalSpent: BigDecimal,
        val items: List<BudgetItemUi>,
    ) : BudgetsContentState
}

data class BudgetsUiState(
    val selectedMonth: YearMonth = YearMonth.now(),
    val isRefreshing: Boolean = false,
    val content: BudgetsContentState = BudgetsContentState.Loading,
)

sealed interface BudgetsEffect {
    data class ShowSnackbar(val message: UiText) : BudgetsEffect
    data object NavigateToSettings : BudgetsEffect
}

// --- 2. ViewModel (Public Action Methods + Reactive Preferences Reload) ---

data class AppPreferences(
    val serverUrl: String,
    val activeProfileId: UUID?,
)

interface AppPreferencesRepository {
    val preferencesFlow: Flow<AppPreferences>
}

sealed interface ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>
    data class Error(
        val code: String?,
        val backendMessage: String?,
        val isNetworkError: Boolean,
    ) : ApiResult<Nothing>
}

private fun ApiResult.Error.toUiText(): UiText = when {
    !backendMessage.isNullOrBlank() -> UiText.Dynamic(backendMessage)
    isNetworkError -> UiText.Resource(R.string.error_network_unreachable)
    else -> UiText.Resource(R.string.error_unexpected)
}

data class MonthlyBudgetsResult(
    val totalLimit: BigDecimal,
    val totalSpent: BigDecimal,
    val items: List<BudgetItemUi>,
)

interface BudgetRepository {
    suspend fun getBudgets(month: YearMonth): ApiResult<MonthlyBudgetsResult>
    suspend fun updateCategoryLimit(categoryId: UUID, limit: BigDecimal?): ApiResult<Unit>
}

@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsViewModel(
    private val budgetRepository: BudgetRepository,
    preferencesRepository: AppPreferencesRepository,
) : ViewModel() {

    private val selectedMonth = MutableStateFlow(YearMonth.now())
    private val reloadTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val _uiState = MutableStateFlow(BudgetsUiState())
    val uiState: StateFlow<BudgetsUiState> = _uiState.asStateFlow()

    private val _effects = Channel<BudgetsEffect>(Channel.BUFFERED)
    val effects: Flow<BudgetsEffect> = _effects.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(
                preferencesRepository.preferencesFlow.distinctUntilChanged(),
                selectedMonth,
                reloadTrigger.onStart { emit(Unit) },
            ) { prefs, month, _ -> prefs to month }
                .flatMapLatest { (prefs, month) ->
                    flow {
                        if (prefs.activeProfileId == null) {
                            emit(BudgetsUiState(selectedMonth = month, content = BudgetsContentState.Empty))
                            return@flow
                        }
                        val keepReady = _uiState.value.content is BudgetsContentState.Ready
                        _uiState.update {
                            it.copy(
                                selectedMonth = month,
                                isRefreshing = keepReady,
                                content = if (keepReady) it.content else BudgetsContentState.Loading,
                            )
                        }
                        when (val result = budgetRepository.getBudgets(month)) {
                            is ApiResult.Success -> {
                                val nextContent = if (result.data.items.isEmpty()) {
                                    BudgetsContentState.Empty
                                } else {
                                    BudgetsContentState.Ready(
                                        totalLimit = result.data.totalLimit,
                                        totalSpent = result.data.totalSpent,
                                        items = result.data.items,
                                    )
                                }
                                emit(BudgetsUiState(selectedMonth = month, isRefreshing = false, content = nextContent))
                            }

                            is ApiResult.Error -> {
                                emit(
                                    BudgetsUiState(
                                        selectedMonth = month,
                                        isRefreshing = false,
                                        content = BudgetsContentState.Error(
                                            message = result.toUiText(),
                                            isNetworkError = result.isNetworkError,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }
                .collect { state -> _uiState.value = state }
        }
    }

    fun onRefresh() {
        reloadTrigger.tryEmit(Unit)
    }

    fun onSelectMonth(month: YearMonth) {
        selectedMonth.value = month
    }

    fun onUpdateLimit(categoryId: UUID, newLimit: BigDecimal?) {
        viewModelScope.launch {
            when (val result = budgetRepository.updateCategoryLimit(categoryId, newLimit)) {
                is ApiResult.Success -> {
                    _effects.send(BudgetsEffect.ShowSnackbar(UiText.Resource(R.string.budgets_limit_updated)))
                    reloadTrigger.tryEmit(Unit)
                }

                is ApiResult.Error -> {
                    _effects.send(BudgetsEffect.ShowSnackbar(result.toUiText()))
                }
            }
        }
    }

    fun onOpenSettingsClick() {
        viewModelScope.launch {
            _effects.send(BudgetsEffect.NavigateToSettings)
        }
    }
}

// --- 3. Koin Wiring ---

val budgetsFeatureModule = module {
    viewModelOf(::BudgetsViewModel)
}

// --- 4. Compose Route (Stateful) vs Screen (Stateless) ---

@Composable
fun BudgetsRoute(
    snackbarHostState: SnackbarHostState,
    onNavigateToSettings: () -> Unit,
    viewModel: BudgetsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is BudgetsEffect.ShowSnackbar -> {
                        snackbarHostState.showSnackbar(effect.message.asString(context))
                    }
                    BudgetsEffect.NavigateToSettings -> onNavigateToSettings()
                }
            }
        }
    }

    BudgetsScreen(
        uiState = uiState,
        onRefresh = viewModel::onRefresh,
        onPreviousMonth = { viewModel.onSelectMonth(uiState.selectedMonth.minusMonths(1)) },
        onNextMonth = { viewModel.onSelectMonth(uiState.selectedMonth.plusMonths(1)) },
        onOpenSettings = viewModel::onOpenSettingsClick,
    )
}

@Composable
fun BudgetsScreen(
    uiState: BudgetsUiState,
    onRefresh: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OutlinedButton(onClick = onPreviousMonth) {
                Text(stringResource(R.string.budgets_previous_month))
            }
            Text(uiState.selectedMonth.toString(), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onNextMonth) {
                Text(stringResource(R.string.budgets_next_month))
            }
        }

        when (val content = uiState.content) {
            BudgetsContentState.Loading -> CircularProgressIndicator(modifier = Modifier.padding(top = 24.dp))
            BudgetsContentState.Empty -> Text(
                text = stringResource(R.string.budgets_empty),
                modifier = Modifier.padding(top = 24.dp),
            )

            is BudgetsContentState.Error -> Column(modifier = Modifier.padding(top = 24.dp)) {
                Text(text = content.message.asString(), color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRefresh) {
                        Text(stringResource(R.string.action_retry))
                    }
                    if (content.isNetworkError) {
                        OutlinedButton(onClick = onOpenSettings) {
                            Text(stringResource(R.string.action_server_settings))
                        }
                    }
                }
            }

            is BudgetsContentState.Ready -> Column(
                modifier = Modifier.padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content.items.forEach { item ->
                    val progressColor = when (item.status) {
                        BudgetStatus.OK -> Color(0xFF2E7D32)
                        BudgetStatus.WARNING -> Color(0xFFED6C02)
                        BudgetStatus.EXCEEDED -> Color(0xFFD32F2F)
                    }
                    Column {
                        Text(
                            stringResource(
                                R.string.budgets_item_progress,
                                item.categoryName,
                                item.spent.toPlainString(),
                                item.monthlyLimit.toPlainString(),
                            ),
                        )
                        LinearProgressIndicator(
                            progress = { (item.percentUsed / 100f).coerceIn(0f, 1f) },
                            color = progressColor,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
