@file:Suppress("DEPRECATION")

package blue.catbird.data.auth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.security.GeneralSecurityException

/**
 * Temporary Phase 1 one-shot reader for migrating pre-upgrade auth sessions
 * from deprecated `androidx.security:security-crypto` (`EncryptedSharedPreferences`)
 * into [AndroidKeyStoreEncryptedStore].
 *
 * Phase 2 cleanup (after active installs pass the migration window): delete this
 * file, drop `legacyEncryptedPrefsName` wiring from [AndroidGatewaySessionStore]
 * and [SessionManager], and remove `libs.androidx.security.crypto` from
 * `Catbird/app/build.gradle.kts` and `Catbird/gradle/libs.versions.toml`.
 */
internal object LegacyEncryptedPrefsMigrator {

    fun legacyPrefsFileExists(context: Context, fileName: String): Boolean {
        val dataDir = context.applicationInfo?.dataDir ?: return false
        val prefsFile = File(File(dataDir, "shared_prefs"), "$fileName.xml")
        return prefsFile.isFile && prefsFile.length() > 0L
    }

    fun readAllStringEntries(context: Context, fileName: String): Map<String, String> {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val legacyPrefs = EncryptedSharedPreferences.create(
            context,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
        val result = LinkedHashMap<String, String>()
        for ((key, value) in legacyPrefs.all) {
            if (value is String) {
                result[key] = value
            }
        }
        return result
    }

    fun isCorruptedLegacyPrefsError(err: Throwable): Boolean {
        var cur: Throwable? = err
        while (cur != null) {
            if (cur is GeneralSecurityException ||
                cur is SecurityException ||
                cur is IllegalArgumentException ||
                cur.javaClass.simpleName == "InvalidProtocolBufferException"
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }
}
