# android/AGENTS.md — Правила для нативного Android-приложения

Эти правила дополняют корневой `../AGENTS.md` и действуют внутри директории `android/`.

---

## 1. Зафиксированный стек (без замен)

- **Kotlin `2.1.x`**, `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`.
- **UI**: Jetpack Compose + Material 3 + Navigation Compose (Compose Canvas или Vico для графиков).
- **DI**: **Koin** (`koin-android`, `koin-androidx-compose`). **Запрещено добавлять Hilt / Dagger**.
- **Сеть**: **Ktor Client** (`ktor-client-okhttp`, `kotlinx-serialization-json`). **Запрещено добавлять Retrofit / Moshi / Gson**.
- **Хранение настроек**: **DataStore Preferences** только для `serverUrl` и `activeProfileId`.
  - Архитектура строго **online-first**: **запрещено добавлять Room** или оффлайн-синхронизацию без обновления `../specs/05-android-app.md`.

---

## 2. Архитектура, сеть и локальный сервер

1. **Структура пакетов**: `com.finapp.{core, feature}` (`accounts`, `transactions`, `csvimport`, `budgets`, `report`, `settings`).
2. **State Management (UDF / MVVM)**:
   - Каждый экран управляется `ViewModel` с `StateFlow<UiState>` (явные состояния `Loading`, `Content`, `Error`, `Empty`).
   - Сетевые вызовы возвращают `ApiResult<T>` с распарсенным `ErrorResponse.message` при ошибках 4xx/5xx.
3. **Динамический URL и `X-Profile-Id`**:
   - Запрещено хардкодить `10.0.2.2` в Ktor-клиенте напрямую без чтения из `AppPreferencesRepository`: значение по умолчанию `http://10.0.2.2:8080`, но при изменении на экране настроек запросы должны сразу использовать новый URL.
   - Каждый запрос (кроме `GET /api/v1/profiles`) автоматически получает заголовок `X-Profile-Id` активного профиля.
   - При смене профиля на экране настроек или в `TopAppBar` данные активных экранов перезагружаются с бэкенда.
4. **Локальный HTTP без TLS**:
   - Обязателен `res/xml/network_security_config.xml` с `cleartextTrafficPermitted="true"` для локальной отладки на эмуляторе и физическом устройстве в LAN.
5. **Деньги**:
   - В DTO и UI используется `BigDecimal` через `BigDecimalSerializer` (decimal-строка `"1250.00"`). Запрещён `Double`/`Float` для сумм и балансов.

---

## 3. UI/UX и требования к экранам

- Все отображаемые пользователю тексты, форматы (`₽`, русские названия месяцев), ошибки и пустые состояния — **на русском языке**.
- **Строковые ресурсы (`strings.xml`)**: все строковые значения, отображаемые пользователю (за исключением тегов, `id`, прочих не отображаемых пользователю строковых данных и динамических строк, возвращаемых с бэкенда), **должны быть объявлены в `res/values/strings.xml`** и использоваться через `stringResource(...)` или `UiText` — **запрещено хардкодить UI-строки в Kotlin-файлах** (включая `ViewModel` и `@Composable`).
- **Импорт CSV**: выбор файла через системный Android SAF (`ActivityResultContracts.OpenDocument`), отправка `multipart/form-data` напрямую на `POST /api/v1/imports/csv` **без шага предпросмотра строк**, отображение карточки статистики результата.
- **Бюджеты**: цветовая индикация прогресс-баров (`< 80%` — `OK`, `80–100%` — `WARNING`, `> 100%` — `EXCEEDED`).
- **Сетевые сбои**: при недоступности локального сервера показывать понятный экран/баннер с кнопками **«Повторить»** и **«Настройки сервера»** (без падений приложения).

---

## 4. Обязательные проверки (Quality Gate)

Перед завершением любой задачи в `android/` обязательно выполнить из директории `android/`:
```powershell
.\gradlew.bat compileDebugKotlin testDebugUnitTest
```
Все unit-тесты (`BigDecimalSerializerTest`, тесты `ViewModel` с фейковыми репозиториями) должны собираться и проходить без пропусков и отключений.
