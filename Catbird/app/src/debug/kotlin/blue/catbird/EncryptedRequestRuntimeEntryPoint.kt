package blue.catbird

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.AuthRepository
import blue.catbird.di.DatabaseProvider
import blue.catbird.mls.CanonicalDeviceAuthBinding
import blue.catbird.mls.DirectRequestRepository
import blue.catbird.mls.MLSClient
import blue.catbird.mls.MLSMessageProcessor
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface EncryptedRequestRuntimeEntryPoint {
    fun gatewayStore(): AndroidGatewaySessionStore
    fun accounts(): AccountManager
    fun auth(): AuthRepository
    fun mls(): MLSClient
    fun binding(): CanonicalDeviceAuthBinding
    fun requests(): DirectRequestRepository
    fun messages(): MLSMessageProcessor
    fun databases(): DatabaseProvider
}
