# 05. Спецификация нативного Android-приложения

## 1. Технологический стек

- **Язык**: Kotlin `2.1.x`
- **SDK**: `minSdk = 26` (Android 8.0, нативный `java.time.*`), `compileSdk = 35`, `targetSdk = 35`
- **UI**: **Jetpack Compose** + **Material 3** (`material3`, `material-icons-extended`), Compose Navigation (`navigation-compose`)
- **Графики**: **Compose Canvas** (кольцевая диаграмма и горизонтальные полосы прогресса без сторонних зависимостей)
- **DI**: **Koin** (`koin-android`, `koin-androidx-compose`) — лёгкий DI без кодогенерации
- **Сеть**: **Ktor Client** (`ktor-client-okhttp`, `ktor-client-content-negotiation`, `ktor-serialization-kotlinx-json`, `ktor-client-logging`) + `kotlinx-serialization-json`
- **Локальные настройки**: Jetpack **DataStore Preferences** (`serverUrl`, `authToken`, `currentUsername`, `currentDisplayName`) — **без Room**, стратегия **online-first**
- **Форматирование**: `BigDecimal` + `NumberFormat.getCurrencyInstance(Locale("ru", "RU"))` для отображения `₽`
- **Линтеры и статический анализ**: `org.jlleitschuh.gradle.ktlint` (`ktlintCheck`, правила в корневом `.editorconfig`), **Android Lint** (`lintDebug`, `abortOnError = true`) и `io.gitlab.arturbosch.detekt` (`detekt`, общий конфиг `../config/detekt/detekt.yml`, `buildUponDefaultConfig = true`, `warningsAsErrors = true`)

---

## 2. Архитектура и структура пакетов (`android/`)

Используется **MVVM / Unidirectional Data Flow (UDF)** с разделением на слои `core` и `feature`:

```text
android/app/src/main/java/com/finapp/
├── FinAppApplication.kt                  # Инициализация Koin
├── MainActivity.kt                       # Single-Activity, NavHost, Auth/Main графы, Bottom Bar
├── core/
│   ├── preferences/
│   │   └── AppPreferencesRepository.kt   # DataStore: serverUrl, authToken, currentUser
│   ├── network/
│   │   ├── KtorClientFactory.kt          # Динамический baseUrl + Authorization: Bearer <token> + 401
│   │   ├── ApiResult.kt                  # Sealed class Success / Error(code, message)
│   │   ├── BigDecimalSerializer.kt       # Десериализация decimal-строк "1250.00"
│   │   └── dto/                          # DTO для всех эндпоинтов /api/v1/...
│   ├── ui/
│   │   ├── theme/                        # Material 3 Light/Dark тема и цвета статусов
│   │   └── components/                   # Общие компоненты: UiText, MoneyText, ErrorBanner, EmptyState
│   └── di/
│       └── AppModules.kt                 # Koin-модули (network, repositories, viewModels)
└── feature/
    ├── auth/                             # Вход по паролю, регистрация, быстрое заполнение демо-доступа
    ├── accounts/                         # Главный экран: Счета + быстрый обзор + CRUD счёта
    ├── transactions/                     # Лента операций, фильтры, создание/редактирование/удаление
    ├── csvimport/                        # Импорт CSV через SAF (OpenDocument) + история
    ├── budgets/                          # Месячные бюджеты, управление категориями и правилами CSV
    ├── report/                           # Месячный отчёт с графиками и разбивкой
    └── settings/                         # Текущий пользователь, выход из аккаунта и URL сервера
```

---

## 3. Сетевой слой и работа с локальным сервером

### 3.1. Динамический URL и Bearer-авторизация
- По умолчанию `serverUrl = "http://10.0.2.2:8080"` (стандартный шлюз к `localhost` хоста из Android Emulator).
- При старте приложение проверяет `authToken` в `AppPreferencesRepository`:
  - Если `authToken == null` — открывается экран входа/регистрации (`AuthScreen`).
  - Если `authToken != null` — открывается основной экран (`AccountsScreen`), а данные перезагружаются реактивно при изменении `authToken` или `serverUrl`.
