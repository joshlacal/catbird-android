package blue.catbird.services.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileShadowManagerTest {

    private val manager = ProfileShadowManager()

    @Test
    fun blocking_a_did_adds_to_filteredAuthorDids() {
        manager.update("did:plc:spammer") { it.copy(blockingUri = ShadowUri.Pending) }
        assertTrue(manager.filteredAuthorDids.value.contains("did:plc:spammer"))

        manager.update("did:plc:spammer") { it.copy(blockingUri = ShadowUri.Set("at://did:plc:me/app.bsky.graph.block/123")) }
        assertTrue(manager.filteredAuthorDids.value.contains("did:plc:spammer"))

        manager.update("did:plc:spammer") { it.copy(blockingUri = ShadowUri.Cleared) }
        assertTrue(!manager.filteredAuthorDids.value.contains("did:plc:spammer"))
    }
}
