package blue.catbird

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.MlsSdkManagerEntryPoint
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.LiveValidationEntryPoint
import blue.catbird.mls.AndroidKeyStoreBridge
import blue.catbird.mls.accountDidHashHex
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URI
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The host runs seed on the archived APK, then installs the updated APK with adb install -r.
 * This represents the numeric sequence stored by native 22cabc25 in an account's real database. */
@RunWith(AndroidJUnit4::class)
class LegacyAccountDeletionUpgradeTest {
    @Test
    fun previouslyAppliedMarkerSurvivesPackageUpdate() = runBlocking {
        val registry = InstrumentationRegistry.getInstrumentation()
        val context = registry.targetContext
        val args = InstrumentationRegistry.getArguments()
        val mode = args.getString("legacyMarkerMode")
        assumeTrue("Requires an isolated retained-data update", mode in listOf("seed", "verify"))
        check(BuildConfig.DEBUG && URI(BuildConfig.CATBIRD_GATEWAY_URL).host.endsWith(".request-fixture.catbird.blue"))
        val input = File(context.filesDir, "chat-fixture-session.json")
        val fixture = JSONObject(input.readText())
        check(input.delete())
        val did = fixture.getString("did")
        check(did.startsWith("did:web:carol-") && did.endsWith(".request-fixture.catbird.blue"))
        val store = AndroidGatewaySessionStore(context)
        val token = fixture.getString("session")
        store.saveSession(did, token)
        store.setCurrentDid(did)
        SessionManager(context).saveGatewaySession(did, token, fixture.getString("handle"))
        SettingsRepository(context).mlsChatEnabled = true
        val auth = EntryPointAccessors.fromApplication(context, LiveValidationEntryPoint::class.java).authRepository()
        auth.restoreSession()
        assertEquals(AuthState.Authenticated(did), auth.authState.value)
        val manager = EntryPointAccessors.fromApplication(context, MlsSdkManagerEntryPoint::class.java).mlsSdkManager()
        val client = checkNotNull(manager.clientOrNull())
        val conversation = UUID.fromString(args.getString("conversation")).toString()
        val peer = checkNotNull(args.getString("peer"))
        check(peer.endsWith(".request-fixture.catbird.blue") && peer != did)
        check(client.listMessages(conversation, null, 1u).isEmpty())
        val key = "native.account_deleted:$conversation:$peer"
        val ownerHash = accountDidHashHex(did)
        val path = File(manager.storageRootPath(), "catbird-mls/$ownerHash.db")
        check(path.isFile)
        val rawKey = AndroidKeyStoreBridge(context).loadDbKey(ownerHash)
        val evidence = File(context.filesDir, "legacy-marker-basis.json")
        val receipt = JSONObject()
        try {
            openAccountDatabase(path, rawKey).use { db ->
                if (mode == "seed") {
                    db.execSQL("INSERT INTO labyrinth_state(state_key,value_bytes,updated_at_ms) VALUES(?,?,?)",
                        arrayOf(key, "40".encodeToByteArray(), System.currentTimeMillis()))
                }
                db.rawQuery("SELECT value_bytes, updated_at_ms FROM labyrinth_state WHERE state_key = ?",
                    arrayOf(key)).use { cursor ->
                    check(cursor.moveToFirst())
                    assertEquals("40", cursor.getBlob(0).decodeToString())
                    receipt.put("updatedAtMs", cursor.getLong(1))
                    check(!cursor.moveToNext())
                }
            }
        } finally {
            rawKey.fill(0)
        }
        @Suppress("DEPRECATION")
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        receipt.put("account", did).put("device", checkNotNull(manager.peekCurrentDeviceId(did)))
            .put("conversation", conversation).put("deletedActor", peer).put("sequence", 40)
            .put("firstInstallTime", packageInfo.firstInstallTime)
        if (mode == "seed") {
            evidence.writeText(receipt.toString())
        } else {
            val prior = JSONObject(evidence.readText())
            for (field in receipt.keys()) assertEquals(prior.get(field), receipt.get(field))
        }
        receipt.put("mode", mode).put("lastUpdateTime", packageInfo.lastUpdateTime)
        File(context.filesDir, "legacy-marker-result.json").writeText(receipt.toString())
        Unit
    }

    private fun openAccountDatabase(path: File, rawKey: ByteArray): SQLiteDatabase {
        System.loadLibrary("sqlcipher")
        val hkdf = Mac.getInstance("HmacSHA256")
        hkdf.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = hkdf.doFinal(rawKey)
        hkdf.init(SecretKeySpec(prk, "HmacSHA256"))
        val salt = hkdf.doFinal("catbird-mls-sqlcipher-salt-v1".encodeToByteArray() + 1.toByte())
        val keySpec = "x'" + (rawKey + salt.copyOf(16)).joinToString("") { "%02x".format(it) } + "'"
        prk.fill(0)
        salt.fill(0)
        val hook = object : SQLiteDatabaseHook {
            override fun preKey(connection: SQLiteConnection) = Unit
            override fun postKey(connection: SQLiteConnection) {
                connection.execute("PRAGMA cipher_plaintext_header_size=32", null, null)
            }
        }
        return SQLiteDatabase.openDatabase(path.absolutePath, keySpec, null, SQLiteDatabase.OPEN_READWRITE, hook)
    }
}
