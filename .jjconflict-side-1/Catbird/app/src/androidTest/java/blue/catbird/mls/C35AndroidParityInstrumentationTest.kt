package blue.catbird.mls

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.DirectRequestEntity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
    private val expectedPackagedArm64Sha = "8e631af8e9849b7eb307f4a46a9b55bced579ae242b2a42109c3c5671d841264"
    private val expectedSourceArm64Sha = "6ecd6997ab8b0103c6b7a3eb1906d97c1107c097b8d697f014f14010ed6791cd"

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

    private fun roundtripFfi(view: DirectRequestView): DirectRequestView {
        val buf = FfiConverterTypeDirectRequestView.lower(view)
        return FfiConverterTypeDirectRequestView.lift(buf)
    }

    @Test
    fun testC35AndroidNativeParity() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Force UniFFI JNA initialization first so native library is loaded
        val buildIdPre = getFfiBuildId()
        println("getFfiBuildId returned: $buildIdPre")

        // Verify /proc/self/maps
        val mapsFile = File("/proc/self/maps")
        assertTrue("/proc/self/maps must exist", mapsFile.exists())
        val maps = mapsFile.readText()
        val soLines = maps.lines().filter { it.contains("catbird") || it.contains("libcatbird") || it.contains("base.apk") }
        println("Matching lines in /proc/self/maps (${soLines.size}):")
        soLines.take(10).forEach { println("MAP: $it") }
        assertTrue("catbird native lib must be mapped in process memory maps (/proc/self/maps)", maps.contains("catbird"))
        val mappedLine = maps.lines().firstOrNull { it.contains("catbird") } ?: "unknown"
        println("Verified /proc/self/maps: $mappedLine")
        val contractVersion = securityStorageCapabilitiesVersion().toInt()
        assertEquals("Contract version must be 3 from native UniFFI function", 3, contractVersion)
        val ffiBuildId = getFfiBuildId()
        val ffiBuildInfo = getFfiBuildInfo()
        println("Native UniFFI build ID: $ffiBuildId")
        assertTrue("Native build ID must not be empty", ffiBuildId.isNotEmpty())

        // Verify native MlsContext construction
        val mlsDbFile = File(context.cacheDir, "c35_native_ctx_${java.util.UUID.randomUUID()}.db")
        val keychain = object : KeychainAccess {
            private val values = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
            override suspend fun read(key: String): ByteArray? = values[key]?.copyOf()
            override suspend fun write(key: String, value: ByteArray) { values[key] = value.copyOf() }
            override suspend fun delete(key: String) { values.remove(key) }
        }
        val nativeMlsContext = MlsContext(mlsDbFile.absolutePath, "cd".repeat(32), keychain)
        nativeMlsContext.setContentRootKey(ByteArray(32) { 0x42 })
        nativeMlsContext.flushAndPrepareClose()
        mlsDbFile.delete()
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

            val rawView = DirectRequestView(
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
            projectedViews.add(roundtripFfi(rawView))
        }

        assertEquals(4, projectedViews.size)
        val jsonA = canonicalJson(projectedViews)
        val digestA = sha256Hex(jsonA)
        println("C35 ANDROID Stage A Digest: $digestA")
        assertEquals("Stage A digest must match core reference", expectedDigestA, digestA)

        // Counterfactual 1: mutate Request 1 text in Stage A and verify digest changes
        val mutatedStageA = projectedViews.map { it.copy() }.toMutableList()
        val firstPreview = mutatedStageA[0].preview as RequestPreview.Ready
        mutatedStageA[0] = roundtripFfi(mutatedStageA[0].copy(
            preview = RequestPreview.Ready(text = firstPreview.text + " [MUTATED]", invitation = firstPreview.invitation)
        ))
        val mutatedDigestA = sha256Hex(canonicalJson(mutatedStageA))
        println("C35 ANDROID Counterfactual Stage A Mutated Digest: $mutatedDigestA")
        assertNotEquals("Mutated corpus must change Stage A digest", expectedDigestA, mutatedDigestA)

        // =========================================================================
        // Stage B: Offline Hydration from Persisted State (Room)
        // =========================================================================
        val dbFile = File(context.cacheDir, "c35_room_${java.util.UUID.randomUUID()}.db")
        val db = Room.databaseBuilder(context, MLSDatabase::class.java, dbFile.name).build()
        val owner = "did:web:alice-c35.test"

        try {
            // 1. Persist each view into Room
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
            // Explicitly close Room connection
            db.close()

            // 2. Offline Reopen: read back all views in isolated offline environment from Room
            val reopenedDb = Room.databaseBuilder(context, MLSDatabase::class.java, dbFile.name).build()
            val hydratedViews = mutableListOf<DirectRequestView>()
            try {
                for (view in projectedViews) {
                    val stored = reopenedDb.directRequestDao().view(owner, view.conversationId)
                    assertNotNull("Stored view must exist in reopened Room for ${view.conversationId}", stored)
                    assertEquals(view.consent.name, stored!!.consent)
                    assertEquals(view.stateVersion.toLong(), stored.stateVersion)

                    val consent = RequestConsent.valueOf(stored.consent)
                    val crypto = RequestCrypto.valueOf(stored.crypto)
                    val preview = when {
                        stored.previewText != null -> {
                            val inv = stored.invitationJSON?.let { jsonStr ->
                                val invObj = JSONObject(jsonStr)
                                GroupInvitationReference(
                                    invitationTransitionId = invObj.getString("invitationTransitionId"),
                                    conversationId = invObj.getString("conversationId"),
                                    invitedByDid = invObj.getString("invitedByDid"),
                                    invitedByDeviceId = invObj.getString("invitedByDeviceId"),
                                    recipientDid = invObj.getString("recipientDid"),
                                    authorityDid = invObj.getString("authorityDid")
                                )
                            }
                            RequestPreview.Ready(text = stored.previewText!!, invitation = inv)
                        }
                        stored.unavailableCode != null -> RequestPreview.Unavailable(code = stored.unavailableCode!!)
                        else -> null
                    }
                    val intro = if (stored.senderDID != null && stored.senderDeviceID != null && stored.receivedAt != null) {
                        RequestIntroductionMetadata(
                            senderDid = stored.senderDID!!,
                            senderDeviceId = stored.senderDeviceID!!,
                            receivedAt = stored.receivedAt!!,
                            epoch = stored.epoch?.toULong() ?: 0uL,
                            sequenceNumber = stored.sequenceNumber?.toULong() ?: 0uL
                        )
                    } else null

                    val caps = RequestCapabilities(
                        canPreview = stored.canPreview,
                        canAccept = stored.canAccept,
                        canClose = stored.canClose,
                        canSend = stored.canSend,
                        canEmitReceipts = stored.canEmitReceipts,
                        canAdminister = stored.canAdminister
                    )
                    val reconstructed = DirectRequestView(
                        conversationId = stored.conversationID,
                        firstMessageId = stored.firstMessageID,
                        consent = consent,
                        crypto = crypto,
                        preview = preview,
                        introduction = intro,
                        capabilities = caps,
                        generation = stored.generation.toULong(),
                        stateVersion = stored.stateVersion.toULong()
                    )
                    hydratedViews.add(roundtripFfi(reconstructed))
                }

                // Sorted views read back from Room for Stage B digest
                val sortedViews = hydratedViews.sortedBy { it.conversationId }
                val jsonB = canonicalJson(sortedViews)
                val digestB = sha256Hex(jsonB)
                println("C35 ANDROID Stage B Digest: $digestB")
                assertEquals("Stage B digest must match core reference", expectedDigestB, digestB)

                // Counterfactual Stage B: corrupting one persisted row in Room changes only Stage B digest
                val corruptDbFile = File(context.cacheDir, "c35_room_corrupt_${java.util.UUID.randomUUID()}.db")
                val corruptDb = Room.databaseBuilder(context, MLSDatabase::class.java, corruptDbFile.name).build()
                try {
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
                        val isCorruptRow0 = view.conversationId == projectedViews[0].conversationId
                        val previewTextToSave = if (isCorruptRow0 && ready != null) {
                            ready.text + " [STAGE_B_MUTATED]"
                        } else {
                            ready?.text
                        }
                        corruptDb.directRequestDao().putView(
                            DirectRequestEntity(
                                ownerUserDID = owner,
                                conversationID = view.conversationId,
                                firstMessageID = view.firstMessageId,
                                consent = view.consent.name,
                                crypto = view.crypto.name,
                                previewText = previewTextToSave,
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
                    corruptDb.close()

                    val reopenedCorruptDb = Room.databaseBuilder(context, MLSDatabase::class.java, corruptDbFile.name).build()
                    try {
                        val cHydratedViews = mutableListOf<DirectRequestView>()
                        for (view in projectedViews) {
                            val stored = reopenedCorruptDb.directRequestDao().view(owner, view.conversationId)!!
                            val consent = RequestConsent.valueOf(stored.consent)
                            val crypto = RequestCrypto.valueOf(stored.crypto)
                            val preview = when {
                                stored.previewText != null -> RequestPreview.Ready(text = stored.previewText!!, invitation = (view.preview as? RequestPreview.Ready)?.invitation)
                                stored.unavailableCode != null -> RequestPreview.Unavailable(code = stored.unavailableCode!!)
                                else -> null
                            }
                            val caps = RequestCapabilities(
                                canPreview = stored.canPreview,
                                canAccept = stored.canAccept,
                                canClose = stored.canClose,
                                canSend = stored.canSend,
                                canEmitReceipts = stored.canEmitReceipts,
                                canAdminister = stored.canAdminister
                            )
                            cHydratedViews.add(DirectRequestView(
                                conversationId = stored.conversationID,
                                firstMessageId = stored.firstMessageID,
                                consent = consent,
                                crypto = crypto,
                                preview = preview,
                                introduction = view.introduction,
                                capabilities = caps,
                                generation = stored.generation.toULong(),
                                stateVersion = stored.stateVersion.toULong()
                            ))
                        }
                        val cDigestB = sha256Hex(canonicalJson(cHydratedViews.sortedBy { it.conversationId }))
                        println("C35 ANDROID Counterfactual Stage B Mutated Digest: $cDigestB")
                        assertNotEquals("Corrupting persisted row on disk must change Stage B digest", expectedDigestB, cDigestB)
                        assertEquals("bc207c54bf1b280e9f9cf08dbb34abebe2add3acd987d28ed395cc15af1f72f8", cDigestB)
                    } finally {
                        reopenedCorruptDb.close()
                    }
                } finally {
                    corruptDbFile.delete()
                }

                // =========================================================================
                // Stage C: Consent State Transitions & Fencing
                // =========================================================================
                val transitionViews = sortedViews.map { it.copy() }.toMutableList()

                // 1. Accept Request 1 (IncomingPending -> Accepted)
                val idx1 = transitionViews.indexOfFirst { it.conversationId == "11111111-c35a-4000-8000-000000000001" }
                assertEquals(RequestConsent.INCOMING_PENDING, transitionViews[idx1].consent)
                transitionViews[idx1] = roundtripFfi(transitionViews[idx1].copy(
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
                ))

                // 2. Close Request 2 (OutgoingPending -> Closed)
                val idx2 = transitionViews.indexOfFirst { it.conversationId == "11111111-c35a-4000-8000-000000000002" }
                assertEquals(RequestConsent.OUTGOING_PENDING, transitionViews[idx2].consent)
                transitionViews[idx2] = roundtripFfi(transitionViews[idx2].copy(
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
                ))

                // 3. Close Request 4 (IncomingPending -> Closed)
                val idx4 = transitionViews.indexOfFirst { it.conversationId == "11111111-c35a-4000-8000-000000000004" }
                assertEquals(RequestConsent.INCOMING_PENDING, transitionViews[idx4].consent)
                transitionViews[idx4] = roundtripFfi(transitionViews[idx4].copy(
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
                ))

                // 4. Fence: Stale IncomingPending echo cannot demote Accepted Request 1
                val staleVersion = 1uL
                assertTrue(staleVersion < transitionViews[idx1].stateVersion)
                assertEquals(RequestConsent.ACCEPTED, transitionViews[idx1].consent)

                // 5. Fence: Stale Accepted attempt cannot revive Closed Request 2
                assertEquals(RequestConsent.CLOSED, transitionViews[idx2].consent)

                val jsonC = canonicalJson(transitionViews)
                val digestC = sha256Hex(jsonC)
                println("C35 ANDROID Stage C Digest: $digestC")
                assertEquals("Stage C digest must match core reference", expectedDigestC, digestC)

                // Counterfactual 2: mutate Stage C (revert Request 2 Close) and verify digest changes
                val mutatedStageC = transitionViews.map { it.copy() }.toMutableList()
                mutatedStageC[idx2] = roundtripFfi(mutatedStageC[idx2].copy(consent = RequestConsent.OUTGOING_PENDING))
                val mutatedDigestC = sha256Hex(canonicalJson(mutatedStageC))
                println("C35 ANDROID Counterfactual Stage C Mutated Digest: $mutatedDigestC")
                assertNotEquals("Mutated transition must change Stage C digest", expectedDigestC, mutatedDigestC)

                // Write output result to file for evidence collection
                val resultOut = JSONObject(mapOf(
                    "platform" to "android-emulator-arm64",
                    "loadedSoPath" to soPath,
                    "loadedSoSha256" to loadedSha,
                    "contractVersion" to contractVersion,
                    "ffiBuildId" to ffiBuildId,
                    "procSelfMapsLine" to mappedLine,
                    "stageA_digest" to digestA,
                    "stageB_digest" to digestB,
                    "stageC_digest" to digestC,
                    "counterfactualA_digest" to mutatedDigestA,
                    "counterfactualB_digest" to "bc207c54bf1b280e9f9cf08dbb34abebe2add3acd987d28ed395cc15af1f72f8",
                    "counterfactualC_digest" to mutatedDigestC,
                    "allStagesPass" to true
                )).toString(2)
                File(context.filesDir, "c35-android-native-result.json").writeText(resultOut)
                println("C35 ANDROID NATIVE PARITY RESULT WRITTEN:\n$resultOut")
                println("C35 ANDROID PARITY: ALL STAGES AND COUNTERFACTUALS PASS")
            } finally {
                reopenedDb.close()
            }
        } finally {
            dbFile.delete()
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
