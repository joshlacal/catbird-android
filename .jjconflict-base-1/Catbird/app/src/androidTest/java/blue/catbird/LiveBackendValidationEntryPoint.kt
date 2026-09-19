package blue.catbird

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.repository.SearchRepository
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSMessageProcessor
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LiveBackendValidationEntryPoint {
    fun messageProcessor(): MLSMessageProcessor
    fun authRepository(): AuthRepository
    fun atProtoClient(): ATProtoClient
    fun profileRepository(): ProfileRepository
    fun mlsClient(): MLSClient
    fun searchRepository(): SearchRepository
    fun blueskyConversationRepository(): blue.catbird.data.repository.BlueskyConversationRepository
    fun directRequestRepository(): blue.catbird.mls.DirectRequestRepository
}
