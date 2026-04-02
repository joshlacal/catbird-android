package blue.catbird.di

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.services.mls.MLSAPIClient
import blue.catbird.services.mls.MLSClient
import com.atproto.client.ATProtoClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LiveValidationEntryPoint {
    fun messagingRepository(): MessagingRepository
    fun authRepository(): AuthRepository
    fun atProtoClient(): ATProtoClient
    fun profileRepository(): ProfileRepository
    fun mlsClient(): MLSClient
    fun mlsApiClient(): MLSAPIClient
}
