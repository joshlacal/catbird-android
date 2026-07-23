package blue.catbird.services.mls

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSService @Inject constructor(
    private val mlsClient: MLSClient,
    private val conversationManager: MLSConversationManager
) {
    suspend fun initialize() {
        // Initialization logic
    }
}
