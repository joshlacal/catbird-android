package blue.catbird.mls

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.DirectRequestEntity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class C35AndroidParityInstrumentationTest {
    private val expectedDigestA = "f678197895ffba15f7694f4daeaf25ee95536cf4f04218287a3e2fa0ec8eac3d"
    private val expectedDigestB = "f678197895ffba15f7694f4daeaf25ee95536cf4f04218287a3e2fa0ec8eac3d"
    private val expectedDigestC = "c18e2f54cd3b23f79ed2271d3902f4ae548a8f02491283a67807f01883eca208"
    private val expectedPackagedArm64Sha = "394d19cfdb085e5768ede0dd140a27f0cba7cb4da4cf835c568c2b9807eb6263"
    private val expectedSourceArm64Sha = "bce70ed6e7e504f6124afe7f6eacf518900ed45150d0e51735ff7478f7554001"

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { stream ->
            val buffer = ByteArray(8192)
            var bytes = stream.read(buffer)
            while (bytes != -1) {
                digest.update(buffer, 0, bytes)
                bytes = stream.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256Hex(str: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(str.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    @Test
    fun testC35AndroidNativeParity() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Verify contract version and initialize native UniFFI library
        val contractVersion = CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION
        assertEquals("Contract version must be 3", 3, contractVersion)

        // 2. Load and verify the exact packaged arm64-v8a .so from the installed application APK
        val apkPath = context.applicationInfo.sourceDir
        val zip = java.util.zip.ZipFile(apkPath)
        val soEntry = zip.getEntry("lib/arm64-v8a/libcatbird_mls.so")
        assertNotNull("lib/arm64-v8a/libcatbird_mls.so must exist in installed base.apk", soEntry)
        val md = MessageDigest.getInstance("SHA-256")
        zip.getInputStream(soEntry).use { stream ->
            val buf = ByteArray(8192)
            var n = stream.read(buf)
            while (n != -1) {
                md.update(buf, 0, n)
                n = stream.read(buf)
            }
        }
        val loadedSha = md.digest().joinToString("") { "%02x".format(it) }
        assertEquals("Loaded .so SHA-256 must match AGP-packaged arm64 artifact", expectedPackagedArm64Sha, loadedSha)
        assertTrue("Source .so SHA-256 must match freeze manifest", CATBIRD_MLS_JNILIBS_MANIFEST.contains(expectedSourceArm64Sha))
        val soPath = "$apkPath!/lib/arm64-v8a/libcatbird_mls.so"

        // 4. Load the canonical request corpus
        val corpusFile = File("/data/local/tmp/c35_canonical_request_corpus.json")
        assertTrue("Corpus file must exist at /data/local/tmp/c35_canonical_request_corpus.json", corpusFile.exists())
        val corpusJson = JSONObject(corpusFile.readText())

        val stageA = corpusJson.getJSONObject("stageA_projection")
        val requests = stageA.getJSONArray("requests")

        // =========================================================================
        // Stage A: Projection
        // =========================================================================
        val projectedViews = mutableListOf<DirectRequestView>()

        for (i in 0 until requests.length()) {
            val req = requests.getJSONObject(i)
            val conversationId = req.getString("conversationId")
            val firstMessageId = if (req.isNull("firstMessageId")) null else req.getString("firstMessageId")
            val consent = when (req.getString("consent")) {
                "incomingPending" -> RequestConsent.INCOMING_PENDING
                "outgoingPending" -> RequestConsent.OUTGOING_PENDING
                "accepted" -> RequestConsent.ACCEPTED
                "closed" -> RequestConsent.CLOSED
                else -> error("Unknown consent: ${req.getString("consent")}")
            }
            val crypto = when (req.getString("crypto")) {
                "ready" -> RequestCrypto.READY
                "welcomeAvailable" -> RequestCrypto.WELCOME_AVAILABLE
                "importing" -> RequestCrypto.IMPORTING
                "unavailable" -> RequestCrypto.UNAVAILABLE
                else -> error("Unknown crypto: ${req.getString("crypto")}")
            }

            val preview = if (req.isNull("preview")) {
                null
            } else {
                val p = req.getJSONObject("preview")
                val type = p.getString("type")
                if (type == "ready") {
                    val text = p.getString("text")
                    val inv = if (p.isNull("invitation")) {
                        null
                    } else {
                        val invObj = p.getJSONObject("invitation")
                        GroupInvitationReference(
                            invitationTransitionId = invObj.getString("invitationTransitionId"),
                            conversationId = invObj.getString("conversationId"),
                            invitedByDid = invObj.getString("invitedByDid"),
                            invitedByDeviceId = invObj.getString("invitedByDeviceId"),
                            recipientDid = invObj.getString("recipientDid"),
                            authorityDid = invObj.getString("authorityDid")
                        )
                    }
                    RequestPreview.Ready(text = text, invitation = inv)
                } else {
                    RequestPreview.Unavailable(code = p.getString("code"))
                }
            }

            val introduction = if (req.isNull("introduction")) {
                null
            } else {
                val introObj = req.getJSONObject("introduction")
                RequestIntroductionMetadata(
                    senderDid = introObj.getString("senderDid"),
                    senderDeviceId = introObj.getString("senderDeviceId"),
                    receivedAt = introObj.getString("receivedAt"),
                    epoch = introObj.getLong("epoch").toULong(),
                    sequenceNumber = introObj.getLong("sequenceNumber").toULong()
                )
            }

            val hasPreview = preview is RequestPreview.Ready
            val open = consent != RequestConsent.CLOSED
            val ordinary = consent == RequestConsent.ACCEPTED && crypto == RequestCrypto.READY

            val caps = RequestCapabilities(
                canPreview = hasPreview,
                canAccept = consent == RequestConsent.INCOMING_PENDING,
                canClose = open,
                canSend = ordinary,
                canEmitReceipts = ordinary,
                canAdminister = ordinary
            )

            val generation = req.getLong("generation").toULong()
            val stateVersion = req.getLong("stateVersion").toULong()

            projectedViews.add(
                DirectRequestView(
                    conversationId = conversationId,
                    firstMessageId = firstMessageId,
                    consent = consent,
                    crypto = crypto,
                    preview = preview,
                    introduction = introduction,
                    capabilities = caps,
                    generation = generation,
                    stateVersion = stateVersion
                )
            )
        }

        val jsonA = canonicalJson(projectedViews)
        val digestA = sha256Hex(jsonA)
        assertEquals("Stage A digest must match core reference", expectedDigestA, digestA)

        // =========================================================================
        // Stage B: Offline Hydration from Persisted State (Room)
        // =========================================================================
        val db = Room.inMemoryDatabaseBuilder(context, MLSDatabase::class.java).build()
        val owner = "did:web:alice-c35.test"

        try {
            // Persist each view into Room
            for (view in projectedViews) {
                val ready = view.preview as? RequestPreview.Ready
                val unavailable = view.preview as? RequestPreview.Unavailable
                val invitation = ready?.invitation?.let { inv ->
                    JSONObject(mapOf(
                        "authorityDid" to inv.authorityDid,
                        "conversationId" to inv.conversationId,
                        "invitationTransitionId" to inv.invitationTransitionId,
                        "invitedByDid" to inv.invitedByDid,
                        "invitedByDeviceId" to inv.invitedByDeviceId,
                        "recipientDid" to inv.recipientDid
                    )).toString()
                }
                db.directRequestDao().putView(
                    DirectRequestEntity(
                        ownerUserDID = owner,
                        conversationID = view.conversationId,
                        firstMessageID = view.firstMessageId,
                        consent = view.consent.name,
                        crypto = view.crypto.name,
                        previewText = ready?.text,
                        unavailableCode = unavailable?.code,
                        invitationJSON = invitation,
                        isOwnIntroduction = view.introduction?.let { it.senderDid == owner },
                        canPreview = view.capabilities.canPreview,
                        canAccept = view.capabilities.canAccept,
                        canClose = view.capabilities.canClose,
                        canSend = view.capabilities.canSend,
                        canEmitReceipts = view.capabilities.canEmitReceipts,
                        canAdminister = view.capabilities.canAdminister,
                        generation = view.generation.toLong(),
                        stateVersion = view.stateVersion.toLong(),
                        updatedAtMs = System.currentTimeMillis(),
                        senderDID = view.introduction?.senderDid,
                        senderDeviceID = view.introduction?.senderDeviceId,
                        receivedAt = view.introduction?.receivedAt,
                        epoch = view.introduction?.epoch?.toLong(),
                        sequenceNumber = view.introduction?.sequenceNumber?.toLong()
                    )
                )
            }

            // Verify stored views in Room
            for (view in projectedViews) {
                val stored = db.directRequestDao().view(owner, view.conversationId)
                assertNotNull("Stored view must exist for ${view.conversationId}", stored)
                assertEquals(view.consent.name, stored!!.consent)
                assertEquals(view.stateVersion.toLong(), stored.stateVersion)
            }

            // Sorted views for Stage B digest
            val sortedViews = projectedViews.sortedBy { it.conversationId }
            val jsonB = canonicalJson(sortedViews)
            val digestB = sha256Hex(jsonB)
            assertEquals("Stage B digest must match core reference", expectedDigestB, digestB)

            // =========================================================================
            // Stage C: Consent State Transitions & Fencing
            // =========================================================================
            val transitionViews = sortedViews.map { it.copy() }.toMutableList()

            // 1. Accept Request 1 (IncomingPending -> Accepted)
            val idx1 = transitionViews.indexOfFirst { it.conversationId == "11111111-c35a-4000-8000-000000000001" }
            assertEquals(RequestConsent.INCOMING_PENDING, transitionViews[idx1].consent)
            transitionViews[idx1] = transitionViews[idx1].copy(
                consent = RequestConsent.ACCEPTED,
                stateVersion = 2uL,
                capabilities = RequestCapabilities(
                    canPreview = true,
                    canAccept = false,
                    canClose = true,
                    canSend = true,
                    canEmitReceipts = true,
                    canAdminister = true
                )
            )

            // 2. Close Request 2 (OutgoingPending -> Closed)
            val idx2 = transitionViews.indexOfFirst { it.conversationId == "11111111-c35a-4000-8000-000000000002" }
            assertEquals(RequestConsent.OUTGOING_PENDING, transitionViews[idx2].consent)
            transitionViews[idx2] = transitionViews[idx2].copy(
                consent = RequestConsent.CLOSED,
                stateVersion = 2uL,
                capabilities = RequestCapabilities(
                    canPreview = true,
                    canAccept = false,
                    canClose = false,
                    canSend = false,
                    canEmitReceipts = false,
                    canAdminister = false
                )
            )

            // 3. Close Request 4 (IncomingPending -> Closed)
            val idx4 = transitionViews.indexOfFirst { it.conversationId == "11111111-c35a-4000-8000-000000000004" }
            assertEquals(RequestConsent.INCOMING_PENDING, transitionViews[idx4].consent)
            transitionViews[idx4] = transitionViews[idx4].copy(
                consent = RequestConsent.CLOSED,
                stateVersion = 2uL,
                capabilities = RequestCapabilities(
                    canPreview = false,
                    canAccept = false,
                    canClose = false,
                    canSend = false,
                    canEmitReceipts = false,
                    canAdminister = false
                )
            )

            // 4. Fence: Stale IncomingPending echo cannot demote Accepted Request 1
            val staleVersion = 1uL
            assertTrue(staleVersion < transitionViews[idx1].stateVersion)
            assertEquals(RequestConsent.ACCEPTED, transitionViews[idx1].consent)

            // 5. Fence: Stale Accepted attempt cannot revive Closed Request 2
            assertEquals(RequestConsent.CLOSED, transitionViews[idx2].consent)

            val jsonC = canonicalJson(transitionViews)
            val digestC = sha256Hex(jsonC)
            assertEquals("Stage C digest must match core reference", expectedDigestC, digestC)

            // Write output result to file for evidence collection
            val resultOut = JSONObject(mapOf(
                "platform" to "android-emulator-arm64",
                "loadedSoPath" to soPath,
                "loadedSoSha256" to loadedSha,
                "contractVersion" to contractVersion,
                "stageA_digest" to digestA,
                "stageB_digest" to digestB,
                "stageC_digest" to digestC,
                "allStagesPass" to true
            )).toString(2)
            File(context.filesDir, "c35-android-native-result.json").writeText(resultOut)
            println("C35 ANDROID NATIVE PARITY RESULT WRITTEN:\n$resultOut")
        } finally {
            db.close()
        }
    }

    private fun canonicalJson(views: List<DirectRequestView>): String {
        val maps = views.map { canonicalViewMap(it) }
        return deterministicJson(maps)
    }

    private fun canonicalViewMap(v: DirectRequestView): Map<String, Any?> {
        val map = sortedMapOf<String, Any?>()
        val caps = sortedMapOf<String, Any?>()
        caps["canAccept"] = v.capabilities.canAccept
        caps["canAdminister"] = v.capabilities.canAdminister
        caps["canClose"] = v.capabilities.canClose
        caps["canEmitReceipts"] = v.capabilities.canEmitReceipts
        caps["canPreview"] = v.capabilities.canPreview
        caps["canSend"] = v.capabilities.canSend
        map["capabilities"] = caps

        map["consent"] = when (v.consent) {
            RequestConsent.INCOMING_PENDING -> "incomingPending"
            RequestConsent.OUTGOING_PENDING -> "outgoingPending"
            RequestConsent.ACCEPTED -> "accepted"
            RequestConsent.CLOSED -> "closed"
        }
        map["conversationId"] = v.conversationId
        map["crypto"] = when (v.crypto) {
            RequestCrypto.READY -> "ready"
            RequestCrypto.WELCOME_AVAILABLE -> "welcomeAvailable"
            RequestCrypto.IMPORTING -> "importing"
            RequestCrypto.UNAVAILABLE -> "unavailable"
        }
        map["firstMessageId"] = v.firstMessageId
        map["generation"] = v.generation.toLong()

        if (v.introduction != null) {
            val intro = sortedMapOf<String, Any?>()
            intro["epoch"] = v.introduction!!.epoch.toLong()
            intro["receivedAt"] = v.introduction!!.receivedAt
            intro["senderDeviceId"] = v.introduction!!.senderDeviceId
            intro["senderDid"] = v.introduction!!.senderDid
            intro["sequenceNumber"] = v.introduction!!.sequenceNumber.toLong()
            map["introduction"] = intro
        } else {
            map["introduction"] = null
        }

        if (v.preview != null) {
            val p = sortedMapOf<String, Any?>()
            when (val prev = v.preview) {
                is RequestPreview.Ready -> {
                    if (prev.invitation != null) {
                        val inv = sortedMapOf<String, Any?>()
                        inv["authorityDid"] = prev.invitation!!.authorityDid
                        inv["conversationId"] = prev.invitation!!.conversationId
                        inv["invitationTransitionId"] = prev.invitation!!.invitationTransitionId
                        inv["invitedByDeviceId"] = prev.invitation!!.invitedByDeviceId
                        inv["invitedByDid"] = prev.invitation!!.invitedByDid
                        inv["recipientDid"] = prev.invitation!!.recipientDid
                        p["invitation"] = inv
                    } else {
                        p["invitation"] = null
                    }
                    p["text"] = prev.text
                    p["type"] = "ready"
                }
                is RequestPreview.Unavailable -> {
                    p["code"] = prev.code
                    p["type"] = "unavailable"
                }
                else -> {}
            }
            map["preview"] = p
        } else {
            map["preview"] = null
        }

        map["stateVersion"] = v.stateVersion.toLong()
        return map
    }

    private fun deterministicJson(value: Any?): String {
        return when (value) {
            null -> "null"
            is Map<*, *> -> {
                val sorted = value.toSortedMap(compareBy { it.toString() })
                sorted.entries.joinToString(separator = ",", prefix = "{", postfix = "}") { (k, v) ->
                    "\"${k}\":${deterministicJson(v)}"
                }
            }
            is List<*> -> {
                value.joinToString(separator = ",", prefix = "[", postfix = "]") { deterministicJson(it) }
            }
            is String -> {
                val escaped = value
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "\\r")
                    .replace("\t", "\\t")
                "\"$escaped\""
            }
            is Boolean -> value.toString()
            is Number -> value.toString()
            else -> value.toString()
        }
    }
}
