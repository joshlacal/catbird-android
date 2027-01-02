package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * `C6` Real Host-JVM UniFFI / JNA + Encrypted SQLCipher Bridge Suite (Zero MockK).
 *
 * Loads the compiled native `libcatbird_mls` dynamic library on the host JVM via JNA
 * (`blue.catbird.mls.*`), verifying UniFFI contract version + API checksums at library
 * init, exercising native DID canonicalization/hashing, identifier validation, Spaces
 * eligibility, pre-cutover artifact wiping, Circle E2EE key generation, live 2-device
 * post-quantum hybrid CPace + ML-KEM-768 OTC pairing (`I16`), SQLCipher 4 page/WAL
 * encryption (`I8`), background handle close/reopen (`I9`), `retireCurrentDevice`,
 * and `signOutAndWipe` with zero MockK mocks.
 */
class CatbirdMlsNativeJnaBridgeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun freshWrappingKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `native JNA library loads verifies UniFFI checksums and validates canonical DID hashes`() {
        // Sanity check our pure-JVM BLAKE3 XOF helper against the official empty-input vector.
        val emptyBlake3Hex =
            Blake3SingleChunk
                .xof(ByteArray(0), 32)
                .joinToString("") { "%02x".format(it) }
        assertEquals(
            "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262",
            emptyBlake3Hex,
        )

        val buildId = getFfiBuildId()
        val buildInfo = getFfiBuildInfo()
        assertTrue("Expected mls-ffi build ID prefix, got: $buildId", buildId.startsWith("mls-ffi-"))
        assertTrue("Expected non-blank FFI build info", buildInfo.isNotBlank())

        val canonicalPlc = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
        val nativeHash = accountDidHashHex(canonicalPlc)
        assertEquals(64, nativeHash.length)
        assertEquals(MlsSdkManager.accountDidHashHex(canonicalPlc), nativeHash)

        // Verify whitespace trimming, did:web host lowercasing, and bare-DID fragment rejection across FFI.
        assertEquals(
            nativeHash,
            accountDidHashHex("  $canonicalPlc  "),
        )
        assertTrue(
            "Fragment-bearing account DID must fail native FFI validation",
            runCatching { accountDidHashHex("  $canonicalPlc#atproto  ") }.isFailure,
        )
        val canonicalWeb = "did:web:alice.example.com"
        val webHash = accountDidHashHex(canonicalWeb)
        assertEquals(
            webHash,
            accountDidHashHex("  did:web:Alice.Example.COM  "),
        )
        assertEquals(MlsSdkManager.accountDidHashHex(canonicalWeb), webHash)
        assertNotEquals(nativeHash, webHash)

        val blankResult = runCatching { accountDidHashHex("   ") }
        assertTrue("Blank DID must fail native FFI validation", blankResult.isFailure)

