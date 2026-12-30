package blue.catbird.feature.circles.data

import blue.catbird.mls.CatbirdMlsClient
import blue.catbird.mls.CircleKeyOpenResult
import blue.catbird.mls.CirclePostOpenRequest
import blue.catbird.mls.MLSBlobCrypto
import blue.catbird.mls.MlsSdkManager
import blue.catbird.petrel.core.cbor.CidV1
import blue.catbird.services.moderation.ModerationCause
import blue.catbird.services.moderation.ModerationDecision
import blue.catbird.services.moderation.ModerationEngine
import blue.catbird.services.moderation.ModerationSubjectPost
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class CircleReadRepositoryTest {
    private val owner = "did:plc:ownerfixturecirclesaaaaa"
    private val space = "at:space/$owner/blue.catbird.circle.encrypted/3l7circ2222aa"
    private val circleId = "3kcircleid22a"
    private val summary = """{"uri":"$space","name":"Field notes","circleId":"$circleId","owner":"$owner"}"""
    private val transport = mockk<CircleReadTransport>()
    private val mls = mockk<MlsSdkManager>()
    private val moderation = mockk<ModerationEngine>()

    private fun fixture(name: String): String = checkNotNull(javaClass.getResource("/circles-read/$name.json")).readText().trimEnd()

    @Test
    fun nativeAndSwiftFixturesSurviveNestedByteSlicing() {
        val envelope = fixture("rust_circle_post_record")
        val payload = fixture("swift_circle_post_payload")
        val raw = """{"caption":"鳳凰🪶","rows":[{"record":$envelope}],"payload":$payload,"escape":"\u0078"}"""
        val root = CircleRawJson.parse(raw.encodeToByteArray())
        assertEquals(
            envelope,
            root
                .requireField("rows")
                .array()
                .single()
                .requireField("record")
                .raw(),
        )
        assertEquals(payload, root.requireField("payload").raw())
        assertEquals(""" "\u0078" """.trim(), root.requireField("escape").raw())
        assertEquals("x", root.requireField("escape").string)
    }

    @Test
    fun duplicateDiscriminatorOrTrailingRootFailsTheWholeResponse() {
        for (body in listOf("""{"record":{"a":0,"\u0061":1}}""", """{"a":0}{"b":1}""", """{"record":[1""")) {
            assertTrue(runCatching { CircleRawJson.parse(body.encodeToByteArray()) }.isFailure)
        }
    }

    @Test
    fun boundedEpochHistoryRequiresMatchingHeadAndExpectedEpochNumber() =
        runTest {
            val expected = ByteArray(32) { 47 }

            fun epoch(
                number: Long,
                head: ByteArray,
            ): CircleRawJson {
                val encoded = Base64.getEncoder().withoutPadding().encodeToString(head)
                return CircleRawJson.parse(
                    """{"current":{"epochNumber":$number,"epochHead":{"${'$'}bytes":"$encoded"}}}""".encodeToByteArray(),
                )
            }
            val calls = mutableListOf<String>()
            val historical = epoch(2, expected)
            val actual =
                findAuthorEpoch(expected) { key ->
                    calls += key
                    when (key) {
                        "self" -> epoch(4, ByteArray(32))
                        "000000000003" -> epoch(5, expected)
                        "000000000002" -> historical
                        else -> null
                    }
                }
            assertEquals(listOf("self", "000000000003", "000000000002"), calls)
            assertEquals(historical.raw(), actual)
        }

    @Test
    fun readRejectsAccountSwitchBeforeDeliveringFetchedPage() =
        runTest {
            val requested = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var active = true
            val session =
                CircleBoundSession(owner, { check(active) }) { endpoint, params ->
                    assertEquals("blue.catbird.circle.listCircles", endpoint)
                    assertEquals(mapOf("cursor" to "p%/2"), params)
                    requested.complete(Unit)
                    release.await()
                    CircleHttpResult(200, """{"circles":[$summary],"cursor":"next"}""".encodeToByteArray())
                }
            every { transport.bind(owner) } returns session
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val outcome = async { runCatching { repo.list(owner, "p%/2") } }
            requested.await()
            active = false
            release.complete(Unit)
            assertTrue(outcome.await().isFailure)
        }

    @Test
    fun missingKeyReturnsVisiblePrivateRowAndCrossSpacePageIsRejected() =
        runTest {
            every { mls.activeCircleClient(owner) } returns null
            val uri = "at://$owner/blue.catbird.circle.post/3l7post2222aa"
            val record = fixture("rust_circle_post_record")
            val kind = "blue.catbird.circle.defs#encryptedPostView"
            val post = """{"${'$'}type":"$kind","uri":"$uri","record":$record,"author":{"did":"$owner"}}"""
            val result = CircleHttpResult(200, """{"feed":[{"post":$post,"circle":$summary}],"cursor":"p2"}""".encodeToByteArray())
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { endpoint, params ->
                    assertEquals("blue.catbird.circle.getFeed", endpoint)
                    assertEquals("true", params["includeEncrypted"])
                    result
                }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val page = repo.feed(owner, space)
            assertEquals("p2", page.cursor)
            assertEquals(uri, page.items.single().uri)
            assertNull(page.items.single().post)
            assertTrue(
                page.items
                    .single()
                    .unavailableReason
                    .orEmpty()
                    .contains("key"),
            )
            assertTrue(runCatching { repo.feed(owner, space.substringBeforeLast('/') + "/other") }.isFailure)
        }

    @Test
    fun capabilityProbeDistinguishesUnsupportedDisabledAndMissingGrants() =
        runTest {
            var result = CircleHttpResult(404, """{"error":"permissioned_endpoint_unavailable"}""".encodeToByteArray())
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { endpoint, params ->
                    assertEquals("com.atproto.space.listSpaces", endpoint)
                    assertEquals(mapOf("spaceType" to "blue.catbird.circle", "limit" to "1"), params)
                    result
                }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            assertEquals(CircleAvailability.Unsupported, repo.capabilities(owner))
            result = CircleHttpResult(403, """{"error":"InsufficientScope"}""".encodeToByteArray())
            assertEquals(CircleAvailability.AccessRequired, repo.capabilities(owner))
            result = CircleHttpResult(401, """{"error":"AuthRequired"}""".encodeToByteArray())
            assertEquals(CircleAvailability.AccessRequired, repo.capabilities(owner))
            result = CircleHttpResult(503, byteArrayOf())
            assertTrue(runCatching { repo.capabilities(owner) }.isFailure)
            result = CircleHttpResult(200, """{"spaces":[]}""".encodeToByteArray())
            coEvery { transport.publicCapabilities() } returns CircleRawJson.parse("""{"enabled":false}""".encodeToByteArray())
            assertEquals(CircleAvailability.Disabled, repo.capabilities(owner))
        }

    @Test
    fun plaintextImagesUsePrivateSpaceAndModerationSeesTheirAltText() =
        runTest {
            val plainSpace = space.replace(".encrypted/", "/")
            val plainSummary = summary.replace(space, plainSpace)
            val rawCid = CidV1.forRaw("fixture image".encodeToByteArray()).toString()
            val blob = """{"${'$'}type":"blob","ref":{"${'$'}link":"$rawCid"},"mimeType":"image/jpeg","size":13}"""
            val image = """{"alt":"a heron","image":$blob}"""
            val embed = """{"${'$'}type":"app.bsky.embed.images","images":[$image]}"""
            val date = "2026-11-07T12:00:00.000Z"
            val record = """{"${'$'}type":"app.bsky.feed.post","text":"On the river","embed":$embed,"createdAt":"$date"}"""
            val uri = "at://$owner/app.bsky.feed.post/3kcircleid22b"
            val author = """{"did":"$owner","handle":"river.example"}"""
            val post = """{"uri":"$uri","cid":"$rawCid","author":$author,"record":$record,"indexedAt":"2026-11-07T12:00:00.000Z"}"""
            val feed = """{"feed":[{"circle":$plainSummary,"post":{"${'$'}type":"app.bsky.feed.defs#feedViewPost","post":$post}}]}"""
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { _, _ -> CircleHttpResult(200, feed.encodeToByteArray()) }
            every { mls.activeCircleClient(owner) } returns null
            val subject = slot<ModerationSubjectPost>()
            val allowed = ModerationDecision(emptyList(), false)
            val muted = ModerationDecision(listOf(ModerationCause.Muted), false)
            every { moderation.moderatePost(capture(subject)) } returnsMany listOf(allowed, muted)
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val visible = repo.feed(owner, plainSpace).items.single()
            assertEquals("On the river", visible.post?.text)
            assertNull(visible.post?.embed)
            assertEquals(listOf("a heron"), subject.captured.altTexts)
            assertEquals(rawCid, visible.images.single().cid)
            assertEquals(plainSpace, visible.images.single().space)
            val hidden = repo.feed(owner, plainSpace).items.single()
            assertNull(hidden.post)
            assertTrue(hidden.images.isEmpty())
            assertEquals("Hidden by your moderation settings.", hidden.unavailableReason)
        }

    @Test
    fun nativeReadsExactRustRecordsWithBoundOwnerSpaceEpochAndKeyVersion() =
        runTest {
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            val envelope = fixture("rust_circle_post_record")
            val wrapped = fixture("rust_circle_key_record")
            val payload = fixture("swift_circle_post_payload")
            val uri = "at://$owner/blue.catbird.circle.post/3l7post2222aa"
            val epoch = fixture("rust_author_mailbox_keys")
            val pds = "https://author.example.com".toHttpUrl()
            coEvery { transport.authorPds(owner) } returns pds
            coEvery { transport.mailboxRecord(owner, pds, "self") } returns CircleRawJson.parse(epoch.encodeToByteArray())
            val key = ByteArray(32) { 42 }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(key, circleId, 3uL)
            val arguments = slot<CirclePostOpenRequest>()
            every { native.circlePostOpen(capture(arguments)) } answers {
                assertEquals(envelope, arguments.captured.recordJson)
                assertEquals(uri, arguments.captured.postUri)
                assertEquals(owner, arguments.captured.authorDid)
                assertEquals(epoch, arguments.captured.authorEpochJson)
                assertArrayEquals(ByteArray(32) { 42 }, arguments.captured.circleKey)
                payload
            }
            val session =
                CircleBoundSession(owner, {}) { endpoint, params ->
                    assertEquals("blue.catbird.circle.getKeys", endpoint)
                    assertEquals(mapOf("space" to space, "sinceVersion" to "2", "limit" to "1"), params)
                    CircleHttpResult(200, """{"keys":[{"keyVersion":3,"record":$wrapped}]}""".encodeToByteArray())
                }
            val view = CircleRawJson.parse("""{"uri":"$uri","author":{"did":"$owner"},"record":$envelope}""".encodeToByteArray())
            val circle = CircleSummary(CircleRawJson.parse(summary.encodeToByteArray()))
            CirclePostReader(session, transport, mls).use { reader ->
                assertEquals(payload, reader.open(view, circle).raw())
            }
            assertArrayEquals(ByteArray(32), key)
            val wrongKey = ByteArray(32) { 77 }
            every { native.circleKeyOpen(wrapped, space, owner) } returns CircleKeyOpenResult(wrongKey, "3aaaaaaaaaaaa", 3uL)
            CirclePostReader(session, transport, mls).use { reader ->
                assertTrue(runCatching { reader.open(view, circle) }.isFailure)
            }
            assertArrayEquals(ByteArray(32), wrongKey)
        }

    @Test
    fun attachmentVerifiesCidDigestAndGcmTagBeforeReturningImageBytes() {
        val contents = "private pixels".encodeToByteArray()
        val (ciphertext, key, iv) = MLSBlobCrypto.encrypt(contents)
        val cid = CidV1.forRaw(ciphertext).toString()
        val hash =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(ciphertext)
        val session = CircleBoundSession(owner, {}) { _, _ -> error("Unexpected network call") }

        fun image(
            digest: String,
            mediaKey: ByteArray = key,
        ) = CircleImage(
            null,
            null,
            null,
            space,
            owner,
            cid,
            session,
            mediaKey,
            iv,
            digest,
        )
        val digest = MLSBlobCrypto.bytesToHex(hash)
        assertArrayEquals(contents, image(digest).checkedBytes(ciphertext))
        assertTrue(runCatching { image(digest).checkedBytes(ciphertext + 0.toByte()) }.isFailure)
        assertTrue(runCatching { image("0".repeat(64)).checkedBytes(ciphertext) }.isFailure)
        assertTrue(runCatching { image(digest, ByteArray(32)).checkedBytes(ciphertext) }.isFailure)
    }

    @Test
    fun threadOrdersAncestorsBeforeRootAndNestedRepliesWithoutRepeatingRoot() {
        val type = """"${'$'}type":"app.bsky.feed.defs#threadViewPost""""
        val parent = """{$type,"id":"middle","parent":{$type,"id":"old"},"replies":[{"id":"duplicate"}]}"""
        val one = """{$type,"id":"one","replies":[{$type,"id":"two"}]}"""
        val blocked = """{"${'$'}type":"app.bsky.feed.defs#blockedPost","id":"three","replies":[{$type,"id":"hidden"}]}"""
        val raw = """{"id":"root","parent":$parent,"replies":[$one,$blocked]}"""
        val tree = orderedThread(CircleRawJson.parse(raw.encodeToByteArray()))
        assertEquals(listOf("old", "middle", "root", "one", "two", "three"), tree.map { it.first["id"]?.string })
        assertEquals(listOf(0, 0, 0, 1, 2, 1), tree.map { it.second })
    }

    @Test
    fun resolveCapabilitiesCachesByCanonicalDidAndInvalidates() =
        runTest {
            var probes = 0
            every { transport.bind(any()) } returns
                CircleBoundSession(owner, {}) { _, _ ->
                    probes++
                    CircleHttpResult(200, """{"spaces":[]}""".encodeToByteArray())
                }
            coEvery { transport.publicCapabilities() } returns
                CircleRawJson.parse(
                    """{"enabled":true,"protocolRevision":"$CIRCLE_PROTOCOL_REVISION","supportsImages":true}""".encodeToByteArray(),
                )
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            assertNull(repo.observeCapabilities(owner).first())

            val first = repo.resolveCapabilities("$owner#atproto_pds")
            assertEquals(CircleAvailability.Available, first.availability)
            assertEquals(1, probes)
            assertEquals(first, repo.cachedCapabilities(owner))
            assertEquals(first, repo.observeCapabilities(owner).first())

            // Second call hits cache without another network probe.
            val second = repo.resolveCapabilities(owner)
            assertEquals(first, second)
            assertEquals(1, probes)

            // Invalidation clears the entry and forces the next resolve to probe again.
            repo.invalidateCapabilities(owner)
            assertNull(repo.cachedCapabilities(owner))
            assertNull(repo.observeCapabilities(owner).first())
            repo.resolveCapabilities(owner)
            assertEquals(2, probes)
        }

    @Test
    fun resolveCapabilitiesShortCircuitsWhenPdsSpacesUnsupported() =
        runTest {
            every { transport.bind(any()) } answers { error("Should not probe when pdsSupportsSpaces is false") }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))

            val resolved = repo.resolveCapabilities(owner, knownPdsSupportsSpaces = false)
            assertEquals(CircleAvailability.Unsupported, resolved.availability)
            assertEquals(resolved, repo.cachedCapabilities(owner))
            assertEquals(resolved, repo.observeCapabilities(owner).first())
        }

    @Test
    fun sharedKeysAndAuthorsDeduplicateInFlightRequestsAndDecryptConcurrently() =
        runTest {
            val native = mockk<CatbirdMlsClient>()
            every { mls.activeCircleClient(owner) } returns native
            every { moderation.moderatePost(any()) } returns ModerationDecision(emptyList(), false)
            val authorB = "did:plc:peerfixturecirclesbbbbbb"
            val envV3 = fixture("rust_circle_post_record")
            val envV4 = envV3.replace("\"keyVersion\": 3", "\"keyVersion\": 4")
            val wrapV3 = fixture("rust_circle_key_record")
            val wrapV4 = wrapV3.replace("\"keyVersion\": 3", "\"keyVersion\": 4")
            val epoch = CircleRawJson.parse(fixture("rust_author_mailbox_keys").encodeToByteArray())
            val (getKeysCalls, pdsCalls, mailboxCalls) = listOf(AtomicInteger(0), AtomicInteger(0), AtomicInteger(0))
            coEvery { transport.authorPds(any()) } coAnswers {
                pdsCalls.incrementAndGet()
                delay(100)
                if (firstArg<String>() == owner) "https://a.example.com".toHttpUrl() else "https://b.example.com".toHttpUrl()
            }
            coEvery { transport.mailboxRecord(any(), any(), "self") } coAnswers {
                mailboxCalls.incrementAndGet()
                delay(100)
                epoch
            }
            val (key3, key4) = ByteArray(32) { 33 } to ByteArray(32) { 44 }
            every { native.circleKeyOpen(wrapV3, space, owner) } returns CircleKeyOpenResult(key3, circleId, 3uL)
            every { native.circleKeyOpen(wrapV4, space, owner) } returns CircleKeyOpenResult(key4, circleId, 4uL)
            every { native.circlePostOpen(any()) } returns fixture("swift_circle_post_payload")
            val specs =
                listOf(
                    Triple("at://$owner/blue.catbird.circle.post/3l7post2222aa", owner, envV3),
                    Triple("at://$owner/blue.catbird.circle.post/3l7post2222ab", owner, envV3),
                    Triple("at://$authorB/blue.catbird.circle.post/3l7post2222ac", authorB, envV4),
                    Triple("at://$authorB/blue.catbird.circle.post/3l7post2222ad", authorB, envV4),
                )
            val feedItems =
                specs.joinToString(",") { (uri, did, rec) ->
                    """{"circle":$summary,"post":{"${'$'}type":"blue.catbird.circle.defs#encryptedPostView","uri":"$uri",""" +
                        """"cid":"bafyreicid","author":{"did":"$did","handle":"h.example"},"record":$rec,"indexedAt":"2026-11-07T12:00:00.000Z"}}"""
                }
            every { transport.bind(owner) } returns
                CircleBoundSession(owner, {}) { endpoint, params ->
                    if (endpoint == "blue.catbird.circle.getFeed") {
                        CircleHttpResult(200, """{"feed":[$feedItems]}""".encodeToByteArray())
                    } else {
                        getKeysCalls.incrementAndGet()
                        delay(100)
                        val (ver, rec) = if (params["sinceVersion"] == "2") 3 to wrapV3 else 4 to wrapV4
                        CircleHttpResult(200, """{"keys":[{"keyVersion":$ver,"record":$rec}]}""".encodeToByteArray())
                    }
                }
            val repo = CircleReadRepository(transport, mls, moderation, StandardTestDispatcher(testScheduler))
            val start = currentTime
            val page = repo.feed(owner, space)
            val elapsed = currentTime - start
            assertEquals(specs.map { it.first }, page.items.map { it.uri })
            assertEquals(listOf(2, 2, 2), listOf(getKeysCalls.get(), pdsCalls.get(), mailboxCalls.get()))
            assertTrue("Expected concurrent decryption (<= 250ms), took ${elapsed}ms", elapsed <= 250L)
            assertArrayEquals(ByteArray(32), key3)
            assertArrayEquals(ByteArray(32), key4)
        }
}
