package blue.catbird.feature.profile

import android.content.Context
import blue.catbird.data.auth.SessionData
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SelfProfileRecord
import blue.catbird.domain.model.ProfileDetailed
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditProfileViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val profileRepository = mockk<ProfileRepository>(relaxed = true)
    private val sessionManager = mockk<SessionManager>()
    private val context = mockk<Context>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var viewModel: EditProfileViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        every { sessionManager.getSession() } returns SessionData(
            did = "did:plc:alice",
            email = "alice@example.com",
            handle = "alice.bsky.social"
        )

        coEvery { profileRepository.getProfile("did:plc:alice") } returns Result.success(
            ProfileDetailed(
                did = "did:plc:alice",
                handle = "alice.bsky.social",
                displayName = "Alice",
                description = "Existing description",
                avatarUrl = "https://example.com/avatar.jpg",
                bannerUrl = "https://example.com/banner.jpg",
                followersCount = 0,
                followsCount = 0,
                postsCount = 0,
                isFollowing = false,
                isFollowedBy = false,
                followUri = null,
                isBlocked = false,
                blockUri = null,
                isMuted = false,
                labels = emptyList(),
                indexedAt = null
            )
        )

        coEvery { profileRepository.getSelfProfileRecord() } returns Result.success(
            SelfProfileRecord(
                cid = "bafy-existing-cid",
                record = JsonObject(
                    mapOf(
                        "\$type" to JsonPrimitive("app.bsky.actor.profile"),
                        "displayName" to JsonPrimitive("Alice"),
                        "description" to JsonPrimitive("Existing description"),
                        "extraKey" to JsonPrimitive("extraValue")
                    )
                )
            )
        )

        coEvery { profileRepository.updateProfileRecord(any(), any()) } returns Result.success(Unit)

        viewModel = EditProfileViewModel(
            profileRepository = profileRepository,
            sessionManager = sessionManager,
            json = json,
            context = context
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `save issues putRecord with swapRecord cid and mutated displayName while preserving unrelated JSON keys`() = runTest {
        // Advance clock to allow initial load to complete
        advanceUntilIdle()

        // Assert initial values are loaded correctly
        val initialState = viewModel.uiState.value
        assertEquals("Alice", initialState.displayName)
        assertEquals("Existing description", initialState.description)
        assertEquals("https://example.com/avatar.jpg", initialState.avatarUrl)
        assertEquals("https://example.com/banner.jpg", initialState.bannerUrl)

        // Mutate displayName
        viewModel.onDisplayNameChanged("Alice Mutated")
        viewModel.onDescriptionChanged("Existing description mutated")

        // Trigger save
        viewModel.saveProfile()
        advanceUntilIdle()

        // Capture updateProfileRecord parameters
        val recordSlot = slot<JsonObject>()
        val swapRecords = mutableListOf<String?>()

        coVerify {
            profileRepository.updateProfileRecord(
                capture(recordSlot),
                captureNullable(swapRecords)
            )
        }

        val capturedRecord = recordSlot.captured
        assertEquals("bafy-existing-cid", swapRecords.single())
        assertEquals("Alice Mutated", capturedRecord["displayName"]?.jsonPrimitive?.contentOrNull)
        assertEquals("Existing description mutated", capturedRecord["description"]?.jsonPrimitive?.contentOrNull)
        
        // Assert the extra key survives (preserving unknown fields of the record you did not edit)
        assertEquals("extraValue", capturedRecord["extraKey"]?.jsonPrimitive?.contentOrNull)
        
        // Ensure success state was set
        assertTrue(viewModel.uiState.value.saveSuccess)
    }
}