- Каждый запрос (кроме `POST /api/v1/auth/login`, `POST /api/v1/auth/register` и `GET /actuator/health`) через Ktor-плагин `DefaultRequest` / перехватчик подставляет актуальный `baseUrl` из `AppPreferencesRepository` и заголовок `Authorization: Bearer <authToken>`.
- При получении `401 Unauthorized` на защищённом запросе сетевой слой очищает `authToken` в DataStore, что автоматически переводит навигацию на `AuthScreen`.

### 3.2. Разрешение локального HTTP-трафика (Cleartext)
Так как локально сервер запускается по `http://` без TLS, в манифесте и ресурсах обязательно настраивается `network_security_config.xml`:
- `android:networkSecurityConfig="@xml/network_security_config"` в `AndroidManifest.xml`.
- В `res/xml/network_security_config.xml` разрешается `cleartextTrafficPermitted="true"` (для отладки локального сервера на `10.0.2.2`, `localhost` и локальной подсети LAN).

### 3.3. Обработка сетевых ошибок (Online-first)
- Таймауты Ktor: `connectTimeout = 5_000 ms`, `requestTimeout = 15_000 ms` (для импорта крупных CSV `30_000 ms`).
- Если сервер недоступен (`ConnectException`, `SocketTimeoutException`), экран отображает информативный блок «Нет связи с локальным сервером (`<baseUrl>`)» с кнопками **«Повторить»** и **«Настройки сервера»**.
- При HTTP 4xx/5xx парсится `ErrorResponse.message` и показывается пользователю через `Snackbar` или inline-валидацию формы.

---

## 4. Навигация и экраны приложения

> **Локализация и строковые ресурсы**: все отображаемые пользователю строки (за исключением тегов, `id`, технических ключей и динамических строк, возвращаемых с бэкенда) должны храниться в `res/values/strings.xml` и подключаться через `stringResource(...)` или `UiText`, без хардкода в Kotlin-файлах.

При отсутствии токена отображается `AuthScreen` (с возможностью перейти к настройке URL сервера). После авторизации — нижняя панель навигации (`NavigationBar`) с 4 основными разделами + доступ к Настройкам через верхнюю панель (`TopAppBar`):

1. **Вход и регистрация (`Auth`)** — стартовый экран без активной сессии
2. **Счета (`Accounts`)** — стартовый экран после входа
3. **Операции (`Transactions`)**
4. **Бюджеты (`Budgets`)**
5. **Отчёт (`Report`)**
6. **Настройки и аккаунт (`Settings`)** — открывается по иконке профиля/шестерёнки в `TopAppBar`
7. **Импорт CSV (`CsvImport`)** — открывается по кнопке «Импорт CSV» с экрана Счетов или Операций

### 4.1. Экран «Вход и регистрация» (`AuthScreen`)
- **Переключатель режима**: `Вход` | `Регистрация`.
- **Поля формы**:
  - `Логин` (`username`), `Пароль` (`password`, со скрытием/показом символов).
  - В режиме регистрации дополнительно `Имя` (`displayName`, опционально).
- **Быстрый демо-вход**: кнопка/подсказка **«Заполнить демо-доступ (`demo` / `demo1234`)»** для мгновенной проверки предзагруженных данных (`>= 220` операций).
- **Доступ к настройкам сервера**: кнопка настройки `Base URL` (чтобы указать LAN IP до входа).
- После успешного `POST /api/v1/auth/login` или `POST /api/v1/auth/register` токен и данные пользователя сохраняются в `AppPreferencesRepository`, открывается `AccountsScreen`.

