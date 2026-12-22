package com.finapp.auth

import com.finapp.account.AccountEntity
import com.finapp.account.AccountType
import com.finapp.category.CategoryEntity
import com.finapp.category.CategoryRuleEntity
import com.finapp.category.CategoryType
import com.finapp.category.RuleDirection
import com.finapp.csvimport.CsvImportPersistenceRepository
import com.finapp.transaction.TransactionEntity
import com.finapp.transaction.TransactionSource
import com.finapp.transaction.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.random.Random
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
@ConditionalOnProperty(prefix = "finapp.seed", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class SeedDataInitializer(
    private val jdbcClient: JdbcClient,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate,
    private val passwordEncoder: PasswordEncoder,
    private val batchPersistence: CsvImportPersistenceRepository
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        seedIfEmpty()
    }

    @Transactional
    fun seedIfEmpty() {
        val usersCount = jdbcClient.sql("SELECT COUNT(*) FROM users").query(Long::class.java).single()
        if (usersCount > 0L) {
            return
        }
        seedDemoUser()
        seedCleanUser()
    }

    private fun seedCleanUser() {
        val now = Instant.now()
        jdbcAggregateTemplate.insert(
            UserEntity(
                id = CLEAN_USER_ID,
                username = "clean",
                displayName = "Чистый профиль",
                passwordHash = passwordEncoder.encode("clean1234"),
                currency = CURRENCY_RUB,
                createdAt = now
            )
        )
        insertCategories(
            userId = CLEAN_USER_ID,
            specs =
            listOf(
                CategorySpec("Прочее", CategoryType.EXPENSE, "#9E9E9E", "category", isSystem = true),
                CategorySpec("Прочие доходы", CategoryType.INCOME, "#4CAF50", "payments", isSystem = true)
            ),
            now = now
        )
    }

    private fun seedDemoUser() {
        val now = Instant.now()
        jdbcAggregateTemplate.insert(
            UserEntity(
                id = DEMO_USER_ID,
                username = "demo",
                displayName = "Основной (Демо)",
                passwordHash = passwordEncoder.encode("demo1234"),
                currency = CURRENCY_RUB,
                createdAt = now
            )
        )

        val accounts = insertDemoAccounts(now)
        val categories = insertCategories(DEMO_USER_ID, DEMO_CATEGORY_SPECS, now)
        insertDemoRules(categories, now)

        val transactions = generateDemoTransactions(accounts, categories, now)
        batchPersistence.batchInsertTransactions(transactions)
        batchPersistence.batchInsertExpenseAllocations(transactions)
        recalculateDemoBalances(accounts, transactions)
    }

    private fun insertDemoAccounts(now: Instant): Map<String, AccountEntity> {
        val specs =
            listOf(
                "Основная карта" to AccountType.CARD,
                "Наличные" to AccountType.CASH,
                "Накопительный счёт" to AccountType.SAVINGS
            )
        return specs.associate { (name, type) ->
            val entity =
                jdbcAggregateTemplate.insert(
                    AccountEntity(
                        id = UUID.randomUUID(),
                        userId = DEMO_USER_ID,
                        name = name,
                        type = type,
                        balance = BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                        createdAt = now
                    )
                )
            name to entity
        }
    }

    private fun insertCategories(userId: UUID, specs: List<CategorySpec>, now: Instant): Map<String, CategoryEntity> =
        specs.associate { spec ->
            val entity =
                jdbcAggregateTemplate.insert(
                    CategoryEntity(
                        id = UUID.randomUUID(),
                        userId = userId,
                        name = spec.name,
                        type = spec.type,
                        color = spec.color,
                        icon = spec.icon,
                        isSystem = spec.isSystem,
                        monthlyLimit = spec.monthlyLimit?.let { BigDecimal(it).setScale(MONEY_SCALE) },
                        createdAt = now
                    )
                )
            spec.name to entity
        }

    private fun insertDemoRules(categories: Map<String, CategoryEntity>, now: Instant) {
        DEMO_RULE_SPECS.forEachIndexed { index, spec ->
            val category = categories.getValue(spec.categoryName)
            jdbcAggregateTemplate.insert(
                CategoryRuleEntity(
                    id = UUID.randomUUID(),
                    userId = DEMO_USER_ID,
                    categoryId = category.id,
                    keyword = spec.keyword,
                    direction = spec.direction,
                    priority = RULE_BASE_PRIORITY + index,
                    createdAt = now
                )
            )
        }
    }

    private fun generateDemoTransactions(
        accounts: Map<String, AccountEntity>,
        categories: Map<String, CategoryEntity>,
        now: Instant
    ): List<TransactionEntity> {
        val ctx =
            DemoSeedContext(
                cardId = accounts.getValue("Основная карта").id,
                cashId = accounts.getValue("Наличные").id,
                savingsId = accounts.getValue("Накопительный счёт").id,
                categories = categories,
                random = Random(RANDOM_SEED),
                now = now
            )
        val today = LocalDate.now()
        val firstMonthStart = today.minusMonths(MONTHS_OFFSET).withDayOfMonth(1)

        val result = mutableListOf<TransactionEntity>()
        for (monthIdx in 0 until TOTAL_MONTHS) {
            val monthStart = firstMonthStart.plusMonths(monthIdx.toLong())
            val maxDay = if (monthIdx == TOTAL_MONTHS - 1) today.dayOfMonth else monthStart.lengthOfMonth()
            appendMonthlySalaryAndTransfers(result, monthStart, maxDay, ctx)
            appendMonthlyExpenses(result, monthStart, maxDay, ctx)
        }
        return result
    }

    private fun appendMonthlySalaryAndTransfers(
        target: MutableList<TransactionEntity>,
        monthStart: LocalDate,
        maxDay: Int,
        ctx: DemoSeedContext
    ) {
        val salaryCatId = ctx.categories.getValue("Зарплата").id
        val cashbackCatId = ctx.categories.getValue("Кэшбэк и проценты").id
        val freelanceCatId = ctx.categories.getValue("Фриланс / Подработка").id
        val day = { preferred: Int -> monthStart.withDayOfMonth(minOf(preferred, maxDay)) }

        target += buildTx(
            ctx,
            TransactionType.INCOME,
            ctx.cardId,
            money(ADVANCE_AMOUNT),
            day(ADVANCE_DAY),
            "Аванс за месяц",
            categoryId = salaryCatId
        )
        target += buildTx(
            ctx,
            TransactionType.INCOME,
            ctx.cardId,
            money(SALARY_AMOUNT),
            day(SALARY_DAY),
            "Зарплата основная часть",
            categoryId = salaryCatId
        )
        target += buildTx(
            ctx,
            TransactionType.INCOME,
            ctx.savingsId,
            randomMoney(ctx.random, INTEREST_MIN, INTEREST_MAX),
            day(INTEREST_DAY),
            "Проценты на остаток",
            categoryId = cashbackCatId
        )
        target += buildTx(
            ctx,
            TransactionType.INCOME,
            ctx.cardId,
            randomMoney(ctx.random, FREELANCE_MIN, FREELANCE_MAX),
            day(ctx.random.nextInt(1, maxDay + 1)),
            "Подработка / фриланс",
            categoryId = freelanceCatId
        )
    }

    private fun appendMonthlyExpenses(
        target: MutableList<TransactionEntity>,
        monthStart: LocalDate,
        maxDay: Int,
        ctx: DemoSeedContext
    ) {
        val day = { preferred: Int -> monthStart.withDayOfMonth(minOf(preferred, maxDay)) }
        target += buildTx(
            ctx,
            TransactionType.TRANSFER,
            ctx.cardId,
            money(SAVINGS_TRANSFER_AMOUNT),
            day(TRANSFER_DAY),
            "Перевод на накопительный счёт",
            targetAccountId = ctx.savingsId
        )
        target += buildTx(
            ctx,
            TransactionType.TRANSFER,
            ctx.cardId,
            money(CASH_WITHDRAW_AMOUNT),
            day(CASH_DAY),
            "Снятие наличных",
            targetAccountId = ctx.cashId
        )
        FIXED_MONTHLY_EXPENSES.forEach { template ->
            target +=
                buildTx(
                    ctx = ctx,
                    type = TransactionType.EXPENSE,
                    accountId = ctx.cardId,
                    amount = money(template.minAmount),
                    occurredOn = monthStart.withDayOfMonth(minOf(template.dayOfMonth, maxDay)),
                    description = template.description,
                    categoryId = ctx.categories.getValue(template.categoryName).id
                )
        }

        val variableTemplates = VARIABLE_EXPENSE_TEMPLATES
        for (i in 0 until VARIABLE_EXPENSES_PER_MONTH) {
            val template = variableTemplates[i % variableTemplates.size]
            val accountId = if (template.preferCash && i % 2 == 0) ctx.cashId else ctx.cardId
            val day = ctx.random.nextInt(1, maxDay + 1)
            target +=
                buildTx(
                    ctx = ctx,
                    type = TransactionType.EXPENSE,
                    accountId = accountId,
                    amount = randomMoney(ctx.random, template.minAmount, template.maxAmount),
                    occurredOn = monthStart.withDayOfMonth(day),
                    description = template.description,
                    categoryId = ctx.categories.getValue(template.categoryName).id
                )
        }
    }

    private fun recalculateDemoBalances(accounts: Map<String, AccountEntity>, transactions: List<TransactionEntity>) {
        val deltas = mutableMapOf<UUID, BigDecimal>()
        transactions.forEach { tx ->
            when (tx.type) {
                TransactionType.INCOME -> deltas.merge(tx.accountId, tx.amount, BigDecimal::add)
                TransactionType.EXPENSE -> deltas.merge(tx.accountId, tx.amount.negate(), BigDecimal::add)
                TransactionType.TRANSFER -> {
                    deltas.merge(tx.accountId, tx.amount.negate(), BigDecimal::add)
                    tx.targetAccountId?.let { targetId ->
                        deltas.merge(targetId, tx.amount, BigDecimal::add)
                    }
                }
            }
        }
        accounts.values.forEach { account ->
            val finalBalance = (deltas[account.id] ?: BigDecimal.ZERO).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
            jdbcClient
                .sql("UPDATE accounts SET balance = :balance WHERE id = :id")
                .param("balance", finalBalance)
                .param("id", account.id)
                .update()
        }
    }

    private fun buildTx(
        ctx: DemoSeedContext,
        type: TransactionType,
        accountId: UUID,
        amount: BigDecimal,
        occurredOn: LocalDate,
        description: String = "",
        targetAccountId: UUID? = null,
        categoryId: UUID? = null
    ): TransactionEntity = TransactionEntity(
        id = UUID.randomUUID(),
        userId = DEMO_USER_ID,
        type = type,
        accountId = accountId,
        targetAccountId = targetAccountId,
        categoryId = categoryId,
        amount = amount,
        occurredOn = occurredOn,
        description = description,
        source = TransactionSource.MANUAL,
        importBatchId = null,
        createdAt = ctx.now,
        updatedAt = ctx.now
    )

    private data class DemoSeedContext(
        val cardId: UUID,
        val cashId: UUID,
        val savingsId: UUID,
        val categories: Map<String, CategoryEntity>,
        val random: Random,
        val now: Instant
    )

    private fun money(value: Int): BigDecimal =
        BigDecimal.valueOf(value.toLong()).setScale(MONEY_SCALE, RoundingMode.HALF_UP)

    private fun randomMoney(random: Random, minInt: Int, maxInt: Int): BigDecimal {
        val whole = random.nextInt(minInt, maxInt + 1)
        val kopecks = random.nextInt(0, KOPECK_CHOICES) * KOPECK_STEP
        return BigDecimal.valueOf(whole.toLong())
            .add(BigDecimal.valueOf(kopecks.toLong(), MONEY_SCALE))
            .setScale(MONEY_SCALE, RoundingMode.HALF_UP)
    }

    private data class CategorySpec(
        val name: String,
        val type: CategoryType,
        val color: String,
        val icon: String,
        val isSystem: Boolean = false,
        val monthlyLimit: String? = null
    )

    private data class RuleSpec(val keyword: String, val categoryName: String, val direction: RuleDirection)

    private data class ExpenseTemplate(
        val categoryName: String,
        val description: String,
        val minAmount: Int,
        val maxAmount: Int = minAmount,
        val dayOfMonth: Int = 1,
        val preferCash: Boolean = false
    )

    companion object {
        val DEMO_USER_ID: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val CLEAN_USER_ID: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")

        private const val CURRENCY_RUB = "RUB"
        private const val MONEY_SCALE = 2
        private const val RANDOM_SEED = 42L
        private const val MONTHS_OFFSET = 5L
        private const val TOTAL_MONTHS = 6
        private const val RULE_BASE_PRIORITY = 10
        private const val KOPECK_CHOICES = 10
        private const val KOPECK_STEP = 10

        private const val ADVANCE_AMOUNT = 55_000
        private const val SALARY_AMOUNT = 85_000
        private const val INTEREST_MIN = 1_400
        private const val INTEREST_MAX = 2_200
        private const val FREELANCE_MIN = 10_000
        private const val FREELANCE_MAX = 18_000
        private const val SAVINGS_TRANSFER_AMOUNT = 20_000
        private const val CASH_WITHDRAW_AMOUNT = 8_000

        private const val ADVANCE_DAY = 10
        private const val SALARY_DAY = 25
        private const val INTEREST_DAY = 28
        private const val TRANSFER_DAY = 26
        private const val CASH_DAY = 12
        private const val VARIABLE_EXPENSES_PER_MONTH = 33

        private val DEMO_CATEGORY_SPECS = listOf(
            CategorySpec("Продукты", CategoryType.EXPENSE, "#4CAF50", "shopping_cart", monthlyLimit = "25000.00"),
            CategorySpec("Кафе и рестораны", CategoryType.EXPENSE, "#FF9800", "restaurant", monthlyLimit = "10000.00"),
            CategorySpec("Транспорт", CategoryType.EXPENSE, "#2196F3", "directions_car", monthlyLimit = "6000.00"),
            CategorySpec("Жильё и ЖКХ", CategoryType.EXPENSE, "#607D8B", "home", monthlyLimit = "35000.00"),
            CategorySpec("Здоровье", CategoryType.EXPENSE, "#E91E63", "local_hospital", monthlyLimit = "7000.00"),
            CategorySpec(
                "Подписки и связь",
                CategoryType.EXPENSE,
                "#9C27B0",
                "subscriptions",
                monthlyLimit = "3000.00"
            ),
            CategorySpec(
                "Покупки и одежда",
                CategoryType.EXPENSE,
                "#00BCD4",
                "shopping_bag",
                monthlyLimit = "12000.00"
            ),
            CategorySpec("Развлечения", CategoryType.EXPENSE, "#FFC107", "movie", monthlyLimit = "8000.00"),
            CategorySpec("Прочее", CategoryType.EXPENSE, "#9E9E9E", "category", isSystem = true),
            CategorySpec("Зарплата", CategoryType.INCOME, "#4CAF50", "payments"),
            CategorySpec("Фриланс / Подработка", CategoryType.INCOME, "#8BC34A", "work"),
            CategorySpec("Кэшбэк и проценты", CategoryType.INCOME, "#009688", "savings"),
            CategorySpec("Прочие доходы", CategoryType.INCOME, "#66BB6A", "attach_money", isSystem = true)
        )

        private val DEMO_RULE_SPECS = listOf(
            RuleSpec("пятерочка", "Продукты", RuleDirection.EXPENSE),
            RuleSpec("магнит", "Продукты", RuleDirection.EXPENSE),
            RuleSpec("перекресток", "Продукты", RuleDirection.EXPENSE),
            RuleSpec("вкусвилл", "Продукты", RuleDirection.EXPENSE),
            RuleSpec("лента", "Продукты", RuleDirection.EXPENSE),
            RuleSpec("кофе", "Кафе и рестораны", RuleDirection.EXPENSE),
            RuleSpec("бургер", "Кафе и рестораны", RuleDirection.EXPENSE),
            RuleSpec("пицца", "Кафе и рестораны", RuleDirection.EXPENSE),
            RuleSpec("яндекс такси", "Транспорт", RuleDirection.EXPENSE),
            RuleSpec("метро", "Транспорт", RuleDirection.EXPENSE),
            RuleSpec("азс", "Транспорт", RuleDirection.EXPENSE),
            RuleSpec("жкх", "Жильё и ЖКХ", RuleDirection.EXPENSE),
            RuleSpec("аренда", "Жильё и ЖКХ", RuleDirection.EXPENSE),
            RuleSpec("интернет", "Жильё и ЖКХ", RuleDirection.EXPENSE),
            RuleSpec("аптека", "Здоровье", RuleDirection.EXPENSE),
            RuleSpec("клиника", "Здоровье", RuleDirection.EXPENSE),
            RuleSpec("мтс", "Подписки и связь", RuleDirection.EXPENSE),
            RuleSpec("яндекс плюс", "Подписки и связь", RuleDirection.EXPENSE),
            RuleSpec("ozon", "Покупки и одежда", RuleDirection.EXPENSE),
            RuleSpec("wildberries", "Покупки и одежда", RuleDirection.EXPENSE),
            RuleSpec("кино", "Развлечения", RuleDirection.EXPENSE),
            RuleSpec("зарплата", "Зарплата", RuleDirection.INCOME),
            RuleSpec("аванс", "Зарплата", RuleDirection.INCOME),
            RuleSpec("кэшбэк", "Кэшбэк и проценты", RuleDirection.INCOME)
        )

        private val FIXED_MONTHLY_EXPENSES = listOf(
            ExpenseTemplate("Жильё и ЖКХ", "Аренда квартиры", minAmount = 26_000, dayOfMonth = 1),
            ExpenseTemplate("Жильё и ЖКХ", "ЖКХ МосОблЕИРЦ", minAmount = 5_500, dayOfMonth = 15),
            ExpenseTemplate("Жильё и ЖКХ", "Домашний интернет", minAmount = 750, dayOfMonth = 5),
            ExpenseTemplate("Подписки и связь", "Мобильная связь МТС", minAmount = 850, dayOfMonth = 3),
            ExpenseTemplate("Подписки и связь", "Подписка Яндекс Плюс", minAmount = 399, dayOfMonth = 7)
        )

        private val VARIABLE_EXPENSE_TEMPLATES = listOf(
            ExpenseTemplate("Продукты", "Пятерочка", minAmount = 900, maxAmount = 2_400),
            ExpenseTemplate("Продукты", "ВкусВилл", minAmount = 800, maxAmount = 2_200),
            ExpenseTemplate("Продукты", "Перекресток", minAmount = 1_100, maxAmount = 2_800),
            ExpenseTemplate("Кафе и рестораны", "Кофе и завтрак", minAmount = 350, maxAmount = 950, preferCash = true),
            ExpenseTemplate("Кафе и рестораны", "Пицца и ужин", minAmount = 1_200, maxAmount = 2_600),
            ExpenseTemplate("Транспорт", "Яндекс Такси", minAmount = 320, maxAmount = 780),
            ExpenseTemplate("Транспорт", "Пополнение карты метро", minAmount = 600, maxAmount = 1_200),
            ExpenseTemplate("Здоровье", "Аптека 36.6", minAmount = 500, maxAmount = 1_900),
            ExpenseTemplate("Покупки и одежда", "Ozon маркетплейс", minAmount = 1_500, maxAmount = 4_200),
            ExpenseTemplate("Развлечения", "Кино и билеты", minAmount = 700, maxAmount = 1_800, preferCash = true),
            ExpenseTemplate("Прочее", "Хозяйственные мелочи", minAmount = 300, maxAmount = 900, preferCash = true)
        )
    }
}
