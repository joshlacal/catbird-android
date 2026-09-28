package blue.catbird.data.account

data class AccountInfo(
    val did: String,
    val handle: String,
    val email: String?,
    val emailConfirmed: Boolean,
    val emailAuthFactor: Boolean,
)

sealed class AccountResult<out T> {
    data class Success<T>(val value: T) : AccountResult<T>()
    data class Failure(val error: AccountError, val message: String? = null) : AccountResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.value
}

enum class AccountError {
    HANDLE_TAKEN,
    HANDLE_RESERVED,
    HANDLE_TOO_LONG,
    HANDLE_INVALID,
    RATE_LIMITED,
    INVALID_TOKEN,
    BAD_TOKEN_SCOPE,
    NETWORK,
    UNKNOWN,
}
