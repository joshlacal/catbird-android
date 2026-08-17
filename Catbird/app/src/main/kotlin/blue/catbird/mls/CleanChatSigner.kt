package blue.catbird.mls

import java.security.MessageDigest
import java.util.Base64

/**
 * Platform-side signer policy for the generated clean-chat callback.
 *
 * The private signer is supplied as a closure backed by the live Rust
 * [MlsContext]. This helper only returns public material and an atomic binding
 * snapshot, so a legacy `getSigningKey` value can never accidentally cross FFI.
 */
internal fun buildCleanChatSigningAuthority(
    authenticatedDid: String?,
    userDid: String,
    transcript: ByteArray,
    keyId: String,
    binding: DeviceAuthBindingStatus?,
    authGeneration: Long?,
    publicKey: ByteArray?,
    sign: (String, ByteArray) -> ByteArray,
): blue.catbird.mls.CleanChatSigningAuthorityFfi? {
    if (authenticatedDid != userDid) return null
    val authorityBinding = binding ?: return null
    val jkt = authorityBinding.dpopJkt?.takeIf { it.isNotBlank() } ?: return null
    val generation = authGeneration?.takeIf { it > 0L } ?: return null
    val public = publicKey ?: return null
    if (public.size != 32 || deriveCleanChatKeyId(public) != keyId) return null
    val signature = runCatching { sign(userDid, transcript) }.getOrNull() ?: return null
    if (signature.size != 64) return null
    return blue.catbird.mls.CleanChatSigningAuthorityFfi(
        publicKey = public,
        signature = signature,
        deviceId = authorityBinding.deviceId,
        dpopJkt = jkt,
        authGeneration = generation,
    )
}

private fun deriveCleanChatKeyId(publicKey: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(
        MessageDigest.getInstance("SHA-256").digest(publicKey),
    )
