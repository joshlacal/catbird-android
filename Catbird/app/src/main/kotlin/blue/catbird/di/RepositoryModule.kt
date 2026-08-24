package blue.catbird.di

import blue.catbird.data.local.db.dao.MemberDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import javax.inject.Singleton

/**
 * Hilt module providing repository dependencies
 *
 * This module is installed in the SingletonComponent, meaning all provided
 * dependencies will be singletons scoped to the application lifecycle.
 *
 * Repositories act as the single source of truth for data, coordinating
 * between local (Room) and remote (Petrel ATProto client) data sources and
 * exposing a clean API to the UI layer. MLS conversation data does not go
 * through this module — it flows through the Rust orchestrator's storage
 * callbacks (see blue.catbird.mls.MLSPlatformLayer) into MLSDatabase DAOs.
 */
@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {

    /**
     * Provides SearchRepository singleton
     */
    @Provides
    @Singleton
    fun provideSearchRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.SearchRepository {
        return blue.catbird.data.repository.SearchRepositoryImpl(atProtoClient)
    }

    /**
     * Provides ProfileRepository singleton
     */
    @Provides
    @Singleton
    fun provideProfileRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        memberDao: MemberDao
    ): blue.catbird.data.repository.ProfileRepository {
        return blue.catbird.data.repository.ProfileRepositoryImpl(atProtoClient, memberDao)
    }

    /**
     * Provides ThreadRepository singleton for fetching post threads,
     * likes, reposts, and quotes.
     */
    @Provides
    @Singleton
    fun provideThreadRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.ThreadRepository {
        return blue.catbird.data.repository.ThreadRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideBlueskyConversationRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): blue.catbird.data.repository.BlueskyConversationRepository {
        return blue.catbird.data.repository.BlueskyConversationRepositoryImpl(
            atProtoClient = atProtoClient,
            ioDispatcher = ioDispatcher
        )
    }

    @Provides
    @Singleton
    fun provideNotificationRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient
    ): blue.catbird.data.repository.NotificationRepository {
        return blue.catbird.data.repository.NotificationRepositoryImpl(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideFeedRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        cachedPostDao: blue.catbird.data.local.dao.CachedPostDao,
        feedCursorDao: blue.catbird.data.local.dao.FeedCursorDao,
    ): blue.catbird.data.repository.FeedRepository {
        return blue.catbird.data.repository.FeedRepositoryImpl(
            atProtoClient = atProtoClient,
            cachedPostDao = cachedPostDao,
            feedCursorDao = feedCursorDao,
        )
    }

    @Provides
    @Singleton
    fun provideListRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager
    ): blue.catbird.data.repository.ListRepository {
        return blue.catbird.data.repository.ListRepositoryImpl(atProtoClient, sessionManager)
    }

    @Provides
    @Singleton
    fun provideSessionManager(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context
    ): blue.catbird.data.auth.SessionManager {
        return blue.catbird.data.auth.SessionManager(context)
    }

    @Provides
    @Singleton
    fun provideAuthRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager,
        databaseProvider: DatabaseProvider,
        gatewaySessionStore: blue.catbird.data.auth.AndroidGatewaySessionStore,
    ): blue.catbird.data.auth.AuthRepository {
        return blue.catbird.data.auth.AuthRepository(
            context = context,
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            databaseProvider = databaseProvider,
            gatewaySessionStore = gatewaySessionStore,
        )
    }

    @Provides
    @Singleton
    fun provideSettingsRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ): blue.catbird.data.settings.SettingsRepository {
        return blue.catbird.data.settings.SettingsRepository(context)
    }
}
