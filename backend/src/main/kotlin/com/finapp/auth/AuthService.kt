package com.finapp.auth

import com.finapp.common.BadRequestException
import com.finapp.common.ConflictException
import com.finapp.common.ErrorDetail
import com.finapp.common.UnauthorizedException
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID
import org.springframework.dao.DuplicateKeyException
import org.springframework.data.jdbc.core.JdbcAggregateTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val jdbcAggregateTemplate: JdbcAggregateTemplate,
    private val jdbcClient: JdbcClient,
    private val passwordEncoder: PasswordEncoder,
    private val jwtService: JwtService
) {
    fun login(request: LoginRequest): AuthResponse {
        val normalizedUsername = request.username.trim()
        val user = userRepository.findByUsernameIgnoreCase(normalizedUsername)
        if (user == null || !passwordEncoder.matches(request.password, user.passwordHash)) {
            throw UnauthorizedException(
                message = "Неверный логин или пароль",
                code = "INVALID_CREDENTIALS"
            )
        }
        return buildAuthResponse(user)
    }

    @Transactional
    fun register(request: RegisterRequest): AuthResponse {
        val username = request.username.trim()
        val displayName = resolveDisplayName(request.displayName, username)
        if (userRepository.findByUsernameIgnoreCase(username) != null) {
            throw ConflictException(
                message = "Пользователь с таким логином уже существует",
                code = "USERNAME_ALREADY_EXISTS"
            )
        }

        val user =
            UserEntity(
                id = UUID.randomUUID(),
                username = username,
                displayName = displayName,
                passwordHash = passwordEncoder.encode(request.password),
                currency = DEFAULT_CURRENCY,
                createdAt = Instant.now()
            )

        val inserted =
            try {
                jdbcAggregateTemplate.insert(user)
            } catch (ex: DuplicateKeyException) {
                throw ConflictException(
                    message = "Пользователь с таким логином уже существует",
                    code = "USERNAME_ALREADY_EXISTS"
                ).apply { initCause(ex) }
            }

        insertSystemFallbackCategories(inserted.id)
        return buildAuthResponse(inserted)
    }

    fun me(userId: UUID): UserDto {
        val user =
            userRepository.findById(userId).orElseThrow {
                UnauthorizedException(
                    message = "Невалидный или просроченный токен",
                    code = "INVALID_TOKEN"
                )
            }
        return user.toDto()
    }

    private fun resolveDisplayName(rawDisplayName: String?, fallbackUsername: String): String {
        val trimmed = rawDisplayName?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return fallbackUsername
        }
        if (trimmed.length > MAX_DISPLAY_NAME_LENGTH) {
            throw BadRequestException(
                message = "Отображаемое имя не должно превышать 100 символов",
                details = listOf(ErrorDetail(field = "displayName", reason = "длина не более 100 символов"))
            )
        }
        return trimmed
    }

    private fun insertSystemFallbackCategories(userId: UUID) {
        val sql =
            """
            INSERT INTO categories (id, user_id, name, type, color, icon, is_system, monthly_limit)
            VALUES (:id, :userId, :name, :type, :color, :icon, TRUE, NULL)
            """.trimIndent()

        jdbcClient
            .sql(sql)
            .param("id", UUID.randomUUID())
            .param("userId", userId)
            .param("name", FALLBACK_EXPENSE_CATEGORY)
            .param("type", TYPE_EXPENSE)
            .param("color", FALLBACK_EXPENSE_COLOR)
            .param("icon", FALLBACK_EXPENSE_ICON)
            .update()

        jdbcClient
            .sql(sql)
            .param("id", UUID.randomUUID())
            .param("userId", userId)
            .param("name", FALLBACK_INCOME_CATEGORY)
            .param("type", TYPE_INCOME)
            .param("color", FALLBACK_INCOME_COLOR)
            .param("icon", FALLBACK_INCOME_ICON)
            .update()
    }

    private fun buildAuthResponse(user: UserEntity): AuthResponse = AuthResponse(
        accessToken = jwtService.generateToken(user),
        tokenType = TOKEN_TYPE_BEARER,
        expiresInSeconds = jwtService.expirationSeconds,
        user = user.toDto()
    )

    private fun UserEntity.toDto(): UserDto = UserDto(
        id = id,
        username = username,
        displayName = displayName,
        currency = currency
    )

    companion object {
        private const val DEFAULT_CURRENCY = "RUB"
        private const val TOKEN_TYPE_BEARER = "Bearer"
        private const val MAX_DISPLAY_NAME_LENGTH = 100
        private const val TYPE_EXPENSE = "EXPENSE"
        private const val TYPE_INCOME = "INCOME"
        private const val FALLBACK_EXPENSE_CATEGORY = "Прочее"
        private const val FALLBACK_EXPENSE_COLOR = "#9E9E9E"
        private const val FALLBACK_EXPENSE_ICON = "category"
        private const val FALLBACK_INCOME_CATEGORY = "Прочие доходы"
        private const val FALLBACK_INCOME_COLOR = "#4CAF50"
        private const val FALLBACK_INCOME_ICON = "payments"
    }
}

data class LoginRequest(
    @field:NotBlank(message = "логин не должен быть пустым")
    val username: String,
    @field:NotBlank(message = "пароль не должен быть пустым")
    val password: String
)

data class RegisterRequest(
    @field:NotBlank(message = "логин не должен быть пустым")
    @field:Size(
        min = 3,
        max = 60,
        message = "логин должен содержать от 3 до 60 символов"
    )
    @field:Pattern(
        regexp = "^[a-zA-Z0-9._-]+$",
        message = "допустимы только латинские буквы, цифры, '.', '_' и '-'"
    )
    val username: String,
    @field:NotBlank(message = "пароль не должен быть пустым")
    @field:Size(
        min = 6,
        max = 100,
        message = "пароль должен содержать от 6 до 100 символов"
    )
    val password: String,
    val displayName: String? = null
)

data class UserDto(val id: UUID, val username: String, val displayName: String, val currency: String)

data class AuthResponse(val accessToken: String, val tokenType: String, val expiresInSeconds: Long, val user: UserDto)
