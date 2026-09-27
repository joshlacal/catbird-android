package blue.catbird.mls

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.EncryptedRequestRuntimeEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import blue.catbird.MainActivity
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.auth.AuthState
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.services.notifications.EncryptedRequestPush
import blue.catbird.services.notifications.MLSNotificationHandler
import blue.catbird.services.notifications.NotificationHelper
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class C32AndroidNotificationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val notificationManager get() = context.getSystemService(NotificationManager::class.java)

    companion object {
        const val TEST_PREVIEW_TEXT = "Encrypted introduction: Catbird MLS request preview"
    }

    private val fixtureAccounts: List<JSONObject> by lazy {
        val accounts = JSONObject(File(context.filesDir, "request-fixture/sessions.json").readText())
            .getJSONArray("accounts")
        (0 until accounts.length()).map { accounts.getJSONObject(it) }
    }
    private val fixtureAlice get() = fixtureAccounts.first { it.getString("label") == "alice" }
    private val fixtureBob get() = fixtureAccounts.first { it.getString("label") == "bob" }
    private val aliceDid get() = fixtureAlice.getString("did")
    private val testDid get() = fixtureBob.getString("did")
    private val aliceSessionId get() = fixtureAlice.getString("session")
    private val gatewaySessionId get() = fixtureBob.getString("session")
    private val testAccountHash get() = MessageDigest.getInstance("SHA-256")
        .digest(testDid.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private lateinit var sessionManager: SessionManager
    private lateinit var databaseProvider: DatabaseProvider
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var handler: MLSNotificationHandler

    @Before
    fun setUp() {
        NotificationHelper.createNotificationChannels(context)
        notificationManager.cancelAll()

        sessionManager = SessionManager(context)
        sessionManager.saveGatewaySession(testDid, gatewaySessionId, "bob.test")

        settingsRepository = SettingsRepository(context)
        settingsRepository.notifyDirectMessages = true

        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        databaseProvider = entry.databases()

        handler = MLSNotificationHandler()
        handler.attachForTesting(context, sessionManager, databaseProvider, settingsRepository)

        runBlocking(Dispatchers.IO) {
            entry.gatewayStore().saveSession(testDid, gatewaySessionId)
            entry.accounts().upsertAccount(testDid, "bob.test", null)
            entry.accounts().refresh()
            entry.auth().switchAccount(testDid).getOrThrow()
        }
    }

    @After
    fun tearDown() {
        notificationManager.cancelAll()
        sessionManager.clearSession()
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        runBlocking(Dispatchers.IO) {
            entry.gatewayStore().deleteSession(testDid)
            entry.accounts().removeAccount(testDid)
            entry.accounts().refresh()
        }
    }

    private fun buildFcmRemoteMessage(data: Map<String, String>): RemoteMessage {
        val builder = RemoteMessage.Builder("sender@catbird.blue")
        for ((k, v) in data) {
            builder.addData(k, v)
        }
        return builder.build()
    }

    private fun makeValidPushPayload(
        convoId: String,
        msgId: String,
        eventId: String,
        accountHash: String = testAccountHash,
        reqId: String = UUID.randomUUID().toString()
    ): Map<String, String> {
        return mapOf(
            "type" to "mls_message_request",
            "protocol_version" to "2",
            "request_id" to reqId,
            "convo_id" to convoId,
            "message_id" to msgId,
            "event_id" to eventId,
            "recipient_account" to accountHash
        )
    }

    private fun insertRoomRequest(
        convoId: String,
        firstMsgId: String,
        consent: String,
        previewText: String?,
        canPreview: Boolean = true,
        updatedAtMs: Long = System.currentTimeMillis(),
        ownerDid: String = testDid
    ) = runBlocking {
        val db = databaseProvider.getDatabase(ownerDid)
        db.directRequestDao().putView(
            DirectRequestEntity(
                ownerUserDID = ownerDid,
                conversationID = convoId,
                firstMessageID = firstMsgId,
                consent = consent,
                crypto = "READY",
                previewText = previewText,
                unavailableCode = null,
                invitationJSON = null,
                isOwnIntroduction = false,
                canPreview = canPreview,
                canAccept = consent != "CLOSED",
                canClose = consent != "CLOSED",
                canSend = false,
                canEmitReceipts = false,
                canAdminister = false,
                generation = 1L,
                stateVersion = 1L,
                updatedAtMs = updatedAtMs
            )
        )
    }

    private fun waitForNotification(notifId: Int, timeoutMs: Long = 5000): android.service.notification.StatusBarNotification? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val notif = notificationManager.activeNotifications.firstOrNull { it.id == notifId }
            if (notif != null) return notif
            Thread.sleep(100)
        }
        return notificationManager.activeNotifications.firstOrNull { it.id == notifId }
    }

    @Test
    fun testClause8_PayloadValidation() {
        val validConvoId = UUID.randomUUID().toString()
        val validReqId = UUID.randomUUID().toString()
        val validMsgId = UUID.randomUUID().toString()
        val validEventId = UUID.randomUUID().toString()

        val validMap = makeValidPushPayload(
            convoId = validConvoId,
            msgId = validMsgId,
            eventId = validEventId,
            accountHash = testAccountHash,
            reqId = validReqId
        )

        // 1. Valid payload parses
        val parsed = EncryptedRequestPush.parse(validMap)
        assertNotNull("Valid 7-field payload must parse", parsed)
        assertEquals(validReqId, parsed!!.requestId)
        assertEquals(validConvoId, parsed.conversationId)
        assertEquals(validMsgId, parsed.messageId)
        assertEquals(validEventId, parsed.eventId)
        assertEquals(testAccountHash, parsed.recipientAccount)
        assertTrue("Must match recipient DID", parsed.belongsTo(testDid))
        assertFalse("Must reject foreign DID", parsed.belongsTo("did:web:foreign.test"))

        // 2. Reject protocol_version != "2"
        assertNull("Must reject protocol_version 1", EncryptedRequestPush.parse(validMap + ("protocol_version" to "1")))
        assertNull("Must reject missing protocol_version", EncryptedRequestPush.parse(validMap - "protocol_version"))

        // 3. Reject invalid type
        assertNull("Must reject non-request type", EncryptedRequestPush.parse(validMap + ("type" to "mls_message")))

        // 4. Reject malformed UUIDs
        assertNull("Must reject non-UUID request_id", EncryptedRequestPush.parse(validMap + ("request_id" to "not-a-uuid")))
        assertNull("Must reject non-UUID convo_id", EncryptedRequestPush.parse(validMap + ("convo_id" to "not-a-uuid")))
        assertNull("Must reject non-UUID message_id", EncryptedRequestPush.parse(validMap + ("message_id" to "not-a-uuid")))
        assertNull("Must reject non-UUID event_id", EncryptedRequestPush.parse(validMap + ("event_id" to "not-a-uuid")))

        // 5. Reject malformed recipient_account
        assertNull("Must reject short account hash", EncryptedRequestPush.parse(validMap + ("recipient_account" to "abc123")))
        assertNull("Must reject uppercase account hash", EncryptedRequestPush.parse(validMap + ("recipient_account" to testAccountHash.uppercase())))
    }

    @Test
    fun testClause8_ClosedRequestSuppression_WithCounterfactual() {
        val convoId = UUID.randomUUID().toString()
        val msgId = UUID.randomUUID().toString()
        val eventId = UUID.randomUUID().toString()
        val notifId = (testAccountHash + eventId).hashCode()

        // 1. Seed Room state with CLOSED consent
        insertRoomRequest(convoId, msgId, consent = "CLOSED", previewText = TEST_PREVIEW_TEXT)

        // 2. Drive the REAL MLSNotificationHandler.onMessageReceived with FCM RemoteMessage
        val payload = makeValidPushPayload(convoId, msgId, eventId)
        val remoteMessage = buildFcmRemoteMessage(payload)
        handler.onMessageReceived(remoteMessage)

        // 3. Assert CLOSED consent suppresses notification display
        val activeAfterClosed = notificationManager.activeNotifications
        val closedNotif = activeAfterClosed.firstOrNull { it.id == notifId }
        assertNull("CLOSED consent request MUST suppress notification", closedNotif)

        // 4. Counterfactual: flip consent to PENDING in Room; the exact same FCM message now posts
        insertRoomRequest(convoId, msgId, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT)
        handler.onMessageReceived(remoteMessage)

        val pendingNotif = waitForNotification(notifId)
        assertNotNull("Counterfactual: when consent is not CLOSED, notification MUST be posted", pendingNotif)
    }

    @Test
    fun testClause8_CacheMissGenericNotification_WithCounterfactual() {
        val convoId = UUID.randomUUID().toString()
        val msgId = UUID.randomUUID().toString()
        val eventId = UUID.randomUUID().toString()
        val notifId = (testAccountHash + eventId).hashCode()

        // Ensure cache miss: no Room row exists for convoId
        val payload = makeValidPushPayload(convoId, msgId, eventId)
        val remoteMessage = buildFcmRemoteMessage(payload)

        // Drive the REAL MLSNotificationHandler.onMessageReceived
        handler.onMessageReceived(remoteMessage)

        // Assert generic notification is posted
        val notif = waitForNotification(notifId)
        assertNotNull("Notification must be posted on cache miss", notif)

        val extras = notif!!.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        assertEquals("Title must be exact 'New encrypted message request'",
            "New encrypted message request", title)

        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        assertEquals("Text on cache miss must be generic call-to-action with no plaintext",
            "Open Catbird to view the request.", text)

        // Message actions MUST be suppressed (no inline reply, no mark-read)
        val actions = notif.notification.actions
        assertTrue("Notification actions must be empty or null for unaccepted request",
            actions == null || actions.isEmpty())

        // Content intent extras must carry conversationId and ACCOUNT_EXTRA
        assertEquals(convoId, extras.getString("conversationId"))
        assertEquals(testAccountHash, extras.getString(EncryptedRequestPush.ACCOUNT_EXTRA))

        // Counterfactual: mismatched recipient account fails closed with zero notifications
        notificationManager.cancelAll()
        val foreignHash = MessageDigest.getInstance("SHA-256")
            .digest("did:web:attacker.catbird.blue".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val mismatchedPayload = makeValidPushPayload(convoId, msgId, UUID.randomUUID().toString(), accountHash = foreignHash)
        handler.onMessageReceived(buildFcmRemoteMessage(mismatchedPayload))
        val activeAfterMismatch = notificationManager.activeNotifications
        assertTrue("Counterfactual: mismatched recipient account must post zero notifications",
            activeAfterMismatch.isEmpty())
    }

    @Test
    fun testClause8_CacheHitShowsPreview_WithCounterfactual() {
        val convoId = UUID.randomUUID().toString()
        val msgId = UUID.randomUUID().toString()
        val eventId = UUID.randomUUID().toString()
        val notifId = (testAccountHash + eventId).hashCode()

        // 1. Seed Room with INCOMING_PENDING request having decrypted previewText and canPreview=true
        insertRoomRequest(convoId, msgId, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT, canPreview = true)

        // Drive REAL MLSNotificationHandler.onMessageReceived
        val payload = makeValidPushPayload(convoId, msgId, eventId)
        val remoteMessage = buildFcmRemoteMessage(payload)
        handler.onMessageReceived(remoteMessage)

        val notif = waitForNotification(notifId)
        assertNotNull("Notification must be posted on cache hit", notif)

        val extras = notif!!.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        assertEquals("Title must be exact 'New encrypted message request'",
            "New encrypted message request", title)

        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        assertEquals("Text on cache hit must display the preview text from Room cache",
            TEST_PREVIEW_TEXT, text)

        val actions = notif.notification.actions
        assertTrue("Actions must be suppressed on request preview notification",
            actions == null || actions.isEmpty())

        // Counterfactual 1: consent == ACCEPTED (already accepted) -> falls back to generic text
        notificationManager.cancelAll()
        val convoAcc = UUID.randomUUID().toString()
        val eventAcc = UUID.randomUUID().toString()
        insertRoomRequest(convoAcc, msgId, consent = "ACCEPTED", previewText = TEST_PREVIEW_TEXT, canPreview = true)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoAcc, msgId, eventAcc)))
        val notifAcc = waitForNotification((testAccountHash + eventAcc).hashCode())
        assertNotNull("Notification must post when consent=ACCEPTED", notifAcc)
        assertEquals("Counterfactual: consent=ACCEPTED must fall back to generic text",
            "Open Catbird to view the request.", notifAcc!!.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Counterfactual 2: message_id mismatch (pushed messageId != firstMessageID) -> falls back to generic text
        notificationManager.cancelAll()
        val convoMismatchMsg = UUID.randomUUID().toString()
        val eventMismatchMsg = UUID.randomUUID().toString()
        insertRoomRequest(convoMismatchMsg, msgId, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT, canPreview = true)
        val differentMsgId = UUID.randomUUID().toString()
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoMismatchMsg, differentMsgId, eventMismatchMsg)))
        val notifMismatchMsg = waitForNotification((testAccountHash + eventMismatchMsg).hashCode())
        assertNotNull("Notification must post when messageId mismatches", notifMismatchMsg)
        assertEquals("Counterfactual: message_id mismatch must fall back to generic text",
            "Open Catbird to view the request.", notifMismatchMsg!!.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Counterfactual 3: Rust capability canPreview=false -> falls back to generic text
        notificationManager.cancelAll()
        val convoNoCap = UUID.randomUUID().toString()
        val eventNoCap = UUID.randomUUID().toString()
        insertRoomRequest(convoNoCap, msgId, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT, canPreview = false)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoNoCap, msgId, eventNoCap)))
        val notifNoCap = waitForNotification((testAccountHash + eventNoCap).hashCode())
        assertNotNull("Notification must post when canPreview=false", notifNoCap)
        assertEquals("Counterfactual: canPreview=false must fall back to generic text",
            "Open Catbird to view the request.", notifNoCap!!.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Counterfactual 4: expired display cache (>300s) -> falls back to generic text
        notificationManager.cancelAll()
        val convoExpired = UUID.randomUUID().toString()
        val eventExpired = UUID.randomUUID().toString()
        val tenMinutesAgo = System.currentTimeMillis() - 600_000L
        insertRoomRequest(convoExpired, msgId, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT, canPreview = true, updatedAtMs = tenMinutesAgo)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoExpired, msgId, eventExpired)))
        val notifExpired = waitForNotification((testAccountHash + eventExpired).hashCode())
        assertNotNull("Notification must post when cache expired", notifExpired)
        assertEquals("Counterfactual: expired cache must fall back to generic text",
            "Open Catbird to view the request.", notifExpired!!.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Counterfactual 5: if previewText in Room is null/blank, it falls back to generic text
        notificationManager.cancelAll()
        val convoNull = UUID.randomUUID().toString()
        val eventNull = UUID.randomUUID().toString()
        insertRoomRequest(convoNull, msgId, consent = "INCOMING_PENDING", previewText = null)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoNull, msgId, eventNull)))
        val notifNull = waitForNotification((testAccountHash + eventNull).hashCode())
        assertNotNull("Counterfactual notification must be posted for null preview", notifNull)
        assertEquals("Counterfactual: null previewText must fall back to generic call-to-action",
            "Open Catbird to view the request.", notifNull!!.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Counterfactual 6: multi-account resolution resolves background local account
        notificationManager.cancelAll()
        val secondDid = "did:web:alice-c32.request-fixture.catbird.blue"
        val secondHash = MessageDigest.getInstance("SHA-256")
            .digest(secondDid.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        sessionManager.setAccountMetadata(secondDid, "alice.test", null)
        val convoSecond = UUID.randomUUID().toString()
        val eventSecond = UUID.randomUUID().toString()
        val msgSecond = UUID.randomUUID().toString()
        insertRoomRequest(convoSecond, msgSecond, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT, canPreview = true, ownerDid = secondDid)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoSecond, msgSecond, eventSecond, accountHash = secondHash)))
        val notifSecond = waitForNotification((secondHash + eventSecond).hashCode())
        assertNotNull("Notification must post for background local account", notifSecond)
        assertEquals("Background local account must display preview text",
            TEST_PREVIEW_TEXT, notifSecond!!.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        sessionManager.removeAccountMetadata(secondDid)
    }

    @Test
    fun testClause9_OpenToDecryptIntent_WithCounterfactual() {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, EncryptedRequestRuntimeEntryPoint::class.java)
        val introduction = "Android C32 encrypted introduction ${UUID.randomUUID()}"

        val sent = runBlocking(Dispatchers.IO) {
            withTimeout(600_000) {
                entry.gatewayStore().saveSession(aliceDid, aliceSessionId)
                entry.accounts().upsertAccount(aliceDid, "alice.test", null)
                entry.accounts().refresh()

                suspend fun activate(did: String) {
                    entry.auth().switchAccount(did).getOrThrow()
                    assertEquals(AuthState.Authenticated(did), entry.auth().authState.value)
                    assertEquals(did, entry.accounts().currentDid.value)
                    entry.mls().ensureContext(did)
                    entry.binding().bind(did)
                }

                activate(aliceDid)
                entry.requests().setDeliveryEnabled(true, aliceDid)
                activate(testDid)
                entry.requests().setDeliveryEnabled(true, testDid)
                activate(aliceDid)
                val draft = entry.requests().createDraft(testDid, expectedOwner = aliceDid)
                entry.requests().editDraft(draft.draftID, introduction, aliceDid)
                val outcome = entry.requests().send(draft.draftID, aliceDid)
                val requestSent = outcome as? DirectRequestOutcome.RequestSent
                    ?: error("Expected fixture gateway to acknowledge native request publication, got $outcome")

                activate(testDid)
                val preview = entry.requests().refresh(requestSent.conversationId, testDid)
                assertEquals(RequestConsent.INCOMING_PENDING, preview.consent)
                assertEquals(introduction, (preview.preview as RequestPreview.Ready).text)
                assertEquals(requestSent.messageId, preview.firstMessageId)
                assertFalse(preview.capabilities.canSend)
                assertFalse(preview.capabilities.canEmitReceipts)
                entry.requests().hydrate(testDid)
                requestSent
            }
        }

        val conversationId = sent.conversationId
        val eventId = UUID.randomUUID().toString()
        val notificationId = (testAccountHash + eventId).hashCode()
        val apk = context.applicationInfo.sourceDir
        val nativeLibraryLoaded = File("/proc/self/maps").readLines().any { line ->
            (line.contains(apk) || line.contains("libcatbird_mls.so")) &&
                line.trim().split(Regex("\\s+")).getOrNull(1)?.contains('x') == true
        }
        assertTrue("The real UniFFI request bridge must map executable APK/native pages", nativeLibraryLoaded)

        val nativeRequest = runBlocking(Dispatchers.IO) {
            entry.databases().getDatabase(testDid).directRequestDao().view(testDid, conversationId)
        }
        assertNotNull("Native refresh must project the request into the Hilt Room database", nativeRequest)
        assertEquals(introduction, nativeRequest!!.previewText)

        // The product receiver consumes the cache entry produced by native refresh.
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(
            conversationId, sent.messageId, eventId
        )))
        val notification = waitForNotification(notificationId)
        assertNotNull("Real MLS notification handler must post the native request", notification)
        val posted = notification!!.notification
        val notificationTitle = posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val notificationBody = posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        assertEquals("New encrypted message request", notificationTitle)
        assertEquals("Notification must use the native decrypted preview", introduction, notificationBody)
        assertTrue("Request notifications must have no reply or read actions",
            posted.actions.isNullOrEmpty())

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        posted.contentIntent.send()
        val activity = monitor.waitForActivityWithTimeout(5000) as? MainActivity
        instrumentation.removeMonitor(monitor)
        assertNotNull("Firing the real notification PendingIntent must launch MainActivity", activity)

        val launchedIntent = activity!!.intent
        assertEquals(conversationId, launchedIntent.getStringExtra("conversationId"))
        assertEquals(testAccountHash, launchedIntent.getStringExtra(EncryptedRequestPush.ACCOUNT_EXTRA))
        val route = DeepLinkHandler.parse(launchedIntent).route
        val expectedRoute = "conversation/$conversationId?requestHint=true"
        assertEquals("Real notification tap must resolve the requestHint route", expectedRoute, route)

        try {
            compose.waitUntil(60_000) {
                val hasContent = compose.onAllNodes(
                    hasText("Encrypted message request") or hasTestTag("encrypted-request-introduction")
                ).fetchSemanticsNodes().isNotEmpty()
                if (!hasContent) {
                    val verifyNodes = compose.onAllNodes(hasText("Verify message status")).fetchSemanticsNodes()
                    if (verifyNodes.isNotEmpty()) {
                        compose.onNodeWithText("Verify message status").performClick()
                    }
                }
                hasContent
            }
        } catch (error: androidx.compose.ui.test.ComposeTimeoutException) {
            compose.onRoot().printToLog("C32_CLAUSE9_TIMEOUT")
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(context.filesDir, "c32-android-clause9-timeout.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            throw error
        }
        compose.onNodeWithTag("encrypted-request-introduction").assertTextEquals(introduction)
        compose.onNodeWithText("Encrypted message request").assertIsDisplayed()
        compose.onNodeWithTag("accept-encrypted-request").assertIsDisplayed()
        val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.filesDir, "c32-android-notification-tap.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        val plainIntent = Intent(context, MainActivity::class.java).apply {
            putExtra("conversationId", conversationId)
        }
        val plainRoute = DeepLinkHandler.parse(plainIntent).route
        assertEquals("conversation/$conversationId", plainRoute)
        assertFalse(plainRoute!!.contains("requestHint=true"))

        val missingConvoIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EncryptedRequestPush.ACCOUNT_EXTRA, testAccountHash)
        }
        val missingRoute = DeepLinkHandler.parse(missingConvoIntent).route
        assertNull("Tap intent without conversation ID must not produce a conversation route", missingRoute)

        val attackerHash = "deadbeef".repeat(8)
        assertFalse(EncryptedRequestPush.accountMatches(attackerHash, testDid))
        val verifiedPreview = runBlocking(Dispatchers.IO) {
            entry.requests().refresh(conversationId, testDid)
        }

        val verifiedText = (verifiedPreview.preview as RequestPreview.Ready).text
        val observations = JSONObject().apply {
            put("clause9_tap_resolved_route", route)
            put("clause9_tap_account_matches", EncryptedRequestPush.accountMatches(testAccountHash, testDid))
            put("clause9_counterfactual_plain_route", plainRoute)
            put("nativeLibraryLoaded", nativeLibraryLoaded)
            put("nativeRequestId", sent.requestId)
            put("nativeConversationId", conversationId)
            put("nativeFirstMessageId", sent.messageId)
            put("nativePreviewText", verifiedText)
            put("roomPreviewText", nativeRequest.previewText)
            put("notificationTitle", notificationTitle)
            put("notificationBody", notificationBody)
            put("notificationActionsCount", posted.actions?.size ?: 0)
            put("notificationTapRoute", route)
            put("counterfactualPlainRoute", plainRoute)
            put("accountHashMatches", EncryptedRequestPush.accountMatches(testAccountHash, testDid))
            put("introductionVisible", true)
            put("requestHeaderVisible", true)
            put("clause9_production_presentation_observed", true)
        }
        val clauses = JSONObject().apply {
            put("clause9_open_to_decrypt", "PASS")
        }
        val clientResult = JSONObject().apply {
            put("suite", "C32AndroidNotificationTest")
            put("runId", UUID.randomUUID().toString())
            put("pid", android.os.Process.myPid())
            put("targetDevice", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (API ${android.os.Build.VERSION.SDK_INT}, ${android.os.Build.DEVICE})")
            put("activeDid", testDid)
            put("recipientAccountHash", testAccountHash)
            put("observations", observations)
            put("clauses", clauses)
            put("clause9_open_to_decrypt", true)
            put("generatedAt", java.time.Instant.now().toString())
        }
        File(context.filesDir, "c32-android-client-result.json").writeText(clientResult.toString(2))
        activity.finish()
    }

}