### 4.2. Экран «Счета» (`AccountsScreen`)
- **TopAppBar**: отображаемое имя текущего пользователя (`currentDisplayName`) + кнопка настроек.
- **Карточка общего баланса**: сумма по всем счетам пользователя + быстрые кнопки **«+ Операция»** и **«Импорт CSV»**.
- **Список счетов**: карточки с иконкой типа (`CARD`, `CASH`, `SAVINGS`, `CREDIT`), названием и текущим балансом; тап по счёту открывает экран «Операции» с предвыбранным фильтром по этому счёту.
- **Действия**: добавление счёта (диалог/BottomSheet: название, тип, начальный баланс), редактирование (название, тип), удаление (с подтверждением и показом сообщения при `409 ACCOUNT_HAS_TRANSACTIONS`).
- **Empty State (пользователь `clean` или новый аккаунт)**: «Счетов пока нет — создайте первый счёт для начала учёта».

### 4.3. Экран «Операции» (`TransactionsScreen` + `TransactionEditorSheet`)
- **Панель фильтров**:
  - Горизонтальные чипы типа: `Все`, `Расходы`, `Доходы`, `Переводы`.
  - Выбор счёта, категории, периода дат (`DateRangePicker`) и строка поиска по описанию.
- **Список операций**:
  - Группировка по датам (`Сегодня`, `Вчера`, `10 сентября 2026`).
  - Строка операции: иконка категории (или иконка перевода), описание, название счёта (для перевода: `Счёт А → Счёт Б`), цветная сумма (`-180.00 ₽`, `+75 000.00 ₽`, `10 000.00 ₽`).
  - Бейдж/пометка источника `CSV` для импортированных операций.
  - Пагинация: подгрузка следующей страницы при прокрутке к концу списка (`page + 1`).
- **Создание / редактирование операции** (FAB `+` или тап по операции):
  - Сегментированный переключатель: `Расход` | `Доход` | `Перевод`.
  - Поля: сумма (числовая клавиатура с проверкой > 0), счёт (и счёт зачисления для `Перевод`), категория (фильтруется по типу `INCOME`/`EXPENSE`), дата (`DatePickerDialog`), описание.
  - Кнопка «Удалить» в режиме редактирования.

### 4.4. Экран «Импорт CSV» (`CsvImportScreen`)
- **Шаг 1**: Выбор целевого счёта (выпадающий список счетов пользователя; если счетов нет — подсказка создать счёт).
- **Шаг 2**: Кнопка «Выбрать CSV-файл» -> системный Android SAF (`ActivityResultContracts.OpenDocument` с MIME `text/csv`, `text/comma-separated-values`, `application/csv`, `*/*`).
- **Шаг 3**: Автоматическая отправка файла (или кнопка «Импортировать» сразу после выбора файла, без экрана предпросмотра строк) на `POST /api/v1/imports/csv`.
- **Карточка результата импорта**:
  - Всего строк в файле, добавлено новых, пропущено дубликатов, автоопределено по правилам, отправлено в «Прочее», обновлённый баланс счёта.
  - Кнопка «Перейти к операциям счёта».
- **Нижний блок**: краткая памятка ожидаемого формата (`UTF-8; разделитель ; ; заголовок date;amount;description`) и список прошлых импортов (`GET /api/v1/imports`).

### 4.5. Экран «Бюджеты и категории» (`BudgetsScreen`)
- **Переключатель месяца** `< Декабрь 2026 >` (по умолчанию текущий месяц).
- **Сводная карточка**: общий лимит / потрачено за месяц / общий прогресс-бар.
- **Список бюджетов по категориям**:
  - Название, иконка, потрачено из лимита (`21 500 ₽ / 25 000 ₽`), остаток.
  - Прогресс-бар с цветовой индикацией:
    - `< 80%` — зелёный (`OK`)
    - `80% – 100%` — янтарный/оранжевый (`WARNING`)
    - `> 100%` — красный (`EXCEEDED`)
  - Тап по категории открывает диалог изменения/сброса постоянного месячного лимита (`PUT /api/v1/categories/{id}/budget`).
- **Вкладка / переход «Категории и правила CSV»**:
  - CRUD категорий (доходные / расходные, выбор цвета и иконки, защита системных категорий).
  - CRUD правил автокатегоризации (`keyword`, `direction`, `categoryId`, `priority`).

