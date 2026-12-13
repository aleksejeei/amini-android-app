package com.aleksejeei.amini.domain.error

sealed interface DomainError {
    val message: String

    data class Validation(override val message: String) : DomainError
    data class Network(override val message: String = "Нет соединения с сервером") : DomainError
    data class Timeout(override val message: String = "Сервер не ответил вовремя") : DomainError
    data class Unauthorized(override val message: String = "Сессия недействительна") : DomainError
    data class SessionExpired(override val message: String = "Сессия истекла, войдите снова") : DomainError
    data class AccountBlocked(override val message: String = "Аккаунт заблокирован") : DomainError
    data class AccessDenied(override val message: String = "Недостаточно прав") : DomainError
    data class NotFound(override val message: String = "Объект не найден") : DomainError
    data class Conflict(override val message: String = "Состояние на сервере изменилось") : DomainError
    data class UsernameTaken(override val message: String = "Имя пользователя уже занято") : DomainError
    data class DeviceLimitExceeded(override val message: String = "Достигнут лимит из пяти устройств") : DomainError
    data class InvalidCredentials(override val message: String = "Неверное имя пользователя, пароль или устройство") : DomainError
    data class RateLimited(val retryAfterSeconds: Long?, override val message: String = "Слишком много запросов") : DomainError
    data class KeyMismatch(override val message: String = "Набор ключей получателей изменился") : DomainError
    data class PayloadTooLarge(override val message: String = "Превышен максимальный размер данных") : DomainError
    data class UnsupportedFileType(override val message: String = "Тип файла не поддерживается сервером") : DomainError
    data class Crypto(override val message: String) : DomainError
    data class TrustViolation(override val message: String) : DomainError
    data class Server(
        val code: String,
        override val message: String,
        val httpStatus: Int,
        val requestId: String? = null,
    ) : DomainError
    data class Unknown(override val message: String) : DomainError
}
