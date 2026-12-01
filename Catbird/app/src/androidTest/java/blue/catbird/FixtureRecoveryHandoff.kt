package blue.catbird

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/** Transfers a fixture recovery code between two clean app sandboxes. Only ciphertext and the
 * recipient's public key cross the host. Android Keystore retains the recipient's private key. */
internal object FixtureRecoveryHandoff {
    private const val ALIAS = "federated-chat-fixture-recipient"
    private const val CIPHER = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
    private const val PUBLIC_KEY = "chat-fixture-recipient.der"
    private const val ENVELOPE = "chat-fixture-encrypted-code"

    fun createRecipient(files: File) {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
        generator.initialize(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .build(),
        )
        File(files, PUBLIC_KEY).writeBytes(generator.generateKeyPair().public.encoded)
    }

    fun wrap(files: File, code: String) {
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(File(files, PUBLIC_KEY).readBytes()),
        )
        val cipher = Cipher.getInstance(CIPHER)
        // Android Keystore uses SHA-1 for OAEP's mask generation function.
        val spec = javax.crypto.spec.OAEPParameterSpec("SHA-256", "MGF1",
            java.security.spec.MGF1ParameterSpec.SHA1, javax.crypto.spec.PSource.PSpecified.DEFAULT)
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, spec)
        File(files, ENVELOPE).writeBytes(cipher.doFinal(code.encodeToByteArray()))
    }

    fun unwrap(files: File): String {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, store.getKey(ALIAS, null))
        return cipher.doFinal(File(files, ENVELOPE).readBytes()).decodeToString()
    }
}
