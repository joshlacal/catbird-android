package blue.catbird.feature.chat.workspaces

import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.feature.chat.ChatMessageItem
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelMemberNamesTest {
    private val alice = "did:plc:alice"
    private val bob = "did:plc:bob"
    private val repository: ProfileRepository = mockk(relaxed = true)
    private val state = MutableStateFlow(WorkspaceUiState())
    private val actions =
        ChannelMemberNameActions(repository, state) { _, onError, block ->
            runBlocking {
                try {
                    block()
                } catch (e: IllegalStateException) {
                    onError(e)
                }
            }
        }

    private fun profile(
        name: String?,
        handle: String?,
    ): MemberEntity =
        mockk(relaxed = true) {
            every { displayName } returns name
            every { this@mockk.handle } returns handle
        }

    private fun message(
        did: String,
        name: String?,
    ) = ChatMessageItem(
        id = did,
        senderDid = did,
        senderName = name,
        text = "hi",
        timestamp = 0L,
        isOwn = false,
        isDelivered = true,
    )

    @Test
    fun `looks up each member once and keeps the names`() {
        every { repository.getMember(alice) } returns flowOf(profile("Alice", "alice.test"))
        every { repository.getMember(bob) } returns flowOf(profile(null, "bob.test"))

        actions.resolve(listOf("$alice#device-1", alice, bob))
        actions.resolve(listOf(alice, bob))

        coVerify(exactly = 1) { repository.fetchProfiles(listOf(alice, bob)) }
        assertEquals("Alice (@alice.test)", state.value.memberNamesByDid[alice]?.fullLabel)
        assertEquals("@bob.test", state.value.memberNamesByDid[bob]?.shortLabel)
    }

    @Test
    fun `a failed lookup is asked for again next time`() {
        every { repository.getMember(alice) } returns flowOf(profile("Alice", null))
        coEvery { repository.fetchProfiles(any()) } throws IllegalStateException("offline") andThen Unit

        actions.resolve(listOf(alice))
        assertTrue(state.value.memberNamesByDid.isEmpty())
        actions.resolve(listOf(alice))

        assertEquals("Alice", state.value.memberNamesByDid[alice]?.shortLabel)
    }

    @Test
    fun `a member without a profile stays eligible for a later lookup`() {
        every { repository.getMember(alice) } returns flowOf(null)

        actions.resolve(listOf(alice))
        actions.resolve(listOf(alice))

        coVerify(exactly = 2) { repository.fetchProfiles(listOf(alice)) }
    }

    @Test
    fun `replaces raw account ids but keeps names that are already known`() {
        val names = mapOf(alice to ChannelMemberName("Alice", "alice.test"))
        val items =
            applyChannelMemberNames(
                listOf(message(alice, alice), message("$alice#phone", null), message(alice, "Ally"), message(bob, bob)),
                names,
            )

        assertEquals(listOf("Alice", "Alice", "Ally", bob), items.map { it.senderName })
    }
}
