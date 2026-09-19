package blue.catbird

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.feature.chat.DirectRequestPanel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Local production-component rendering and SQLCipher evidence; no server or crypto claim. */
@RunWith(AndroidJUnit4::class)
class EncryptedRequestValidationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pendingIntroductionRendersWithoutOrdinaryMessageActions() {
        var accepts = 0
        val request = DirectRequestEntity("did:plc:fixture", "conversation", "first-message",
            "INCOMING_PENDING", "READY", "Can you send me the photos from yesterday?",
            null, null, false, true, true, true, false, false, false, 1, 1, 1)
        compose.setContent {
            MaterialTheme {
                DirectRequestPanel(request, true, false, true, { accepts++ }, {}, {})
            }
        }
        compose.onNodeWithTag("encrypted-request-introduction").assertTextEquals(request.previewText!!)
        compose.onNodeWithTag("accept-encrypted-request").assertIsEnabled()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithContentDescription("Send message").assertDoesNotExist()
        capture("pending-request")
        compose.onNodeWithTag("accept-encrypted-request").performClick()
        assertEquals(1, accepts)
        // Invoking the host callback alone cannot promote consent or render a composer.
        compose.onNodeWithTag("encrypted-request-introduction").assertExists()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test fun unavailableDeviceKeepsConsentActionsAndExplainsMissingContent() {
        val request = DirectRequestEntity("did:plc:fixture", "conversation", "first-message",
            "INCOMING_PENDING", "UNAVAILABLE", null, "DeviceNotAddressed", null, false,
            false, true, true, false, false, false, 1, 1, 1)
        compose.setContent { MaterialTheme { DirectRequestPanel(request, true, false, true, {}, {}, {}) } }
        compose.onNodeWithText("This device was not included when the first message was sent.").assertExists()
        compose.onNodeWithTag("accept-encrypted-request").assertIsEnabled()
        capture("unavailable-request")
    }

    @Test fun packagedNativePairLoadsAndValidatesUniffiChecksumsOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val path = File(context.filesDir, "t10-native/${UUID.randomUUID()}.db")
        path.parentFile!!.mkdirs()
        val key = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
        val keychain = object : blue.catbird.mls.KeychainAccess {
            private val values = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
            override suspend fun read(key: String): ByteArray? = values[key]?.copyOf()
            override suspend fun write(key: String, value: ByteArray) { values[key] = value.copyOf() }
            override suspend fun delete(key: String) { values.remove(key) }
        }
        // This performs the generated library's complete runtime checksum gate.
        blue.catbird.mls.MlsContext(path.absolutePath, blue.catbird.mls.MLSBlobCrypto.bytesToHex(key), keychain).use { }
        assertTrue(path.isFile)
    }

    @Test fun nativeSqlCipherPreservesFrozenDraftAcrossReopenAndSeparatesAccounts() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = "did:plc:${UUID.randomUUID()}"
        val other = "did:plc:${UUID.randomUUID()}"
        val text = "T10-private-introduction-${UUID.randomUUID()}"
        var db = MLSDatabase.create(context, owner)
        val path = context.getDatabasePath(db.openHelper.databaseName!!)
        try {
            db.directRequestDao().insertDraft(DirectRequestDraftEntity(owner, "retained-draft", other,
                text, updatedAtMs = 1))
            db.directRequestDao().updateOutcome(owner, "retained-draft", "unknown", "retained-request", null, null, null, 2)
            assertEquals(0, db.directRequestDao().editDraft(owner, "retained-draft", "replacement", 3))
            MLSDatabase.close(owner)
            val disk = path.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(disk.contains(text))
            assertFalse(disk.startsWith("SQLite format 3"))
            db = MLSDatabase.create(context, owner)
            assertEquals(text, db.directRequestDao().draft(owner, "retained-draft")?.text)
            assertEquals("retained-request", db.directRequestDao().draft(owner, "retained-draft")?.requestID)
            assertNull(MLSDatabase.create(context, other).directRequestDao().draft(other, "retained-draft"))
        } finally { MLSDatabase.close(owner); MLSDatabase.close(other) }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "t10-evidence/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
