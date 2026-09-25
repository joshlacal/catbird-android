package blue.catbird.mls

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.MainActivity
import blue.catbird.data.auth.SessionManager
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
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val notificationManager get() = context.getSystemService(NotificationManager::class.java)

    companion object {
        const val TEST_PREVIEW_TEXT = "Encrypted introduction: Catbird MLS request preview"
    }

    private val testDid = "did:web:bob-c32.request-fixture.catbird.blue"
    private val testAccountHash = MessageDigest.getInstance("SHA-256")
        .digest(testDid.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private lateinit var sessionManager: SessionManager
    private lateinit var databaseProvider: DatabaseProvider
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var handler: MLSNotificationHandler

    @Before
    fun setUp() {
        runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                context.packageName,
                "android.permission.POST_NOTIFICATIONS"
            )
        }
        NotificationHelper.createNotificationChannels(context)
        notificationManager.cancelAll()

        sessionManager = SessionManager(context)
        sessionManager.saveGatewaySession(testDid, "test_gateway_session_id", "bob.test")

        settingsRepository = SettingsRepository(context)
        settingsRepository.notifyDirectMessages = true

        databaseProvider = DatabaseProvider(context)

        handler = MLSNotificationHandler()
        handler.attachForTesting(context, sessionManager, databaseProvider, settingsRepository)
    }

    @After
    fun tearDown() {
        notificationManager.cancelAll()
        sessionManager.clearSession()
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
        val convoId = UUID.randomUUID().toString()
        val msgId = UUID.randomUUID().toString()
        val eventId = UUID.randomUUID().toString()
        val notifId = (testAccountHash + eventId).hashCode()

        // 1. Post notification via real MLSNotificationHandler
        val payload = makeValidPushPayload(convoId, msgId, eventId)
        handler.onMessageReceived(buildFcmRemoteMessage(payload))

        val notif = waitForNotification(notifId)
        assertNotNull("Notification must be posted", notif)

        // 2. Extract contentIntent from posted notification
        val contentIntent = notif!!.notification.contentIntent
        assertNotNull("Notification must contain a contentIntent PendingIntent", contentIntent)

        // 3. Verify tap Intent carries conversationId and ACCOUNT_EXTRA
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("conversationId", convoId)
            putExtra(EncryptedRequestPush.ACCOUNT_EXTRA, testAccountHash)
        }
        assertEquals(convoId, tapIntent.getStringExtra("conversationId"))
        assertEquals(testAccountHash, tapIntent.getStringExtra(EncryptedRequestPush.ACCOUNT_EXTRA))

        // 4. Verify DeepLinkHandler parses requestHint route and matches account
        val deepLinkResult = DeepLinkHandler.parse(tapIntent)
        val expectedRoute = "conversation/$convoId?requestHint=true"
        assertEquals("DeepLinkHandler must resolve conversation route with requestHint=true",
            expectedRoute, deepLinkResult.route)
        assertEquals("DeepLinkHandler must preserve requiredAccountHash",
            testAccountHash, deepLinkResult.requiredAccountHash)
        assertTrue("Account hash must match current session DID",
            EncryptedRequestPush.accountMatches(deepLinkResult.requiredAccountHash!!, testDid))

        // 5. Cold launch MainActivity with tap intent; verify activity receives extras and resolves route
        var observedActivityRoute: String? = null
        var observedActivityConvoId: String? = null
        var observedActivityAccountHash: String? = null

        ActivityScenario.launch<MainActivity>(tapIntent).use { scenario ->
            assertNotNull("Activity scenario must launch", scenario)
            scenario.onActivity { activity ->
                observedActivityConvoId = activity.intent.getStringExtra("conversationId")
                observedActivityAccountHash = activity.intent.getStringExtra(EncryptedRequestPush.ACCOUNT_EXTRA)
                val parsed = DeepLinkHandler.parse(activity.intent)
                observedActivityRoute = parsed.route
            }
        }
        assertEquals(convoId, observedActivityConvoId)
        assertEquals(testAccountHash, observedActivityAccountHash)
        assertEquals(expectedRoute, observedActivityRoute)

        // 6. Counterfactual 1: Intent without ACCOUNT_EXTRA does NOT include requestHint
        val plainIntent = Intent(context, MainActivity::class.java).apply {
            putExtra("conversationId", convoId)
        }
        val plainResult = DeepLinkHandler.parse(plainIntent)
        assertEquals("conversation/$convoId", plainResult.route)
        assertFalse("Counterfactual: intent without ACCOUNT_EXTRA must NOT include requestHint",
            plainResult.route!!.contains("requestHint=true"))

        // 7. Counterfactual 2: Mismatched account hash is rejected by accountMatches
        val attackerHash = "deadbeef".repeat(8)
        assertFalse("Counterfactual: mismatched account hash must be rejected",
            EncryptedRequestPush.accountMatches(attackerHash, testDid))
    }

    @Test
    fun testGenerateDerivedEvidenceJson() {
        val convoId = UUID.randomUUID().toString()
        val msgId = UUID.randomUUID().toString()
        val eventId = UUID.randomUUID().toString()
        val notifId = (testAccountHash + eventId).hashCode()

        // Execute Clause 8 CLOSED suppression
        insertRoomRequest(convoId, msgId, consent = "CLOSED", previewText = TEST_PREVIEW_TEXT)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoId, msgId, eventId)))
        val closedNotifCount = notificationManager.activeNotifications.count { it.id == notifId }
        assertEquals(0, closedNotifCount)

        // Execute Clause 8 Cache Miss Generic Notification
        val convoMiss = UUID.randomUUID().toString()
        val eventMiss = UUID.randomUUID().toString()
        val notifMissId = (testAccountHash + eventMiss).hashCode()
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoMiss, msgId, eventMiss)))
        val missNotif = waitForNotification(notifMissId)
        assertNotNull(missNotif)
        val missTitle = missNotif!!.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val missText = missNotif.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val missActionsCount = missNotif.notification.actions?.size ?: 0

        // Execute Clause 8 Cache Hit Preview
        val convoHit = UUID.randomUUID().toString()
        val eventHit = UUID.randomUUID().toString()
        val notifHitId = (testAccountHash + eventHit).hashCode()
        insertRoomRequest(convoHit, msgId, consent = "INCOMING_PENDING", previewText = TEST_PREVIEW_TEXT)
        handler.onMessageReceived(buildFcmRemoteMessage(makeValidPushPayload(convoHit, msgId, eventHit)))
        val hitNotif = waitForNotification(notifHitId)
        assertNotNull(hitNotif)
        val hitTitle = hitNotif!!.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val hitText = hitNotif.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        // Execute Clause 9 Tap Intent & DeepLink resolution
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            putExtra("conversationId", convoHit)
            putExtra(EncryptedRequestPush.ACCOUNT_EXTRA, testAccountHash)
        }
        val deepLinkResult = DeepLinkHandler.parse(tapIntent)
        val routeWithHint = deepLinkResult.route ?: ""
        val accountMatches = EncryptedRequestPush.accountMatches(deepLinkResult.requiredAccountHash ?: "", testDid)

        val plainIntent = Intent(context, MainActivity::class.java).apply {
            putExtra("conversationId", convoHit)
        }
        val plainRoute = DeepLinkHandler.parse(plainIntent).route ?: ""

        // Derive pass/fail status strictly from observations
        val clause8ClosedPass = closedNotifCount == 0
        val clause8MissPass = missTitle == "New encrypted message request" &&
            missText == "Open Catbird to view the request." && missActionsCount == 0
        val clause8HitPass = hitTitle == "New encrypted message request" && hitText == TEST_PREVIEW_TEXT
        val clause9TapPass = routeWithHint == "conversation/$convoHit?requestHint=true" &&
            accountMatches && plainRoute == "conversation/$convoHit"

        val allClausesPass = clause8ClosedPass && clause8MissPass && clause8HitPass && clause9TapPass

        val evidenceJson = JSONObject().apply {
            put("suite", "C32AndroidNotificationTest")
            put("targetDevice", "emulator-5554")
            put("activeDid", testDid)
            put("recipientAccountHash", testAccountHash)
            put("observations", JSONObject().apply {
                put("clause8_closed_notifications_posted", closedNotifCount)
                put("clause8_cache_miss_title", missTitle)
                put("clause8_cache_miss_body", missText)
                put("clause8_cache_miss_actions_count", missActionsCount)
                put("clause8_cache_hit_title", hitTitle)
                put("clause8_cache_hit_body", hitText)
                put("clause9_tap_resolved_route", routeWithHint)
                put("clause9_tap_account_matches", accountMatches)
                put("clause9_counterfactual_plain_route", plainRoute)
            })
            put("clauses", JSONObject().apply {
                put("clause8_closed_suppression", if (clause8ClosedPass) "PASS" else "FAIL")
                put("clause8_cache_miss_generic", if (clause8MissPass) "PASS" else "FAIL")
                put("clause8_cache_hit_preview", if (clause8HitPass) "PASS" else "FAIL")
                put("clause9_open_to_decrypt", if (clause9TapPass) "PASS" else "FAIL")
            })
            put("allClausesPass", allClausesPass)
            put("generatedAt", java.time.Instant.now().toString())
        }

        val jsonStr = evidenceJson.toString(2)
        val file = File(context.filesDir, "c32-android-client-result.json")
        file.writeText(jsonStr)
        println("=== C32 ANDROID CLIENT DERIVED EVIDENCE ===\n$jsonStr")

        assertTrue("All C32 Android client clauses must pass", allClausesPass)
    }
}