        // Native ChatV2 grammar validators + BasicCredential builder over JNA.
        val sampleDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val sampleConvoId = "550e8400-e29b-41d4-a716-446655440000"
        chatV2ValidateIdentifier(ChatV2IdentifierKind.BARE_DID, canonicalPlc)
        chatV2ValidateIdentifier(ChatV2IdentifierKind.DEVICE_ID, sampleDeviceId)
        chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, sampleConvoId)

        val upperUuidCheck =
            runCatching {
                chatV2ValidateIdentifier(ChatV2IdentifierKind.DEVICE_ID, sampleDeviceId.uppercase())
            }
        assertTrue("Uppercase UUID must be rejected by native grammar check", upperUuidCheck.isFailure)

        val credential = chatV2BasicCredential(canonicalPlc, sampleDeviceId)
        assertTrue(credential.contains(canonicalPlc) && credential.contains(sampleDeviceId))

        // Native Spaces I15 eligibility + push inline threshold + pre-cutover wipe over JNA.
        val eligibleStatus =
            evaluateSpacesEligibility(
                SpacesEligibilityInput(
                    accountDid = canonicalPlc,
                    pdsEndpoint = "https://swan.catbird.blue",
                    pdsSupportsSpaces = true,
                    grantedOauthScopes = MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES,
                ),
            )
        assertTrue("Native evaluateSpacesEligibility must accept full Wave-2 scopes", eligibleStatus.eligible)
        assertTrue(eligibleStatus.blueskyDmsAvailable)

        val missingInviteLinkStatus =
            evaluateSpacesEligibility(
                SpacesEligibilityInput(
                    accountDid = canonicalPlc,
                    pdsEndpoint = "https://swan.catbird.blue",
                    pdsSupportsSpaces = true,
                    grantedOauthScopes =
                        MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES.map { scope ->
                            scope.replace("&collection=blue.catbird.partridge.inviteLinkSecret", "")
                        },
                ),
            )
        assertFalse(
            "Native evaluateSpacesEligibility must reject mailbox grant missing inviteLinkSecret (3a)",
            missingInviteLinkStatus.eligible,
        )

        val invalidInviteLink =
            runCatching {
                parseInviteLinkUrl("https://catbird.blue/join#not-valid-cbor")
            }
        assertTrue("Native parseInviteLinkUrl must fail closed on malformed fragment", invalidInviteLink.isFailure)

        assertTrue(shouldInlinePushCiphertext(ByteArray(512)))
        assertFalse(shouldInlinePushCiphertext(ByteArray(4096)))

        val wipeRoot = tempFolder.newFolder("native-pre-cutover-wipe")
        val legacySqlite = File(wipeRoot, "mls-legacy.sqlite").apply { writeText("old-mls") }
        val legacyLease = File(wipeRoot, "did.lease").apply { writeText("old-lease") }
        val legacyAccounts = File(wipeRoot, "accounts.json").apply { writeText("{}") }
        val preservedAppDb = File(wipeRoot, "catbird_app_db.sqlite").apply { writeText("keep-app-db") }
        val wipeReport = wipePreCutoverLocalArtifacts(wipeRoot.absolutePath)
        assertEquals(3, wipeReport.removedFiles.size)
        assertFalse(legacySqlite.exists())
        assertFalse(legacyLease.exists())
        assertFalse(legacyAccounts.exists())
        assertTrue("Non-MLS app DB must be preserved by pre-cutover wipe", preservedAppDb.exists())
    }

    @Test
    fun `encrypted SQLCipher CatbirdMlsClient open enroll OTC background retire and delete round-trip on host JVM without MockK`() {
        val storageRoot = tempFolder.newFolder("host-jna-sqlcipher-primary")
        val companionStorageRoot = tempFolder.newFolder("host-jna-sqlcipher-companion")
        val sharedWrappingKey = freshWrappingKey()
        val keyStore = AndroidKeyStoreBridge.inMemoryForTesting(sharedWrappingKey)
        val companionKeyStore = AndroidKeyStoreBridge.inMemoryForTesting(freshWrappingKey())
        val observedEvents = mutableListOf<PlatformChangeEvent>()
        val observer =
            object : PlatformChangeObserver {
                override fun onChange(event: PlatformChangeEvent) {
                    synchronized(observedEvents) {
                        observedEvents += event
                    }
                }
            }

        val rawAliceDid = "  did:web:Alice.Catbird.Blue  "
        val canonicalAliceDid = "did:web:alice.catbird.blue"
        val bobDid = "did:plc:bbbbbbbbbbbbbbbbbbbbbbbb"
        val alicePds = "https://alice.catbird.blue"
        val bobPds = "https://bob.pds.catbird.blue"
        val dsDid = "did:web:mlschat.catbird.blue"
        val dsEndpoint = "https://mlschat.catbird.blue"

        val aliceHash = accountDidHashHex(canonicalAliceDid)
        val bobHash = accountDidHashHex(bobDid)
        val aliceDeviceId = "6f1c2a4e-8b3d-4c7a-9e21-5d0b8f3a7c14"
        val aliceCompanionDeviceId = "a11ce005-0000-4000-8000-000000000099"
        val bobDeviceId = "a3e9d7b2-4f6c-4e18-b5a0-c2d1f8e6b937"

        val transport =
            MlsProtocolTestTransport(
                pdsHostToDid =
                    mapOf(
                        "alice.catbird.blue" to canonicalAliceDid,
                        "bob.pds.catbird.blue" to bobDid,
                    ),
                didToPdsEndpoint =
                    mapOf(
                        canonicalAliceDid to alicePds,
                        bobDid to bobPds,
                    ),
            )

        val aliceClient =
            uniffi.catbird_android_fixture.openFixture(
                config =
                    CatbirdMlsClientConfig(
                        storageRoot = storageRoot.absolutePath,
                        accountDid = rawAliceDid,
                        deviceId = aliceDeviceId,
                        homeDsDid = dsDid,
                        homeDsEndpoint = dsEndpoint,
                        pdsEndpoint = alicePds,
                    ),
                keystore = keyStore,
                transport = transport,
                observer = observer,
            )

        val aliceCompanionClient =
            uniffi.catbird_android_fixture.openFixture(
                config =
                    CatbirdMlsClientConfig(
                        storageRoot = companionStorageRoot.absolutePath,
                        accountDid = canonicalAliceDid,
                        deviceId = aliceCompanionDeviceId,
                        homeDsDid = dsDid,
                        homeDsEndpoint = dsEndpoint,
                        pdsEndpoint = alicePds,
                    ),
                keystore = companionKeyStore,
                transport = transport,
                observer = observer,
            )

        val bobClient =
            uniffi.catbird_android_fixture.openFixture(
                config =
                    CatbirdMlsClientConfig(
                        storageRoot = storageRoot.absolutePath,
                        accountDid = bobDid,
                        deviceId = bobDeviceId,
                        homeDsDid = dsDid,
                        homeDsEndpoint = dsEndpoint,
                        pdsEndpoint = bobPds,
                    ),
                keystore = keyStore,
                transport = transport,
                observer = observer,
            )

        try {
            // 1. Canonical DID + accountDidHash across FFI and per-DID SQLCipher file isolation (I8).
            assertEquals(canonicalAliceDid, aliceClient.accountDid())
            assertEquals(aliceHash, aliceClient.accountDidHash())
            assertEquals(bobDid, bobClient.accountDid())
            assertEquals(bobHash, bobClient.accountDidHash())

            val mlsDir = File(storageRoot, "catbird-mls")
            val aliceDb = File(mlsDir, "$aliceHash.db")
            val bobDb = File(mlsDir, "$bobHash.db")
            assertTrue("Alice hashed SQLCipher DB must exist on disk", aliceDb.isFile)
            assertTrue("Bob hashed SQLCipher DB must exist on disk", bobDb.isFile)

            val allNames = storageRoot.walkTopDown().map { it.name }.toList()
            assertFalse(
                "Zero raw DID substrings permitted in filenames on disk (I8)",
                allNames.any {
                    it.contains("alice.catbird.blue", ignoreCase = true) || it.contains(bobDid)
                },
            )

            // 2. Native device enrollment + Labyrinth OwnerMailbox Space initialization + live 2-device PQ OTC (I16).
            val aliceReceipt = aliceClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue("Labyrinth backup must activate on enrollment", aliceReceipt.labyrinthBackupEnabled)

            val circleKey = aliceClient.circleKeyGenerate()
            assertEquals(32, circleKey.size)
            val derivedPostKey =
                aliceClient.circlePostKey(
                    circleKey = circleKey,
                    circleId = "circle-default",
                    postUri = "at://$canonicalAliceDid/app.bsky.feed.post/3ktestpost01",
                )
            assertEquals(32, derivedPostKey.size)
            assertFalse(circleKey.contentEquals(derivedPostKey))

            val otcOffer = aliceClient.initiateOtcPairing()
            assertEquals(6, otcOffer.sixDigitCode.filter(Char::isDigit).length)

            val companionReceipt = aliceCompanionClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue(companionReceipt.labyrinthBackupEnabled)
            val otcInitiated = aliceCompanionClient.startOtcPairing(otcOffer.sixDigitCode)
            assertTrue("OTC sessionIdHex must be non-blank", otcInitiated.sessionIdHex.isNotBlank())

            aliceClient.respondOtcPairing(otcInitiated.sessionIdHex, null)
            val otcCompletion = aliceCompanionClient.completeOtcPairing(otcOffer.sixDigitCode)
            assertEquals(1184u, otcCompletion.initiatorMlkem768EkLen)
            assertEquals(1088u, otcCompletion.responderMlkem768CtLen)
            assertTrue("Live 2-device OTC completion must advance epoch >= 1", otcCompletion.newEpochSeq >= 1uL)
            transport.assertLiveProtocolExercised()

            // 3. I9 background checkpoint/close + I8 SQLCipher page & WAL encryption check + resume.
            val bgReport = aliceClient.prepareForBackground()
            assertTrue("prepareForBackground must close SQLCipher handle (I9)", bgReport.handleClosed)
            assertTrue(aliceClient.isHandleClosed())

            val rawDbLatin1 = aliceDb.readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(
                "Bytes 0..16 must retain 32-byte plaintext SQLite header for WAL compatibility (I8)",
                rawDbLatin1.startsWith("SQLite format 3\u0000"),
            )
            val aliceWal = File(mlsDir, "$aliceHash.db-wal")
            val rawWalLatin1 = if (aliceWal.isFile) aliceWal.readBytes().toString(Charsets.ISO_8859_1) else ""
            for (secretMarker in listOf(canonicalAliceDid, "openmls_kv", "labyrinth_state", aliceDeviceId)) {
                assertFalse("SQLCipher must encrypt '$secretMarker' in .db", rawDbLatin1.contains(secretMarker))
                assertFalse("SQLCipher must encrypt '$secretMarker' in .db-wal", rawWalLatin1.contains(secretMarker))
            }

            // Opening the same encrypted SQLCipher file with a different wrapping key MUST fail auth.
            val wrongKeyStore = AndroidKeyStoreBridge.inMemoryForTesting(freshWrappingKey())
            val wrongKeyOpen =
                runCatching {
                    uniffi.catbird_android_fixture.openFixture(
                        config =
                            CatbirdMlsClientConfig(
                                storageRoot = storageRoot.absolutePath,
                                accountDid = canonicalAliceDid,
                                deviceId = aliceDeviceId,
                                homeDsDid = dsDid,
                                homeDsEndpoint = dsEndpoint,
                                pdsEndpoint = alicePds,
                            ),
                        keystore = wrongKeyStore,
                        transport = transport,
                        observer = observer,
                    )
                }
            assertTrue("Opening SQLCipher DB with wrong key must fail authentication", wrongKeyOpen.isFailure)

            aliceClient.resumeFromBackground()
            assertFalse(aliceClient.isHandleClosed())

            // 4. Bob enroll -> retireCurrentDevice publishes append-only signed deviceRevocation + wipes local DB & keys.
            val bobReceipt = bobClient.enrollDevice(MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES)
            assertTrue(bobReceipt.labyrinthBackupEnabled)
            bobClient.retireCurrentDevice()
            assertFalse("Bob .db must be deleted by retireCurrentDevice", bobDb.exists())
            assertFalse("Bob .db-wal must be deleted by retireCurrentDevice", File(mlsDir, "$bobHash.db-wal").exists())
            assertTrue(
                "retireCurrentDevice must query getOwnDevices, publish append-only createRecord and revoke on the DS",
                transport.exercisedRoutes().containsAll(
                    listOf(
                        "blue.catbird.chat.getOwnDevices",
                        "com.atproto.repo.createRecord",
                        "blue.catbird.chat.revokeDevice",
                    ),
                ),
            )
            assertTrue(
                "retireCurrentDevice must publish signed blue.catbird.chat.deviceRevocation record on PDS",
                transport.hasRepoRecord(bobDid, "blue.catbird.chat.deviceRevocation", bobDeviceId),
            )

            // 5. Alice signOutAndWipe removes local SQLCipher artifacts and wrapped KeyStore keys.
            aliceClient.signOutAndWipe()
            assertFalse("Alice .db must be deleted by signOutAndWipe", aliceDb.exists())
            assertFalse("Alice .db-wal must be deleted by signOutAndWipe", aliceWal.exists())
            val missingKeyLookup = runCatching { keyStore.loadDbKey(aliceHash) }
            assertTrue("Alice wrapped DB key must be wiped on signOutAndWipe", missingKeyLookup.isFailure)
        } finally {
            runCatching { aliceCompanionClient.close() }
            runCatching { aliceClient.close() }
            runCatching { bobClient.close() }
        }
    }
}
