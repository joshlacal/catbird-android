package blue.catbird

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.messaging.MessagingRepository
import blue.catbird.petrel.client.ATProtoClient
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LiveBackendValidationEntryPoint {
    fun messagingRepository(): MessagingRepository
    fun authRepository(): AuthRepository
    fun atProtoClient(): ATProtoClient
}
