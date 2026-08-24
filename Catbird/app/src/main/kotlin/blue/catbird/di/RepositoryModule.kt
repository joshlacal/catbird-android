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
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        preferencesRepository: blue.catbird.data.prefs.PreferencesRepository,
        settingsRepository: blue.catbird.data.settings.SettingsRepository
    ): blue.catbird.data.repository.SearchRepository {
        return blue.catbird.data.repository.SearchRepositoryImpl(
            atProtoClient = atProtoClient,
            preferencesRepository = preferencesRepository,
            settingsRepository = settingsRepository
        )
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
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        moderationEngine: blue.catbird.services.moderation.ModerationEngine,
        preferencesRepository: blue.catbird.data.prefs.PreferencesRepository,
    ): blue.catbird.data.repository.NotificationRepository {
        return blue.catbird.data.repository.NotificationRepositoryImpl(
            atProtoClient = atProtoClient,
            moderationEngine = moderationEngine,
            preferencesRepository = preferencesRepository,
        )
    }
    @Provides
    @Singleton
    fun provideNotificationPrefsRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        accountManager: blue.catbird.data.auth.AccountManager,
        @blue.catbird.di.ApplicationScope scope: kotlinx.coroutines.CoroutineScope,
    ): blue.catbird.data.repository.NotificationPrefsRepository {
        return blue.catbird.data.repository.NotificationPrefsRepositoryImpl(
            context = context,
            atProtoClient = atProtoClient,
            accountManager = accountManager,
            scope = scope,
        )
    }
    @Provides
    @Singleton
    fun provideActivitySubscriptionRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        accountManager: blue.catbird.data.auth.AccountManager,
    ): blue.catbird.data.repository.ActivitySubscriptionRepository {
        return blue.catbird.data.repository.ActivitySubscriptionRepositoryImpl(
            atProtoClient = atProtoClient,
            accountManager = accountManager,
        )
    }
    @Provides
    @Singleton
    fun provideFeedRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        cachedPostDao: blue.catbird.data.local.dao.CachedPostDao,
        feedCursorDao: blue.catbird.data.local.dao.FeedCursorDao,
        moderationEngine: blue.catbird.services.moderation.ModerationEngine,
        preferencesRepository: blue.catbird.data.prefs.PreferencesRepository,
        feedSourceFactory: blue.catbird.data.feed.FeedSourceFactory,
    ): blue.catbird.data.repository.FeedRepository {
        return blue.catbird.data.repository.FeedRepositoryImpl(
            atProtoClient = atProtoClient,
            cachedPostDao = cachedPostDao,
            feedCursorDao = feedCursorDao,
            moderationEngine = moderationEngine,
            preferencesRepository = preferencesRepository,
            feedSourceFactory = feedSourceFactory,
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
    fun provideListSubscriptionRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager,
        listRepository: blue.catbird.data.repository.ListRepository,
    ): blue.catbird.data.repository.ListSubscriptionRepository {
        return blue.catbird.data.repository.ListSubscriptionRepositoryImpl(
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            listRepository = listRepository,
        )
    }

    @Provides
    @Singleton
    fun provideStarterPackRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager,
        listRepository: blue.catbird.data.repository.ListRepository,
    ): blue.catbird.data.repository.StarterPackRepository {
        return blue.catbird.data.repository.StarterPackRepositoryImpl(
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            listRepository = listRepository,
        )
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
        accountManager: blue.catbird.data.auth.AccountManager,
    ): blue.catbird.data.auth.AuthRepository {
        return blue.catbird.data.auth.AuthRepository(
            context = context,
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            databaseProvider = databaseProvider,
            gatewaySessionStore = gatewaySessionStore,
            accountManager = accountManager,
        )
    }

    @Provides
    @Singleton
    fun provideAccountManager(
        gatewaySessionStore: blue.catbird.data.auth.AndroidGatewaySessionStore,
        sessionManager: blue.catbird.data.auth.SessionManager,
    ): blue.catbird.data.auth.AccountManager {
        return blue.catbird.data.auth.AccountManager(
            gatewaySessionStore = gatewaySessionStore,
            sessionManager = sessionManager,
        )
    }

    @Provides
    @Singleton
    fun provideSettingsRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ): blue.catbird.data.settings.SettingsRepository {
        return blue.catbird.data.settings.SettingsRepository(context)
    }

    @Provides
    @Singleton
    fun providePreferencesRepository(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        dao: blue.catbird.data.local.dao.PreferencesCacheDao,
        authRepository: blue.catbird.data.auth.AuthRepository,
        settingsRepository: blue.catbird.data.settings.SettingsRepository,
        @blue.catbird.di.ApplicationScope scope: kotlinx.coroutines.CoroutineScope
    ): blue.catbird.data.prefs.PreferencesRepository {
        return blue.catbird.data.prefs.PreferencesRepository(
            context = context,
            atProtoClient = atProtoClient,
            dao = dao,
            authRepository = authRepository,
            settingsRepository = settingsRepository,
            scope = scope
        )
    }

    @Provides
    @Singleton
    fun providePostLookupRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): blue.catbird.data.repository.PostLookupRepository {
        return blue.catbird.data.repository.PostLookupRepositoryImpl(
            atProtoClient = atProtoClient,
            ioDispatcher = ioDispatcher,
        )
    }

    @Provides
    @Singleton
    fun provideChatSettingsRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
        sessionManager: blue.catbird.data.auth.SessionManager,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): blue.catbird.data.repository.ChatSettingsRepository {
        return blue.catbird.data.repository.ChatSettingsRepositoryImpl(
            atProtoClient = atProtoClient,
            sessionManager = sessionManager,
            ioDispatcher = ioDispatcher,
        )
    }

    @Provides
    @Singleton
    fun provideLanguageIdentifierProvider(
        impl: blue.catbird.feature.composer.MlKitLanguageIdentifierProvider
    ): blue.catbird.feature.composer.LanguageIdentifierProvider {
        return impl
    }
    @Provides
    @Singleton
    fun provideBookmarkRepository(
        impl: blue.catbird.data.repository.BookmarkRepositoryImpl
    ): blue.catbird.data.repository.BookmarkRepository {
        return impl
    }

    @Provides
    @Singleton
    fun provideAccountRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
    ): blue.catbird.data.account.AccountRepository {
        return blue.catbird.data.account.AccountRepository(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideNotificationDeclarationRepository(
        atProtoClient: blue.catbird.petrel.client.ATProtoClient,
    ): blue.catbird.data.account.NotificationDeclarationRepository {
        return blue.catbird.data.account.NotificationDeclarationRepository(atProtoClient)
    }

    @Provides
    @Singleton
    fun provideLabelerRepository(
        impl: blue.catbird.data.repository.LabelerRepositoryImpl
    ): blue.catbird.data.repository.LabelerRepository {
        return impl
    }

    @Provides
    @Singleton
    fun provideVerificationRepository(
        impl: blue.catbird.data.repository.VerificationRepositoryImpl
    ): blue.catbird.data.repository.VerificationRepository {
        return impl
    }
}
