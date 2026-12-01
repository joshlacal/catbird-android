package blue.catbird.di

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.feature.settings.DeviceManagementGateway
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LiveValidationEntryPoint {
    // TODO: reconnect — fun messagingRepository(): MessagingRepository
    fun authRepository(): AuthRepository
    fun atProtoClient(): ATProtoClient
    fun profileRepository(): ProfileRepository
    fun deviceManagementGateway(): DeviceManagementGateway
    // TODO: reconnect — fun mlsClient(): MLSClient
    // TODO: reconnect — fun mlsApiClient(): MLSAPIClient
}
