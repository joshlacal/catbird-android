package blue.catbird.feature.chat

import blue.catbird.mls.DirectRequestRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf

/** Explicit ordinary-conversation classification for tests unrelated to request consent. */
internal fun ordinaryConversationRequests(): DirectRequestRepository = mockk(relaxed = true) {
    every { owner() } returns "did:plc:test"
    every { observeOwner() } returns flowOf("did:plc:test")
    coEvery { ordinarySendAllowed(any(), any()) } returns true
    coEvery { hydrate(any()) } returns emptyList()
    every { observe(any()) } returns flowOf(null)
    every { observeRequests() } returns flowOf(emptyList())
    every { observeDrafts() } returns flowOf(emptyList())
}
