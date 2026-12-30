package blue.catbird.data.account

import blue.catbird.data.auth.sendAs
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.ComAtprotoIdentityResolveHandleParameters
import blue.catbird.petrel.generated.ComAtprotoIdentityUpdateHandleInput
import blue.catbird.petrel.generated.ComAtprotoServerConfirmEmailInput
import blue.catbird.petrel.generated.ComAtprotoServerDeactivateAccountInput
import blue.catbird.petrel.generated.ComAtprotoServerDeleteAccountInput
import blue.catbird.petrel.generated.ComAtprotoServerDescribeServerOutput
import blue.catbird.petrel.generated.ComAtprotoServerRequestPasswordResetInput
import blue.catbird.petrel.generated.ComAtprotoServerResetPasswordInput
import blue.catbird.petrel.generated.ComAtprotoServerUpdateEmailInput
import blue.catbird.petrel.generated.ComAtprotoSyncGetRepoParameters
import blue.catbird.petrel.generated.confirmEmail
import blue.catbird.petrel.generated.deactivateAccount
import blue.catbird.petrel.generated.deleteAccount
import blue.catbird.petrel.generated.describeServer
import blue.catbird.petrel.generated.getRepo
import blue.catbird.petrel.generated.getSession
import blue.catbird.petrel.generated.requestAccountDelete
import blue.catbird.petrel.generated.requestEmailConfirmation
import blue.catbird.petrel.generated.requestEmailUpdate
import blue.catbird.petrel.generated.requestPasswordReset
import blue.catbird.petrel.generated.resetPassword
import blue.catbird.petrel.generated.resolveHandle
import blue.catbird.petrel.generated.updateEmail
import blue.catbird.petrel.generated.updateHandle
import blue.catbird.petrel.network.ATProtoResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountRepository @Inject constructor(
    private val client: ATProtoClient,
) {
    private val _accountInfo = MutableStateFlow<AccountInfo?>(null)
    val accountInfo: StateFlow<AccountInfo?> = _accountInfo.asStateFlow()

    suspend fun refreshSessionInfo(): AccountResult<AccountInfo> {
        val result = runAccountCall { client.com.atproto.server.getSession() }
        return when (result) {
            is AccountResult.Success -> {
                val output = result.value
                val info = AccountInfo(
                    did = output.did.toString(),
                    handle = output.handle.toString(),
                    email = output.email,
                    emailConfirmed = output.emailConfirmed ?: false,
                    emailAuthFactor = output.emailAuthFactor ?: false,
                )
                _accountInfo.value = info
                AccountResult.Success(info)
            }
            is AccountResult.Failure -> result
        }
    }

    suspend fun requestEmailConfirmation(): AccountResult<Unit> = runAccountCall {
        client.com.atproto.server.requestEmailConfirmation()
    }

    suspend fun confirmEmail(email: String, token: String): AccountResult<Unit> = runAccountCall {
        client.com.atproto.server.confirmEmail(
            ComAtprotoServerConfirmEmailInput(
                email = email.trim(),
                token = token.trim(),
            )
        )
    }

    suspend fun requestEmailUpdate(): AccountResult<Boolean> {
        val result = runAccountCall { client.com.atproto.server.requestEmailUpdate() }
        return when (result) {
            is AccountResult.Success -> AccountResult.Success(result.value.tokenRequired)
            is AccountResult.Failure -> result
        }
    }

    suspend fun updateEmail(
        email: String,
        token: String? = null,
        emailAuthFactor: Boolean? = null,
    ): AccountResult<Unit> = runAccountCall {
        client.com.atproto.server.updateEmail(
            ComAtprotoServerUpdateEmailInput(
                email = email.trim(),
                token = token?.trim()?.ifBlank { null },
                emailAuthFactor = emailAuthFactor,
            )
        )
    }

    suspend fun requestPasswordReset(email: String): AccountResult<Unit> = runAccountCall {
        client.com.atproto.server.requestPasswordReset(
            ComAtprotoServerRequestPasswordResetInput(email = email.trim())
        )
    }

    suspend fun resetPassword(token: String, newPassword: String): AccountResult<Unit> = runAccountCall {
        client.com.atproto.server.resetPassword(
            ComAtprotoServerResetPasswordInput(
                token = token.trim(),
                password = newPassword,
            )
        )
    }

    suspend fun describeServer(): AccountResult<ComAtprotoServerDescribeServerOutput> = runAccountCall {
        client.com.atproto.server.describeServer()
    }

    suspend fun resolveHandleToDid(handle: String): AccountResult<String> {
        val result = runAccountCall {
            client.com.atproto.identity.resolveHandle(
                ComAtprotoIdentityResolveHandleParameters(handle = Handle(handle.trim()))
            )
        }
        return when (result) {
            is AccountResult.Success -> AccountResult.Success(result.value.did.toString())
            is AccountResult.Failure -> result
        }
    }

    suspend fun updateHandle(handle: String): AccountResult<Unit> = runAccountCall {
        client.com.atproto.identity.updateHandle(
            ComAtprotoIdentityUpdateHandleInput(handle = Handle(handle.trim()))
        )
    }

    /** The server emails the account that authorizes this request. Keep it bound to the dialog. */
    suspend fun requestAccountDelete(did: String): AccountResult<Unit> =
        runAccountCall {
            client.sendAs(did) {
                client.com.atproto.server
                    .requestAccountDelete()
            }
        }

    suspend fun deleteAccount(
        did: String,
        password: String,
        token: String,
    ): AccountResult<Unit> =
        runAccountCall {
            client.com.atproto.server.deleteAccount(
                ComAtprotoServerDeleteAccountInput(
                    did = DID.parse(did.trim()),
                    password = password,
                    token = token.trim(),
                ),
            )
        }

    /**
     * Deactivates [did]. The request names nobody in its body: the server deactivates whichever
     * account the request is authorised as. It is therefore sent as [did] ([sendAs]) and never
     * as "whoever the shared client is right now".
     */
    suspend fun deactivateAccount(did: String): AccountResult<Unit> =
        runAccountCall {
            client.sendAs(did) {
                client.com.atproto.server.deactivateAccount(
                    ComAtprotoServerDeactivateAccountInput(),
                )
            }
        }

    suspend fun downloadRepoCar(did: String): AccountResult<ByteArray> {
        val result =
            runAccountCall {
                client.com.atproto.sync.getRepo(
                    ComAtprotoSyncGetRepoParameters(did = DID.parse(did.trim())),
                )
            }
        return when (result) {
            is AccountResult.Success -> AccountResult.Success(result.value.data)
            is AccountResult.Failure -> result
        }
    }

    private inline fun <reified T> runAccountCall(block: () -> ATProtoResponse<T>): AccountResult<T> =
        try {
            val response = block()
            if (response.responseCode in 200..299 && response.data != null) {
                AccountResult.Success(response.data!!)
            } else if (response.responseCode in 200..299 && response.data == null && Unit is T) {
                @Suppress("UNCHECKED_CAST")
                AccountResult.Success(Unit as T)
            } else {
                AccountResult.Failure(mapError(response), response.errorBody)
            }
        } catch (e: IOException) {
            Timber.w(e, "Account call network error")
            AccountResult.Failure(AccountError.NETWORK, e.message)
        } catch (e: Exception) {
            Timber.e(e, "Account call unexpected error")
            AccountResult.Failure(AccountError.UNKNOWN, e.message)
        }

    private fun <T> mapError(response: ATProtoResponse<T>): AccountError {
        if (response.responseCode == 429) return AccountError.RATE_LIMITED
        if (response.responseCode == 0) return AccountError.NETWORK

        val body = response.errorBody.orEmpty()
        return when {
            body.contains("Handle already taken", ignoreCase = true) ||
                body.contains("HandleTaken", ignoreCase = true) -> AccountError.HANDLE_TAKEN
            body.contains("Reserved handle", ignoreCase = true) ||
                body.contains("HandleReserved", ignoreCase = true) -> AccountError.HANDLE_RESERVED
            body.contains("Handle too long", ignoreCase = true) ||
                body.contains("HandleTooLong", ignoreCase = true) -> AccountError.HANDLE_TOO_LONG
            body.contains("Input/handle must be a valid handle", ignoreCase = true) ||
                body.contains("InvalidHandle", ignoreCase = true) -> AccountError.HANDLE_INVALID
            body.contains("Rate Limit Exceeded", ignoreCase = true) ||
                body.contains("RateLimitExceeded", ignoreCase = true) -> AccountError.RATE_LIMITED
            body.contains("InvalidToken", ignoreCase = true) ||
                body.contains("ExpiredToken", ignoreCase = true) ||
                body.contains("invalid token", ignoreCase = true) ||
                body.contains("TokenRequired", ignoreCase = true) -> AccountError.INVALID_TOKEN
            body.contains("Bad token scope", ignoreCase = true) -> AccountError.BAD_TOKEN_SCOPE
            else -> AccountError.UNKNOWN
        }
    }
}
