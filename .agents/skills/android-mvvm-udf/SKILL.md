---
name: android-mvvm-udf
description: >-
  Guides implementation and refactoring of Android features using MVVM and
  Unidirectional Data Flow (UDF) with Jetpack Compose, StateFlow, Channel effects,
  Koin, and reactive DataStore preferences. Use when creating or updating Android
  screens, ViewModels, UI states, Koin modules, or ViewModel unit tests in android/.
---

# Android MVVM / Unidirectional Data Flow (UDF)

Follow this pattern for every feature under `android/app/src/main/java/com/finapp/feature/`.

## Architecture Contract

1. **UiState (`StateFlow`)**:
   - Represent explicit screen states: `Loading`, `Content`/`Ready`, `Empty`, and `Error(message: String, isNetworkError: Boolean)`.
   - For screens with persistent header controls or filters (e.g., `selectedMonth`, transaction filters, `isRefreshing`), wrap a `sealed interface ContentState` inside a top-level `data class XxxUiState` so controls remain visible during reloads.
   - Use `BigDecimal` for all monetary values; never store `Double` or `Float` in `UiState`.
2. **User Actions (Public ViewModel Methods)**:
   - Expose clear, intent-revealing public methods on the `ViewModel` (`onRefresh()`, `onSelectMonth(month)`, `onSaveLimit(...)`, `onRetryClick()`).
   - Do **not** wrap actions in a `sealed interface Action` + `onAction(action)` dispatcher.
3. **One-Off Side Effects (`Channel`)**:
   - Model transient events (snackbars, navigation, closing a modal sheet) as a `sealed interface XxxEffect`.
   - Expose them via `private val _effects = Channel<XxxEffect>(Channel.BUFFERED)` and `val effects = _effects.receiveAsFlow()`.
   - Never store one-off navigation or toast/snackbar flags inside `UiState`.
4. **Reactive Auth & Server URL Reloading**:
   - Because `authToken` and `serverUrl` can change at any time in `AppPreferencesRepository` (login, logout, server URL edit), observe `appPreferencesRepository.preferencesFlow` (distinct on `authToken` and `serverUrl`) combined with a `reloadTrigger` (`MutableSharedFlow<Unit>(extraBufferCapacity = 1)`) using `flatMapLatest` / `collectLatest` in `ViewModel`.
   - Logging in, logging out, or changing the server URL automatically triggers a clean reload (or resets to `Empty` when `authToken` is null) without manual event buses.
5. **Compose `Route` vs Stateless `Screen`**:
   - **`XxxRoute`**: Stateful entry point wired into Navigation Compose. Injects `viewModel: XxxViewModel = koinViewModel()`, collects `uiState` with `collectAsStateWithLifecycle()`, collects `viewModel.effects` inside `LaunchedEffect(viewModel)` using `repeatOnLifecycle(Lifecycle.State.STARTED)`, and passes method references (`viewModel::onRefresh`, etc.) down.
   - **`XxxScreen`**: Pure stateless `@Composable` taking `uiState: XxxUiState` and lambda callbacks. Never pass `ViewModel`, `NavController`, or Koin into `XxxScreen`.
6. **Online-First Network Error UX**:
   - Map repository `ApiResult.Error` so network/connection failures set `isNetworkError = true`.
   - In `Error` UI states, render a Russian message and two actions (retry and server settings) loaded from string resources.
7. **String Resources (`strings.xml` & `UiText`)**:
   - Declare all user-facing strings in `res/values/strings.xml` — never hardcode user-visible strings in Kotlin files (ViewModels, state models, or Composables).
   - Exceptions are limited strictly to non-user-facing strings (log tags, route/test tags, IDs) and dynamic strings returned by the backend.
   - In `ViewModel` / `UiState` / `Effect`, wrap user-facing messages in `UiText` (`UiText.Resource(@StringRes resId, args)` for app strings vs `UiText.Dynamic(value)` for backend-provided messages), and resolve them in Compose via `stringResource(...)` / `UiText.asString()`.

## Implementation Steps

1. **Define State & Effects** in `feature/<name>/<Name>Contract.kt`:
   - `XxxUiState` (and `ContentState` if the screen keeps persistent filters/period).
   - `XxxEffect` sealed interface using `UiText` for snackbar/message text.
2. **Implement ViewModel** in `feature/<name>/<Name>ViewModel.kt`:
   - Inject domain/network repositories and `AppPreferencesRepository` via constructor (no `SavedStateHandle` hacks unless navigation args require it).
   - Keep `stateIn` / `update` logic deterministic; guard monetary inputs with `BigDecimal`.
3. **Wire Koin** in `core/di/AppModules.kt`:
   - Register `viewModelOf(::XxxViewModel)`.
4. **Build `Route` + `Screen`** in `feature/<name>/<Name>Screen.kt`:
   - Declare all user-visible Russian UI copy in `res/values/strings.xml` and reference it with `stringResource(...)` or `UiText.asString()`.
   - Add a `@Preview` composable passing sample `XxxUiState` instances to `XxxScreen`.
5. **Write Unit Tests** in `app/src/test/java/com/finapp/feature/<name>/<Name>ViewModelTest.kt`:
   - Use `kotlinx-coroutines-test` (`runTest`) with fake repositories (no Hilt/MockK required).
   - Verify `Loading -> Ready / Empty / Error`, reactive reload on `authToken` change, and emitted `XxxEffect` items.

See full reference implementations in:
- [FeatureTemplate.kt](./examples/FeatureTemplate.kt)
- [FeatureViewModelTest.kt](./examples/FeatureViewModelTest.kt)
