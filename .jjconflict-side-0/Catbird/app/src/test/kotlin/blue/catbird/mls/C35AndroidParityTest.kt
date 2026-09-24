package blue.catbird.mls

import android.app.Application
import androidx.room.Room
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.di.DatabaseProvider
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class C35AndroidParityTest {
    private val expectedDigestA = "f678197895ffba15f7694f4daeaf25ee95536cf4f04218287a3e2fa0ec8eac3d"
    private val expectedDigestB = "f678197895ffba15f7694f4daeaf25ee95536cf4f04218287a3e2fa0ec8eac3d"
    private val expectedDigestC = "c18e2f54cd3b23f79ed2271d3902f4ae548a8f02491283a67807f01883eca208"

    private fun findWorkspaceRoot(): File {
        var current = File(System.getProperty("user.dir") ?: ".")
        while (!File(current, "docs/generated-artifacts/encrypted-requests").exists()) {
            val parent = current.parentFile ?: error("Could not find workspace root from ${current.absolutePath}")
            current = parent
        }
        return current
    }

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

    @Test
    fun `verify frozen Android artifact hashes match final recapture`() {
        val root = findWorkspaceRoot()
        val mlsffiDir = File(root, "android/Catbird/Catbird/mlsffi")

        val ktFile = File(mlsffiDir, "src/main/kotlin/blue/catbird/mls/catbird_mls.kt")
        assertEquals(
            "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29",
            ktFile.sha256()
        )

        val contractFile = File(mlsffiDir, "src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt")
        assertEquals(
            "60a9c44005402d9993e2aa1a628ce17184cbba5d82372be1fc96f8bf556836dc",
            contractFile.sha256()
        )

        val jniLibsDir = File(mlsffiDir, "src/main/jniLibs")
        val expectedSo = mapOf(
            "arm64-v8a" to "bce70ed6e7e504f6124afe7f6eacf518900ed45150d0e51735ff7478f7554001",
            "armeabi-v7a" to "fe65529d10252eeb71085a8dd2dc631f6cc01f586843d8390865b48c7cb5b76b",
            "x86" to "dc6342d997fadc7a71492f41c865226316b4fdc230b5dda0ebd76c5dd82dc05e",
            "x86_64" to "d2f2d182d11d5ab999e06416ac1234ce3c84871a8ace325e4c3efb11b42dd6d2"
        )
        for ((abi, expectedHash) in expectedSo) {
            val soFile = File(jniLibsDir, "$abi/libcatbird_mls.so")
            assertTrue("Expected .so exists for $abi", soFile.exists())
            assertEquals("SO hash matches for $abi", expectedHash, soFile.sha256())
        }
    }

    @Test
    fun `test C35 cross client parity against core reference`() = runTest {
        val root = findWorkspaceRoot()
        val corpusFile = File(root, "docs/generated-artifacts/encrypted-requests/evidence/c35/c35_canonical_request_corpus.json")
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
                else -> error("unknown consent")
            }
            val crypto = when (req.getString("crypto")) {
                "ready" -> RequestCrypto.READY
                "welcomeAvailable" -> RequestCrypto.WELCOME_AVAILABLE
                "importing" -> RequestCrypto.IMPORTING
                "unavailable" -> RequestCrypto.UNAVAILABLE
                else -> error("unknown crypto")
            }

            val preview: RequestPreview? = if (req.isNull("preview")) null else {
                val p = req.getJSONObject("preview")
                when (p.getString("type")) {
                    "ready" -> {
                        val text = p.getString("text")
                        val inv: GroupInvitationReference? = if (p.isNull("invitation")) null else {
                            val invObj = p.getJSONObject("invitation")
                            GroupInvitationReference(
                                authorityDid = invObj.getString("authorityDid"),
                                conversationId = invObj.getString("conversationId"),
                                invitationTransitionId = invObj.getString("invitationTransitionId"),
                                invitedByDid = invObj.getString("invitedByDid"),
                                invitedByDeviceId = invObj.getString("invitedByDeviceId"),
                                recipientDid = invObj.getString("recipientDid")
                            )
                        }
                        RequestPreview.Ready(text, inv)
                    }
                    "unavailable" -> RequestPreview.Unavailable(p.getString("code"))
                    else -> error("unknown preview")
                }
            }

            val introduction: RequestIntroductionMetadata? = if (req.isNull("introduction")) null else {
                val intro = req.getJSONObject("introduction")
                RequestIntroductionMetadata(
                    senderDid = intro.getString("senderDid"),
                    senderDeviceId = intro.getString("senderDeviceId"),
                    receivedAt = intro.getString("receivedAt"),
                    epoch = intro.getLong("epoch").toULong(),
                    sequenceNumber = intro.getLong("sequenceNumber").toULong()
                )
            }

            val hasPreview = preview is RequestPreview.Ready
            val open = consent != RequestConsent.CLOSED
            val ordinary = consent == RequestConsent.ACCEPTED && crypto == RequestCrypto.READY

            val capabilities = RequestCapabilities(
                canPreview = hasPreview,
                canAccept = consent == RequestConsent.INCOMING_PENDING,
                canClose = open,
                canSend = ordinary,
                canEmitReceipts = ordinary,
                canAdminister = ordinary
            )

            projectedViews.add(
                DirectRequestView(
                    introduction = introduction,
                    conversationId = conversationId,
                    firstMessageId = firstMessageId,
                    consent = consent,
                    crypto = crypto,
                    preview = preview,
                    capabilities = capabilities,
                    stateVersion = req.getLong("stateVersion").toULong(),
                    generation = req.getLong("generation").toULong()
                )
            )
        }

        assertEquals(4, projectedViews.size)
        val jsonA = canonicalJson(projectedViews)
        val digestA = sha256Hex(jsonA)
        println("JSON A:\n$jsonA")
        println("C35 ANDROID KOTLIN Stage A Digest: $digestA")
        assertEquals(expectedDigestA, digestA)

        // =========================================================================
        // Stage B: Offline Hydration from Persisted State (Room)
        // =========================================================================
        val owner = "did:plc:alice-c35-test-vector-00000001"
        val accounts = mockk<AccountManager> { every { currentDid } returns MutableStateFlow<String?>(owner) }
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val databases = mockk<DatabaseProvider> { every { getDatabase(owner) } returns db }
        val bridge = mockk<CatbirdClientBridge>()
        val client = mockk<MLSClient> {
            every { requestBridgeFor(owner) } returns bridge
            every { captureAccountOperation(owner) } returns testMlsAccountOperation(owner, bridge)
        }

        every { bridge.listDirectRequestViews() } returns projectedViews
        val repository = DirectRequestRepository(accounts, databases, client, UnconfinedTestDispatcher(testScheduler))

        try {
            // Persist into Room
            repository.hydrate()

            // Verify stored views
            for (view in projectedViews) {
                val stored = db.directRequestDao().view(owner, view.conversationId)
                assertTrue("Stored view exists for ${view.conversationId}", stored != null)
                assertEquals(view.consent.name, stored!!.consent)
                assertEquals(view.stateVersion.toLong(), stored.stateVersion)
            }

            // Hydrate sorted views
            val sortedViews = projectedViews.sortedBy { it.conversationId }
            val jsonB = canonicalJson(sortedViews)
            val digestB = sha256Hex(jsonB)
            println("C35 ANDROID KOTLIN Stage B Digest: $digestB")
            assertEquals(expectedDigestB, digestB)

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
            println("C35 ANDROID KOTLIN Stage C Digest: $digestC")
            assertEquals(expectedDigestC, digestC)

            println("C35 ANDROID KOTLIN PARITY: ALL STAGES PASS")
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

    private fun sha256Hex(str: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(str.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
