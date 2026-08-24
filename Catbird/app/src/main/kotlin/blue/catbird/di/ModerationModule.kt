package blue.catbird.di

import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ModerationRepositoryImpl
import blue.catbird.petrel.client.ATProtoClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ModerationModule {

    @Provides
    @Singleton
    fun provideModerationRepository(
        atProtoClient: ATProtoClient,
        authRepository: AuthRepository,
        accountManager: AccountManager,
    ): ModerationRepository {
        return ModerationRepositoryImpl(atProtoClient, authRepository, accountManager)
    }
}
