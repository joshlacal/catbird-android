package blue.catbird.mls

import android.app.Application
import androidx.room.Room
import blue.catbird.data.local.db.MLSDatabase
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.di.DatabaseProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class NativeConversationProjectionStoreTest {
    private val owner = "did:plc:aaaaaaaaaaaaaaaaaaaaaaaa"
    private val id = "11111111-1111-4111-9111-111111111111"
    private val group = ByteArray(32) { it.toByte() }
    private val groupID = ConversationIdentity.encodeGroupID(group)
    private val fence = ProjectionLifecycleFence(3, 41)
    private fun view(epoch: Long = 9): JsonObject = buildJsonObject {
        put("groupId", groupID); put("conversationId", id); put("epoch", epoch)
        put("members", buildJsonArray { add(buildJsonObject { put("did", owner); put("role", "admin") }) })
        put("metadata", JsonNull); put("createdAt", JsonNull); put("updatedAt", JsonNull)
        put("canonicalState", Json.parseToJsonElement(requireNotNull(javaClass.getResource("/canonical-conversation-state.json")).readText()))
    }
    private fun request(view: JsonObject? = view(), aliases: List<ProjectionAliasAuthority> = emptyList(), lifecycle: ProjectionLifecycleFence = fence) =
        Json.encodeToString(ProjectionCommitInput.serializer(), ProjectionCommitInput(owner, if (view == null) "replay" else "live", view, aliases, lifecycle))
    private fun alias() = ProjectionAliasAuthority(owner, id, groupID, groupID, groupID, 9, 7, fence, ProjectionLifecycleFence())
    private fun database() = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MLSDatabase::class.java).build()
    private fun store(db: MLSDatabase) = NativeConversationProjectionStore(mockk<DatabaseProvider> { every { getDatabase(owner) } returns db })
    private fun result(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun nativeOverlayRetiresExactAliasAtomicallyAndPreservesEncryptedHistoryAcrossReplay() = runTest {
        val db = database(); val store = store(db)
        try {
            db.conversationDao().insertConversationAbort(ConversationEntity(groupID, owner, group, 7, createdAt = Date(0), updatedAt = Date(0)))
            db.messageDao().insertMessage(MessageEntity(messageID = "kept-message", currentUserDID = owner, conversationID = groupID,
                senderDID = owner, sentAt = Date(0), epoch = 7, sequenceNumber = 1, payloadEncrypted = byteArrayOf(9, 8, 7)))
            store.setNativeState(owner, FfiGroupState(groupID, groupID, 9uL, listOf(owner))) {}
            assertEquals(7L, db.conversationDao().getConversation(groupID)?.epoch)
            assertEquals(9uL, store.nativeState(owner, groupID)?.epoch)
            val retired = result(store.commit(owner, request(aliases = listOf(alias()))) {})
            assertEquals("retired", retired.getValue("type").jsonPrimitive.content)
            assertNull(db.conversationDao().getConversation(groupID))
            assertEquals(9L, db.conversationDao().getConversation(id)?.epoch)
            val message = requireNotNull(db.messageDao().getMessage("kept-message"))
            assertEquals(id, message.conversationID)
            assertArrayEquals(byteArrayOf(9, 8, 7), message.payloadEncrypted)
            assertEquals(groupID, message.cryptoBindingConversationID)
            assertNotNull(db.canonicalProjectionDao().view(owner, id))
            assertNotNull(db.canonicalProjectionDao().alias(owner, groupID))
            val replay = result(store.commit(owner, request(null, listOf(alias()))) {})
            assertEquals("alreadyAbsent", replay.getValue("type").jsonPrimitive.content)
            assertEquals(0, replay.getValue("affectedRows").jsonPrimitive.int)
            assertEquals(1, db.messageDao().getMessageCount(id))
        } finally { db.close() }
    }

    @Test fun staleLifecycleMissingNativeAuthorityAndResetPendingWriteNothing() = runTest {
        val db = database(); val store = store(db)
        try {
            db.conversationDao().insertConversationAbort(ConversationEntity(groupID, owner, group, 7, createdAt = Date(0), updatedAt = Date(0)))
            assertEquals("fenceMismatch", result(store.commit(owner, request(aliases = listOf(alias()))) {}).getValue("type").jsonPrimitive.content)
            assertNull(db.conversationDao().getConversation(id))
            assertNotNull(db.conversationDao().getConversation(groupID))
            store.setNativeState(owner, FfiGroupState(groupID, id, 9uL, listOf(owner))) {}
            store.commit(owner, request(aliases = listOf(alias()))) {}
            val retained = db.canonicalProjectionDao().view(owner, id)
            val root = view().toMutableMap()
            val policy = root.getValue("canonicalState").jsonObject.toMutableMap()
            val coordinates = policy.getValue("coordinates").jsonObject.toMutableMap()
            coordinates["stateVersion"] = JsonPrimitive(40); policy["coordinates"] = JsonObject(coordinates); root["canonicalState"] = JsonObject(policy)
            assertEquals("fenceMismatch", result(store.commit(owner, request(JsonObject(root), lifecycle = fence.copy(stateVersion = 40))) {}).getValue("type").jsonPrimitive.content)
            assertEquals(retained, db.canonicalProjectionDao().view(owner, id))
            val row = requireNotNull(db.conversationDao().getConversation(id))
            db.conversationDao().updateConversationExact(row.copy(resetPending = true, resetPendingGeneration = 4, resetPendingTargetGroupId = "ff".repeat(32)))
            assertEquals("fenceMismatch", result(store.commit(owner, request()) {}).getValue("type").jsonPrimitive.content)
            assertTrue(db.conversationDao().getConversation(id)!!.resetPending)
            assertEquals(retained, db.canonicalProjectionDao().view(owner, id))
        } finally { db.close() }
    }

    @Test fun accountChangeAtCommitRollsBackCanonicalMembersAndProtectedProof() = runTest {
        val db = database(); val store = store(db)
        try {
            var checks = 0
            assertTrue(runCatching { store.commit(owner, request()) { checks++; check(checks < 3) { "Account changed" } } }.isFailure)
            assertNull(db.conversationDao().getConversation(id))
            assertNull(db.canonicalProjectionDao().view(owner, id))
            assertTrue(db.memberDao().getMembersList(id).isEmpty())
        } finally { db.close() }
    }
}
