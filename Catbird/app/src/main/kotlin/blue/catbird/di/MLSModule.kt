package blue.catbird.di

import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.feature.settings.DeviceManagementGateway
import blue.catbird.feature.settings.MlsDeviceManagementGateway
import blue.catbird.mls.ConvoSnapshot
import blue.catbird.mls.MLSGraphBlockPublisher
import blue.catbird.mls.MLSGroupEnumerator
import blue.catbird.mls.MlsSdkManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Singleton

/**
 * Clean-slate Hilt bindings for MLS block coordination and Labyrinth device management.
 */
@Module
@InstallIn(SingletonComponent::class)
object MLSModule {
    @Provides
    @Singleton
    fun provideDeviceManagementGateway(impl: MlsDeviceManagementGateway): DeviceManagementGateway = impl

    @Provides
    @Singleton
    fun provideMLSGroupEnumerator(
        sdkManager: MlsSdkManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): MLSGroupEnumerator =
        object : MLSGroupEnumerator {
            override suspend fun listConversationSnapshots(): List<ConvoSnapshot> =
                withContext(ioDispatcher) {
                    sdkManager.conversationsFlow.value
                        .filterNot { convo -> sdkManager.isWorkspaceChannel(convo.conversationID) }
                        .map { convo ->
                            val dids = sdkManager.getMembersSnapshot(convo.conversationID).map { it.did }
                            ConvoSnapshot(id = convo.conversationID, memberDids = dids)
                        }
                }

            override suspend fun leaveConversation(convoId: String) {
                sdkManager.leaveConversation(convoId)
            }
        }

    @Provides
    @Singleton
    fun provideMLSGraphBlockPublisher(
        profileRepository: ProfileRepository,
        moderationRepository: ModerationRepository,
        sdkManager: MlsSdkManager,
    ): MLSGraphBlockPublisher =
        object : MLSGraphBlockPublisher {
            override suspend fun blockUser(did: String) {
                profileRepository.blockUser(did).getOrThrow()
                sdkManager.addLocalBlockedDid(did)
            }

            override suspend fun unblockUser(did: String) {
                val blockUri = findBlockRecordUri(did) ?: return
                profileRepository.unblockUser(blockUri).getOrThrow()
                sdkManager.removeLocalBlockedDid(did)
            }

            override suspend fun listOwnBlocks(): Set<String> {
                val dids = LinkedHashSet<String>()
                var cursor: String? = null
                do {
                    val page = moderationRepository.getBlockedAccounts(cursor).getOrElse { break }
                    page.profiles.forEach { dids += it.did }
                    cursor = page.cursor
                } while (!cursor.isNullOrBlank())
                sdkManager.syncLocalBlockedDids(dids)
                return dids
            }

            private suspend fun findBlockRecordUri(did: String): String? {
                return profileRepository
                    .getProfile(did)
                    .getOrNull()
                    ?.viewer
                    ?.blocking
            }
        }
}