### 4.6. Экран «Отчёт за месяц» (`MonthlyReportScreen`)
- **Панель выбора**:
  - Переключатель месяца `< Декабрь 2026 >`.
  - Фильтр по счёту (`Все счета` или конкретный счёт).
- **Карточки сводки**: Доходы (зелёная), Расходы (красная), Итог за месяц (`netCashflow`), справочно объём переводов.
- **Визуализация**:
  - Переключатель `Расходы` / `Доходы`.
  - Кольцевая диаграмма (Donut Chart на Compose Canvas) с легендой топ-категорий.
- **Таблица / список разбивки по категориям**:
  - Цветной маркер, название категории, сумма, доля в `%`, и (для расходов) сравнение с постоянным лимитом бюджета.
  - Тап по категории в отчёте открывает операции этой категории за выбранный месяц.
- При смене месяца или счёта, а также при ручном обновлении вместо данных отчёта показывается явное состояние загрузки; данные предыдущего фильтра не выдаются за актуальные, а переход к операциям категории доступен только после загрузки отчёта.

### 4.7. Экран «Настройки и аккаунт» (`SettingsScreen`)
- **Текущий пользователь**:
  - Отображение `currentDisplayName` и `@currentUsername`, кнопка **«Выйти»** (очищает `authToken` в DataStore и возвращает на `AuthScreen`).
- **Подключение к серверу**:
  - Поле ввода `Base URL` + быстрые чипы-пресеты: `Эмулятор (10.0.2.2:8080)` и `Localhost (127.0.0.1:8080)`.
  - Кнопка **«Проверить соединение»** (выполняет `GET /actuator/health` и показывает статус `Сервер доступен` или текст ошибки).

---

## 5. План тестирования Android-приложения и CI (GitHub Actions)

1. **Unit-тесты (`src/test`)**:
   - `BigDecimalSerializerTest`: корректная сериализация/десериализация `"180.00"` без потери точности.
   - `AuthViewModelTest`: вход/регистрация, валидация полей, сохранение токена в `AppPreferencesRepository`, обработка ошибки `401 INVALID_CREDENTIALS`.
   - `AccountsViewModelTest`, `TransactionsViewModelTest`, `BudgetsViewModelTest`, `MonthlyReportViewModelTest` (с фейковыми репозиториями и `kotlinx-coroutines-test`): проверка состояний `Loading / Content / Error`, фильтрации, переключения месяца и реактивной перезагрузки/очистки при смене `authToken`.
2. **UI-тесты (Compose UI Test, `src/androidTest` или Robolectric)**:
   - Отображение экрана входа (`AuthScreen`), переключение `Вход` / `Регистрация` и заполнение демо-доступа.
   - Отображение списка счетов и empty state для нового/`clean` пользователя.
   - Валидация формы создания операции (кнопка сохранения заблокирована при пустой/нулевой сумме, скрытие поля категории в режиме `Перевод`).
   - Отображение цветовых статусов бюджета (`OK`, `WARNING`, `EXCEEDED`) и результата импорта CSV.
3. **Линтеры и статический анализ (`.\gradlew.bat ktlintCheck lintDebug detekt compileDebugKotlin testDebugUnitTest`)**:
   - `ktlintCheck` — проверка стиля Kotlin/Compose по корневому `.editorconfig` (с учётом `@Composable`).
   - `lintDebug` — Android Lint (`abortOnError = true`, включая проверку ресурсов и безопасности).
   - `detekt` — статический анализ по `../config/detekt/detekt.yml` (`maxIssues: 0`).
4. **GitHub Actions (`.github/workflows/ci.yml`)**:
   - Job `android` на `ubuntu-latest` (JDK 17 Temurin + Android SDK + кэш Gradle) запускает `./gradlew ktlintCheck lintDebug detekt compileDebugKotlin testDebugUnitTest` в рабочем каталоге `android/`.
