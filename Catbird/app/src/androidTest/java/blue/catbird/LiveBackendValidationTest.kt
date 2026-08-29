package blue.catbird

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.repository.BlueskyConversationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.domain.model.TypeaheadProfile
import blue.catbird.feature.chat.NewConversationViewModel
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.mls.MLSStorageCoordinator
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Date

@RunWith(AndroidJUnit4::class)
class LiveBackendValidationTest {
    private lateinit var userDid: String
    private lateinit var messageProcessor: MLSMessageProcessor
    private lateinit var authRepository: AuthRepository
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var profileRepository: ProfileRepository
    private lateinit var searchRepository: SearchRepository
    private lateinit var blueskyRepository: BlueskyConversationRepository
    private lateinit var mlsClient: MLSClient
    private lateinit var conversationDao: ConversationDao
    private lateinit var messageDao: MessageDao

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val session = SessionManager(context).getGatewaySession()
        assumeTrue(
            "Live backend validation requires an authenticated gateway session on the emulator",
            session != null
        )

        userDid = session!!.did

        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            LiveBackendValidationEntryPoint::class.java
        )
        messageProcessor = entryPoint.messageProcessor()
        authRepository = entryPoint.authRepository()
        atProtoClient = entryPoint.atProtoClient()
        profileRepository = entryPoint.profileRepository()
        mlsClient = entryPoint.mlsClient()
        searchRepository = entryPoint.searchRepository()
        blueskyRepository = entryPoint.blueskyConversationRepository()

        val callbackUrl = "https://catbird.blue/oauth/callback#session_id=${session.gatewaySessionId}"
        runCatching { authRepository.completeGatewayLogin(callbackUrl) }
        if (authRepository.authState.value !is AuthState.Authenticated) {
            atProtoClient.restoreGatewaySession(
                sessionId = session.gatewaySessionId,
                did = session.did,
                handle = session.handle
            )
        }
        mlsClient.ensureContext(userDid, MLSStorageCoordinator.currentRevision(userDid))

        val database = DatabaseProvider(context).getDatabase(userDid)
        conversationDao = database.conversationDao()
        messageDao = database.messageDao()
    }

    @Test
    fun sendMessagePersistsDeliveredMessageInHealthyCatConversation() = runBlocking {
        val healthyConversations = conversationDao.getAllConversationsList(userDid)
            .filter { it.isActive && !it.needsRejoin }
        assertTrue("Expected at least one healthy conversation for live send validation", healthyConversations.isNotEmpty())

        val failures = mutableListOf<String>()
        for (conversation in healthyConversations) {
            assertFalse("Healthy conversation unexpectedly requires rejoin", conversation.needsRejoin)

            val message = "live-send-${System.currentTimeMillis()}"
            val sendResult = runCatching {
                messageProcessor.sendMessage(
                    conversationId = conversation.conversationID,
                    text = message
                )
            }

            if (sendResult.isFailure) {
                failures += "${conversation.title ?: conversation.conversationID}: ${sendResult.exceptionOrNull()?.message}"
                continue
            }

            val latest = waitForLatestMessage(conversation.conversationID, message, 30_000)
            if (latest == null) {
                failures += "${conversation.title ?: conversation.conversationID}: message did not persist"
                continue
            }

            assertEquals("Persisted message plaintext mismatch", message, latest.plaintext)
            assertTrue("Persisted message was not marked sent", latest.isSent)
            assertTrue("Persisted message was not marked delivered", latest.isDelivered)
            return@runBlocking
        }

        fail("MLSMessageProcessor.sendMessage failed for all healthy conversations: ${failures.joinToString()}")
    }

    @Test
    fun searchUsersAndCreateConversationThroughViewModel() = runBlocking {
        val existingConversationIds = conversationDao.getAllConversationsList(userDid)
            .map { it.conversationID }
            .toSet()

        val viewModel = NewConversationViewModel(
            searchRepository = searchRepository,
            blueskyRepository = blueskyRepository,
            mlsClient = mlsClient,
            ioDispatcher = kotlinx.coroutines.Dispatchers.IO
        )

        val uniqueTitle = "Live Validation ${System.currentTimeMillis()}"
        viewModel.updateGroupName(uniqueTitle)
        viewModel.updateQuery("josh.uno")

        val selectedProfile = waitForSearchResult(viewModel, 20_000)
        assertNotNull("Expected positive user search results for josh.uno", selectedProfile)

        viewModel.selectParticipant(selectedProfile!!)
        viewModel.createConversation()

        val createdConversation = waitForCreatedConversation(existingConversationIds, uniqueTitle, 30_000)
        assertNotNull("Expected a newly created conversation in Room", createdConversation)
        assertEquals(uniqueTitle, createdConversation!!.title)
    }

    private fun waitForLatestMessage(
        conversationId: String,
        expectedPlaintext: String,
        timeoutMs: Long
    ): MessageEntity? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val latest = runBlocking { messageDao.getLatestMessage(conversationId) }
            if (latest?.plaintext == expectedPlaintext) {
                return latest
            }
            Thread.sleep(500)
        }
        return null
    }

    private fun waitForSearchResult(
        viewModel: NewConversationViewModel,
        timeoutMs: Long
    ): TypeaheadProfile? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val state = viewModel.uiState.value
            if (state.searchResults.isNotEmpty()) {
                return state.searchResults.first()
            }
            if (state.error != null) {
                throw AssertionError("Search failed: ${state.error}")
            }
            Thread.sleep(250)
        }
        return null
    }

    private fun waitForCreatedConversation(
        existingConversationIds: Set<String>,
        title: String,
        timeoutMs: Long
    ): ConversationEntity? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val created = runBlocking {
                conversationDao.getAllConversationsList(userDid)
                    .firstOrNull { it.conversationID !in existingConversationIds && it.title == title }
            }
            if (created != null) {
                return created
            }
            Thread.sleep(500)
        }
        return null
    }
}
