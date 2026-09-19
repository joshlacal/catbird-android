package blue.catbird.mls

import blue.catbird.petrel.generated.BlueCatbirdChatDefsConversationState
import blue.catbird.petrel.generated.BlueCatbirdChatDefsDefsParticipantStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CanonicalConversationViewTest {
    private fun fixture(): BlueCatbirdChatDefsConversationState = Json.decodeFromString(
        BlueCatbirdChatDefsConversationState.serializer(),
        requireNotNull(javaClass.getResource("/canonical-conversation-state.json")).readText(),
    )

    @Test
    fun pendingAndAcceptedLeaflessStateRoundTripWithoutLosingConsentEvidence() {
        val pending = fixture()
        for ((status, version) in listOf(
            BlueCatbirdChatDefsDefsParticipantStatus.value_pending to 41,
            BlueCatbirdChatDefsDefsParticipantStatus.value_active to 42,
        )) {
            val state = pending.copy(
                coordinates = pending.coordinates.copy(stateVersion = version),
                snapshotSeq = version + 4,
                participants = pending.participants.mapIndexed { index, participant ->
                    if (index == 1) participant.copy(status = status) else participant
                },
            )
            val view = state.toCanonicalFfiView()
            val restored = Json.decodeFromString(
                BlueCatbirdChatDefsConversationState.serializer(), requireNotNull(view.canonicalStateJson),
            )
            assertEquals(state, restored)
            assertEquals(0, restored.participants[1].leafCount)
            assertEquals(pending.participants[1].invitationProvenance, restored.participants[1].invitationProvenance)
            assertEquals("admin", view.members[0].role)
            assertEquals("member", view.members[1].role)
            assertEquals(state.coordinates.epoch.toULong(), view.epoch)
            assertEquals(MLSBlobCrypto.bytesToHex(state.coordinates.groupId.data), view.groupId)
            assertNull(view.createdAt)
            assertNull(view.updatedAt)
            assertNull(view.name)
            // Public wire names and byte wrappers must remain the actual defs schema.
            val json = Json.parseToJsonElement(requireNotNull(view.canonicalStateJson)).jsonObject
            assertEquals(Json.parseToJsonElement(Json.encodeToString(BlueCatbirdChatDefsConversationState.serializer(), state)), json)
        }
    }

    @Test
    fun localPresentationMetadataRequiresTheSameCanonicalGroup() {
        val state = fixture()
        val local = state.toCanonicalFfiView().copy(
            groupId = "ff".repeat(32), epoch = 999u,
            members = emptyList(), name = "Saved title", description = "Saved description",
            createdAt = "2026-09-01T12:00:00.000Z", canonicalStateJson = null,
        )
        val view = state.toCanonicalFfiView(local)
        assertNull(view.name)
        assertNull(view.description)
        assertNull(view.avatarUrl)
        val sameGroup = state.toCanonicalFfiView(local.copy(groupId = MLSBlobCrypto.bytesToHex(state.coordinates.groupId.data)))
        assertEquals("Saved title", sameGroup.name)
        assertEquals("Saved description", sameGroup.description)
        assertNull(view.createdAt)
        assertNull(view.updatedAt)
        assertEquals(state.coordinates.epoch.toULong(), view.epoch)
        assertEquals(MLSBlobCrypto.bytesToHex(state.coordinates.groupId.data), view.groupId)
        assertEquals(state.participants.size, view.members.size)
        assertEquals(state, Json.decodeFromString(BlueCatbirdChatDefsConversationState.serializer(), requireNotNull(view.canonicalStateJson)))
    }

    @Test
    fun malformedCoordinateAndForeignLocalDisplayAreRejected() {
        val state = fixture()
        assertThrows(OrchestratorBridgeException.InvalidInput::class.java) {
            state.copy(coordinates = state.coordinates.copy(epoch = -1)).toCanonicalFfiView()
        }
        assertThrows(OrchestratorBridgeException.InvalidInput::class.java) {
            state.toCanonicalFfiView(state.toCanonicalFfiView().copy(conversationId = "44444444-4444-4444-9444-444444444444"))
        }
    }
    @Test
    fun directRequestStateSurvivesHostProjectionWithoutBecomingAdmissionAuthority() {
        val base = Json.parseToJsonElement(Json.encodeToString(
            BlueCatbirdChatDefsConversationState.serializer(), fixture())).jsonObject
        val request = Json.parseToJsonElement("""{
            "requestId":"55555555-5555-4555-9555-555555555555",
            "firstMessageId":"66666666-6666-4666-9666-666666666666",
            "senderDid":"did:plc:aaaaaaaaaaaaaaaaaaaaaaaa",
            "recipientDid":"did:plc:bbbbbbbbbbbbbbbbbbbbbbbb",
            "consent":"incomingPending","importUntil":"2026-09-20T00:00:00.000Z",
            "contextHash":{"${'$'}bytes":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="},
            "preparationDigest":{"${'$'}bytes":"AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="}
        }""")
        val state = Json.decodeFromJsonElement(BlueCatbirdChatDefsConversationState.serializer(),
            JsonObject(base + ("directRequest" to request)))
        val projected = state.toCanonicalFfiView()
        val restored = Json.decodeFromString(BlueCatbirdChatDefsConversationState.serializer(),
            requireNotNull(projected.canonicalStateJson))
        assertEquals(state.directRequest, restored.directRequest)
        assertEquals(state.participants, restored.participants)
        assertEquals("66666666-6666-4666-9666-666666666666", restored.directRequest?.firstMessageId)
    }

    @Test fun groupInvitationConsentRequiresExactPendingOwnerAndGroupPolicy() {
        val state = fixture()
        val owner = state.participants[1].userDid.toString()
        val cid = state.coordinates.conversationId
        assertEquals(true, state.isPendingGroupInvitation(cid, owner))
        assertEquals(false, state.isPendingGroupInvitation(cid, state.participants[0].userDid.toString()))
        assertEquals(false, state.isPendingGroupInvitation("44444444-4444-4444-9444-444444444444", owner))
        for (participant in listOf(state.participants[1].copy(leafCount = 1),
            state.participants[1].copy(invitationProvenance = null),
            state.participants[1].copy(status = BlueCatbirdChatDefsDefsParticipantStatus.value_active))) {
            assertEquals(false, state.copy(participants = listOf(state.participants[0], participant)).isPendingGroupInvitation(cid, owner))
        }
    }

}
