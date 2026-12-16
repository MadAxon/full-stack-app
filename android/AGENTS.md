# android/AGENTS.md — Правила для Android-приложения

Дополняет корневой `../AGENTS.md` для директории `android/`. Доменные инварианты из `../AGENTS.md` здесь не повторяются.

---

## 1. Зафиксированный стек

- **Kotlin `2.1.x`**, `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`.
- **UI**: Jetpack Compose + Material 3 + Navigation Compose + Compose Canvas (для диаграмм).
- **DI**: **Koin** (`koin-android`, `koin-androidx-compose`). **Запрещены** Hilt / Dagger.
- **Сеть**: **Ktor Client** (`ktor-client-okhttp`, `kotlinx-serialization-json`). **Запрещены** Retrofit / Moshi / Gson.
- **Хранение**: **DataStore Preferences** только для `serverUrl`, `authToken` и базовых данных текущего пользователя (`currentUsername`, `currentDisplayName`) — **online-first**, Room запрещён.

---

## 2. Правила реализации

1. **Пакеты и MVVM/UDF**: `com.finapp.{core, feature}` (`auth`, `accounts`, `transactions`, `csvimport`, `budgets`, `report`, `settings`). При создании или изменении экранов, `ViewModel`, `UiState`/`Effect` и unit-тестов используй skill **`android-mvvm-udf`**.
2. **Сеть и локальный HTTP**:
   - Не хардкодь адрес сервера в Ktor: читай `serverUrl` (по умолчанию `http://10.0.2.2:8080`) и `authToken` реактивно из `AppPreferencesRepository`, подставляя `Authorization: Bearer <authToken>` во все запросы, кроме `/api/v1/auth/login`, `/api/v1/auth/register` и `/actuator/health`.
   - При получении `401 Unauthorized` очищай `authToken` в DataStore и перенаправляй пользователя на экран входа (`AuthScreen`).
   - Обязателен `res/xml/network_security_config.xml` с `cleartextTrafficPermitted="true"`.
   - Суммы в DTO сериализуются через `BigDecimalSerializer`; ошибки 4xx/5xx маппятся в `ApiResult.Error` с `ErrorResponse.message`.
3. **Строковые ресурсы (`strings.xml`)**: все отображаемые пользователю строки (кроме лог-тегов, технических ID/route и динамических сообщений с бэкенда) объявляются строго в `res/values/strings.xml` и подключаются через `stringResource(...)` или `UiText`. Хардкод UI-строк в Kotlin-файлах запрещён.
4. **Импорт CSV**: выбор файла через SAF (`ActivityResultContracts.OpenDocument`) и прямая отправка `multipart/form-data` на `POST /api/v1/imports/csv` без экрана предпросмотра строк.

---

## 3. Quality Gate

Обязательная проверка из директории `android/` после любых изменений (идентична job `android` в `../.github/workflows/ci.yml`):
```powershell
.\gradlew.bat ktlintCheck lintDebug detekt compileDebugKotlin testDebugUnitTest
```
