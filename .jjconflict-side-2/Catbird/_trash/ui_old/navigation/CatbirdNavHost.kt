package blue.catbird.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import blue.catbird.ui.CatbirdAppState
import blue.catbird.ui.auth.LoginScreen
import blue.catbird.ui.composer.NewConversationSheet
import blue.catbird.ui.conversation.AddMemberScreen
import blue.catbird.ui.conversation.AdminDashboardScreen
import blue.catbird.ui.conversation.ChatRequestsScreen
import blue.catbird.ui.conversation.ConversationDetailScreen
import blue.catbird.ui.conversation.ConversationListScreen
import blue.catbird.ui.conversation.GroupDetailScreen
import blue.catbird.ui.profile.EditProfileScreen
import blue.catbird.ui.profile.FollowersScreen
import blue.catbird.ui.profile.FollowingScreen
import blue.catbird.ui.profile.ProfileScreen
import blue.catbird.ui.chat.BlueskyConversationListScreen
import blue.catbird.ui.chat.BlueskyConversationScreen
import blue.catbird.ui.chat.BlueskyNewMessageScreen
import blue.catbird.ui.settings.SettingsScreen
import blue.catbird.ui.settings.AppearanceSettingsScreen
import blue.catbird.ui.settings.ContentPreferencesScreen
import blue.catbird.ui.settings.NotificationPreferencesScreen
import blue.catbird.ui.settings.AccountSettingsScreen
import blue.catbird.ui.lists.CreateListScreen
import blue.catbird.ui.lists.ListDetailScreen
import blue.catbird.ui.lists.ListsScreen
import blue.catbird.ui.thread.ThreadScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.feed.FeedScreen
import blue.catbird.ui.media.FullscreenImageViewer
import blue.catbird.ui.media.VideoPlayerScreen
import blue.catbird.ui.post.PostComposerScreen
import blue.catbird.domain.model.ReplyRef
import blue.catbird.domain.model.QuoteRef
import blue.catbird.domain.model.FeedPost

/**
 * Main navigation host for the Catbird app.
 *
 * Defines all composable routes, transitions, and navigation callbacks.
 *
 * @param navController The navigation controller
 * @param appState Central app state holder (used for typed navigation helpers)
 * @param modifier Optional modifier
 * @param startDestination Initial destination (defaults to Home feed)
 */
@Composable
fun CatbirdNavHost(
    navController: NavHostController,
    appState: CatbirdAppState,
    modifier: Modifier = Modifier,
    startDestination: String = CatbirdNavigation.START_DESTINATION,
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = { defaultEnterTransition() },
        exitTransition = { defaultExitTransition() },
        popEnterTransition = { defaultPopEnterTransition() },
        popExitTransition = { defaultPopExitTransition() },
    ) {
        // -----------------------------------------------------------------
        // Authentication
        // -----------------------------------------------------------------
        authenticationScreen(
            onNavigateToHome = {
                navController.navigate(CatbirdNavigation.START_DESTINATION) {
                    popUpTo(CatbirdNavigation.Authentication.route) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )

        // -----------------------------------------------------------------
        // Tab roots
        // -----------------------------------------------------------------
        homeFeedScreen(
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
            onNavigateToHashtag = { tag ->
                navController.navigate(CatbirdNavigation.HashtagView.createRoute(tag))
            },
            onReplyToPost = { post ->
                navController.navigate(
                    CatbirdNavigation.PostComposer.createReplyRoute(
                        parentUri = post.uri,
                        parentCid = post.cid,
                        rootUri = post.uri,
                        rootCid = post.cid,
                        authorHandle = post.author.handle,
                        parentText = post.text.take(200),
                    )
                )
            },
        )

        searchScreen(
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
            onNavigateToHashtag = { tag ->
                navController.navigate(CatbirdNavigation.HashtagView.createRoute(tag))
            },
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
        )

        notificationsScreen(
            appState = appState,
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
        )

        myProfileScreen(
            onNavigateToSettings = {
                navController.navigate(CatbirdNavigation.Settings.route)
            },
            onNavigateToEditProfile = {
                navController.navigate(CatbirdNavigation.EditProfile.route)
            },
            onNavigateToFollowers = { did ->
                navController.navigate(CatbirdNavigation.Followers.createRoute(did))
            },
            onNavigateToFollowing = { did ->
                navController.navigate(CatbirdNavigation.Following.createRoute(did))
            },
            onNavigateToLists = {
                navController.navigate(CatbirdNavigation.Lists.route)
            },
            onNavigateToAuth = {
                navController.navigate(CatbirdNavigation.Authentication.route) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )

        // -----------------------------------------------------------------
        // MLS conversation routes (existing)
        // -----------------------------------------------------------------
        conversationListScreen(
            appState = appState,
            onNavigateToConversation = { conversationId ->
                navController.navigate(CatbirdNavigation.ConversationDetail.createRoute(conversationId))
            },
            onNavigateToNewConversation = {
                navController.navigate(CatbirdNavigation.NewConversation.createRoute())
            },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did ?: ""))
            },
            onNavigateToSettings = {
                navController.navigate(CatbirdNavigation.Settings.route)
            },
            onNavigateToChatRequests = {
                navController.navigate(CatbirdNavigation.ChatRequests.route)
            },
            onNavigateToBlueskyConversation = { convoId ->
                navController.navigate(CatbirdNavigation.BlueskyConversation.createRoute(convoId))
            },
            onNavigateToBlueskyNewMessage = {
                navController.navigate(CatbirdNavigation.BlueskyNewMessage.route)
            },
        )

        conversationDetailScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
            onNavigateToGroupDetail = { conversationId ->
                navController.navigate(CatbirdNavigation.GroupDetail.createRoute(conversationId))
            },
        )

        groupDetailScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToAddMember = { conversationId ->
                navController.navigate(CatbirdNavigation.AddMember.createRoute(conversationId))
            },
            onLeaveConversation = {
                navController.popBackStack(CatbirdNavigation.ConversationList.route, inclusive = false)
            },
            onNavigateToAdminDashboard = { conversationId ->
                navController.navigate(CatbirdNavigation.AdminDashboard.createRoute(conversationId))
            },
        )

        adminDashboardScreen(onNavigateBack = { navController.popBackStack() })

        chatRequestsScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToConversation = { conversationId ->
                navController.navigate(CatbirdNavigation.ConversationDetail.createRoute(conversationId))
            },
        )

        addMemberScreen(onNavigateBack = { navController.popBackStack() })

        newConversationScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToConversation = { conversationId ->
                navController.navigate(CatbirdNavigation.ConversationDetail.createRoute(conversationId)) {
                    popUpTo(CatbirdNavigation.ConversationList.route)
                }
            },
        )

        // -----------------------------------------------------------------
        // Bluesky DM routes
        // -----------------------------------------------------------------
        blueskyConversationScreen(onNavigateBack = { navController.popBackStack() })
        blueskyNewMessageScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToConversation = { conversationId ->
                navController.navigate(CatbirdNavigation.BlueskyConversation.createRoute(conversationId)) {
                    popUpTo(CatbirdNavigation.ConversationList.route)
                }
            },
        )

        // -----------------------------------------------------------------
        // Feed / post detail routes (placeholder)
        // -----------------------------------------------------------------
        postDetailScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
            onNavigateToThread = { uri ->
                navController.navigate(CatbirdNavigation.ThreadView.createRoute(uri))
            },
        )

        threadViewScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
            onNavigateToThread = { uri ->
                navController.navigate(CatbirdNavigation.ThreadView.createRoute(uri))
            },
        )

        // -----------------------------------------------------------------
        // Profile detail routes (placeholder)
        // -----------------------------------------------------------------
        profileDetailScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToFollowers = { did ->
                navController.navigate(CatbirdNavigation.Followers.createRoute(did))
            },
            onNavigateToFollowing = { did ->
                navController.navigate(CatbirdNavigation.Following.createRoute(did))
            },
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
        )

        editProfileScreen(onNavigateBack = { navController.popBackStack() })

        followersScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
        )

        followingScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
        )

        // -----------------------------------------------------------------
        // Discovery routes (placeholder)
        // -----------------------------------------------------------------
        hashtagViewScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
        )

        listsScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToListDetail = { uri ->
                navController.navigate(CatbirdNavigation.ListDetail.createRoute(uri))
            },
            onNavigateToCreateList = {
                navController.navigate(CatbirdNavigation.CreateList.route)
            },
        )

        listDetailScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
            onNavigateToEditList = { uri ->
                navController.navigate(CatbirdNavigation.EditList.createRoute(uri))
            },
            onNavigateToAddMemberToList = { listUri ->
                navController.navigate(CatbirdNavigation.AddMemberToList.createRoute(listUri))
            },
        )

        listFeedScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToPostDetail = { uri ->
                navController.navigate(CatbirdNavigation.PostDetail.createRoute(uri))
            },
            onNavigateToProfile = { did ->
                navController.navigate(CatbirdNavigation.ProfileDetail.createRoute(did))
            },
        )

        createListScreen(onNavigateBack = { navController.popBackStack() })

        editListScreen(onNavigateBack = { navController.popBackStack() })

        addMemberToListScreen(onNavigateBack = { navController.popBackStack() })

        // -----------------------------------------------------------------
        // Media viewer routes
        // -----------------------------------------------------------------
        fullscreenImageViewerScreen(onNavigateBack = { navController.popBackStack() })
        videoPlayerScreen(onNavigateBack = { navController.popBackStack() })

        // -----------------------------------------------------------------
        // Utility routes
        // -----------------------------------------------------------------
        legacyProfileScreen(
            onNavigateToSettings = {
                navController.navigate(CatbirdNavigation.Settings.route)
            },
            onNavigateToAuth = {
                navController.navigate(CatbirdNavigation.Authentication.route) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )

        settingsScreen(
            onNavigateBack = { navController.popBackStack() },
            onNavigateToAppearance = {
                navController.navigate(CatbirdNavigation.AppearanceSettings.route)
            },
            onNavigateToContent = {
                navController.navigate(CatbirdNavigation.ContentPreferences.route)
            },
            onNavigateToNotifications = {
                navController.navigate(CatbirdNavigation.NotificationPreferences.route)
            },
            onNavigateToAccount = {
                navController.navigate(CatbirdNavigation.AccountSettings.route)
            },
            onNavigateToMutedAccounts = {
                navController.navigate(CatbirdNavigation.MutedAccounts.route)
            },
            onNavigateToBlockedAccounts = {
                navController.navigate(CatbirdNavigation.BlockedAccounts.route)
            },
            onNavigateToAuth = {
                navController.navigate(CatbirdNavigation.Authentication.route) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            },
        )

        appearanceSettingsScreen(onNavigateBack = { navController.popBackStack() })
        contentPreferencesScreen(onNavigateBack = { navController.popBackStack() })
        notificationPreferencesScreen(onNavigateBack = { navController.popBackStack() })
        accountSettingsScreen(onNavigateBack = { navController.popBackStack() })

        // -----------------------------------------------------------------
        // Post composer
        // -----------------------------------------------------------------
        postComposerScreen(
            onNavigateBack = { navController.popBackStack() },
        )
    }
}

// ==========================================================================
// Placeholder composable used for screens not yet implemented
// ==========================================================================

@Composable
private fun PlaceholderScreen(screenName: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = "$screenName — Coming Soon")
    }
}

// ==========================================================================
// NavGraphBuilder extensions — one per route
// ==========================================================================

// ── Auth ──────────────────────────────────────────────────────────────────

private fun NavGraphBuilder.authenticationScreen(onNavigateToHome: () -> Unit) {
    composable(route = CatbirdNavigation.Authentication.route) {
        LoginScreen(onAuthSuccess = onNavigateToHome)
    }
}

// ── Tab roots ─────────────────────────────────────────────────────────────

private fun NavGraphBuilder.homeFeedScreen(
    onNavigateToPostDetail: (String) -> Unit,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToHashtag: (String) -> Unit,
    onReplyToPost: (FeedPost) -> Unit,
) {
    composable(
        route = CatbirdNavigation.HomeFeed.route,
        enterTransition = { fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(200)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(200)) },
    ) {
        FeedScreen(
            onNavigateToPostDetail = onNavigateToPostDetail,
            onNavigateToProfile = onNavigateToProfile,
            onReplyToPost = onReplyToPost,
        )
    }
}

private fun NavGraphBuilder.searchScreen(
    onNavigateToProfile: (String) -> Unit,
    onNavigateToHashtag: (String) -> Unit,
    onNavigateToPostDetail: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.Search.route,
        enterTransition = { fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(200)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(200)) },
    ) {
        blue.catbird.ui.search.SearchScreen(
            onNavigateToProfile = onNavigateToProfile,
            onNavigateToHashtag = onNavigateToHashtag,
            onNavigateToPostDetail = onNavigateToPostDetail,
        )
    }
}

private fun NavGraphBuilder.notificationsScreen(
    appState: CatbirdAppState,
    onNavigateToPostDetail: (String) -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.Notifications.route,
        enterTransition = { fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(200)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(200)) },
    ) {
        val viewModel: blue.catbird.ui.notifications.NotificationsViewModel =
            androidx.hilt.navigation.compose.hiltViewModel()
        val unreadCount by viewModel.unreadCount.collectAsStateWithLifecycle()
        androidx.compose.runtime.LaunchedEffect(unreadCount) {
            appState.setUnreadNotificationCount(unreadCount)
        }
        blue.catbird.ui.notifications.NotificationsScreen(
            onNavigateToPostDetail = onNavigateToPostDetail,
            onNavigateToProfile = onNavigateToProfile,
            viewModel = viewModel,
        )
    }
}

private fun NavGraphBuilder.myProfileScreen(
    onNavigateToSettings: () -> Unit,
    onNavigateToEditProfile: () -> Unit,
    onNavigateToFollowers: (String) -> Unit,
    onNavigateToFollowing: (String) -> Unit,
    onNavigateToLists: () -> Unit,
    onNavigateToAuth: () -> Unit,
) {
    composable(
        route = CatbirdNavigation.MyProfile.route,
        enterTransition = { fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(200)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(200)) },
    ) {
        ProfileScreen(
            onNavigateToSettings = onNavigateToSettings,
            onNavigateToEditProfile = onNavigateToEditProfile,
            onNavigateToFollowers = onNavigateToFollowers,
            onNavigateToFollowing = onNavigateToFollowing,
            onLogout = onNavigateToAuth,
        )
    }
}

// ── MLS conversation routes ──────────────────────────────────────────────

private fun NavGraphBuilder.conversationListScreen(
    appState: CatbirdAppState,
    onNavigateToConversation: (String) -> Unit,
    onNavigateToNewConversation: () -> Unit,
    onNavigateToProfile: (String?) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToChatRequests: () -> Unit,
    onNavigateToBlueskyConversation: (String) -> Unit,
    onNavigateToBlueskyNewMessage: () -> Unit,
) {
    composable(
        route = CatbirdNavigation.ConversationList.route,
        enterTransition = { fadeIn(tween(200)) },
        exitTransition = { fadeOut(tween(200)) },
        popEnterTransition = { fadeIn(tween(200)) },
        popExitTransition = { fadeOut(tween(200)) },
    ) {
        blue.catbird.ui.chat.ChatTabScreen(
            onMlsConversationClick = onNavigateToConversation,
            onNewMlsConversationClick = onNavigateToNewConversation,
            onSettingsClick = onNavigateToSettings,
            onChatRequestsClick = onNavigateToChatRequests,
            onBlueskyConversationClick = onNavigateToBlueskyConversation,
            onNewBlueskyMessageClick = onNavigateToBlueskyNewMessage,
            onUnreadCountChanged = { count -> appState.setUnreadMessageCount(count) },
        )
    }
}

private fun NavGraphBuilder.conversationDetailScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToGroupDetail: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.ConversationDetail.route,
        arguments = CatbirdNavigation.ConversationDetail.arguments,
    ) { backStackEntry ->
        val conversationId = CatbirdNavigation.ConversationDetail.fromEntry(backStackEntry)
        ConversationDetailScreen(
            conversationId = conversationId,
            onNavigateBack = onNavigateBack,
            onNavigateToGroupDetail = onNavigateToGroupDetail,
        )
    }
}

private fun NavGraphBuilder.groupDetailScreen(
    onNavigateBack: () -> Unit,
    onNavigateToAddMember: (String) -> Unit,
    onLeaveConversation: () -> Unit,
    onNavigateToAdminDashboard: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.GroupDetail.route,
        arguments = CatbirdNavigation.GroupDetail.arguments,
    ) { backStackEntry ->
        val conversationId = CatbirdNavigation.GroupDetail.fromEntry(backStackEntry)
        GroupDetailScreen(
            conversationId = conversationId,
            onNavigateBack = onNavigateBack,
            onNavigateToAddMember = onNavigateToAddMember,
            onLeaveConversation = onLeaveConversation,
            onNavigateToAdminDashboard = onNavigateToAdminDashboard,
        )
    }
}

private fun NavGraphBuilder.adminDashboardScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.AdminDashboard.route,
        arguments = CatbirdNavigation.AdminDashboard.arguments,
    ) { backStackEntry ->
        val conversationId = CatbirdNavigation.AdminDashboard.fromEntry(backStackEntry)
        AdminDashboardScreen(
            conversationId = conversationId,
            onNavigateBack = onNavigateBack,
        )
    }
}

private fun NavGraphBuilder.chatRequestsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (String) -> Unit,
) {
    composable(route = CatbirdNavigation.ChatRequests.route) {
        ChatRequestsScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToConversation = onNavigateToConversation,
        )
    }
}

private fun NavGraphBuilder.addMemberScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.AddMember.route,
        arguments = CatbirdNavigation.AddMember.arguments,
    ) { backStackEntry ->
        val conversationId = CatbirdNavigation.AddMember.fromEntry(backStackEntry)
        AddMemberScreen(
            conversationId = conversationId,
            onNavigateBack = onNavigateBack,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun NavGraphBuilder.newConversationScreen(
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.NewConversation.route,
        arguments = CatbirdNavigation.NewConversation.arguments,
        enterTransition = { bottomSheetEnterTransition() },
        exitTransition = { bottomSheetExitTransition() },
        popEnterTransition = { bottomSheetEnterTransition() },
        popExitTransition = { bottomSheetExitTransition() },
    ) {
        NewConversationSheet(
            onDismiss = onNavigateBack,
            onConversationCreated = onNavigateToConversation,
        )
    }
}

// ── Bluesky DM routes ────────────────────────────────────────────────────

private fun NavGraphBuilder.blueskyConversationScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.BlueskyConversation.route,
        arguments = CatbirdNavigation.BlueskyConversation.arguments,
    ) { backStackEntry ->
        val id = CatbirdNavigation.BlueskyConversation.fromEntry(backStackEntry)
        BlueskyConversationScreen(
            conversationId = id,
            onNavigateBack = onNavigateBack,
        )
    }
}

private fun NavGraphBuilder.blueskyNewMessageScreen(
    onNavigateBack: () -> Unit,
    onNavigateToConversation: (String) -> Unit,
) {
    composable(route = CatbirdNavigation.BlueskyNewMessage.route) {
        BlueskyNewMessageScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToConversation = onNavigateToConversation,
        )
    }
}

// ── Feed / post detail routes (placeholder) ──────────────────────────────

private fun NavGraphBuilder.postDetailScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToThread: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.PostDetail.route,
        arguments = CatbirdNavigation.PostDetail.arguments,
    ) { backStackEntry ->
        val uri = CatbirdNavigation.PostDetail.fromEntry(backStackEntry)
        ThreadScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToProfile = onNavigateToProfile,
            onNavigateToThread = onNavigateToThread,
        )
    }
}

private fun NavGraphBuilder.threadViewScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToThread: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.ThreadView.route,
        arguments = CatbirdNavigation.ThreadView.arguments,
    ) { backStackEntry ->
        val uri = CatbirdNavigation.ThreadView.fromEntry(backStackEntry)
        ThreadScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToProfile = onNavigateToProfile,
            onNavigateToThread = onNavigateToThread,
        )
    }
}

// ── Profile detail routes ────────────────────────────────────────────────

private fun NavGraphBuilder.profileDetailScreen(
    onNavigateBack: () -> Unit,
    onNavigateToFollowers: (String) -> Unit,
    onNavigateToFollowing: (String) -> Unit,
    onNavigateToPostDetail: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.ProfileDetail.route,
        arguments = CatbirdNavigation.ProfileDetail.arguments,
    ) { backStackEntry ->
        val did = CatbirdNavigation.ProfileDetail.fromEntry(backStackEntry)
        ProfileScreen(
            userDid = did,
            onNavigateBack = onNavigateBack,
            onNavigateToFollowers = onNavigateToFollowers,
            onNavigateToFollowing = onNavigateToFollowing,
            onNavigateToProfile = { profileDid ->
                // Navigate to another profile detail
                onNavigateToPostDetail(profileDid)
            },
        )
    }
}

private fun NavGraphBuilder.editProfileScreen(onNavigateBack: () -> Unit) {
    composable(route = CatbirdNavigation.EditProfile.route) {
        EditProfileScreen(onNavigateBack = onNavigateBack)
    }
}

private fun NavGraphBuilder.followersScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.Followers.route,
        arguments = CatbirdNavigation.Followers.arguments,
    ) { backStackEntry ->
        FollowersScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToProfile = onNavigateToProfile,
        )
    }
}

private fun NavGraphBuilder.followingScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.Following.route,
        arguments = CatbirdNavigation.Following.arguments,
    ) { backStackEntry ->
        FollowingScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToProfile = onNavigateToProfile,
        )
    }
}

// ── Discovery routes (placeholder) ───────────────────────────────────────

private fun NavGraphBuilder.hashtagViewScreen(
    onNavigateBack: () -> Unit,
    onNavigateToPostDetail: (String) -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.HashtagView.route,
        arguments = CatbirdNavigation.HashtagView.arguments,
    ) { backStackEntry ->
        val tag = CatbirdNavigation.HashtagView.fromEntry(backStackEntry) ?: ""
        blue.catbird.ui.search.HashtagScreen(
            tag = tag,
            onNavigateBack = onNavigateBack,
            onNavigateToPostDetail = onNavigateToPostDetail,
            onNavigateToProfile = onNavigateToProfile,
        )
    }
}

private fun NavGraphBuilder.listsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToListDetail: (String) -> Unit,
    onNavigateToCreateList: () -> Unit,
) {
    composable(route = CatbirdNavigation.Lists.route) {
        ListsScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToListDetail = onNavigateToListDetail,
            onNavigateToCreateList = onNavigateToCreateList,
        )
    }
}

private fun NavGraphBuilder.listDetailScreen(
    onNavigateBack: () -> Unit,
    onNavigateToProfile: (String) -> Unit,
    onNavigateToPostDetail: (String) -> Unit,
    onNavigateToEditList: (String) -> Unit,
    onNavigateToAddMemberToList: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.ListDetail.route,
        arguments = CatbirdNavigation.ListDetail.arguments,
    ) { backStackEntry ->
        val uri = CatbirdNavigation.ListDetail.fromEntry(backStackEntry)
        ListDetailScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToProfile = onNavigateToProfile,
            onNavigateToPostDetail = onNavigateToPostDetail,
            onNavigateToEditList = onNavigateToEditList,
            onNavigateToAddMemberToList = onNavigateToAddMemberToList,
        )
    }
}

private fun NavGraphBuilder.listFeedScreen(
    onNavigateBack: () -> Unit,
    onNavigateToPostDetail: (String) -> Unit,
    onNavigateToProfile: (String) -> Unit,
) {
    composable(
        route = CatbirdNavigation.ListFeed.route,
        arguments = CatbirdNavigation.ListFeed.arguments,
    ) { backStackEntry ->
        val uri = CatbirdNavigation.ListFeed.fromEntry(backStackEntry)
        PlaceholderScreen("List Feed")
    }
}

private fun NavGraphBuilder.createListScreen(onNavigateBack: () -> Unit) {
    composable(route = CatbirdNavigation.CreateList.route) {
        CreateListScreen(onNavigateBack = onNavigateBack)
    }
}

private fun NavGraphBuilder.editListScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.EditList.route,
        arguments = CatbirdNavigation.EditList.arguments,
    ) {
        CreateListScreen(onNavigateBack = onNavigateBack)
    }
}

private fun NavGraphBuilder.addMemberToListScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.AddMemberToList.route,
        arguments = CatbirdNavigation.AddMemberToList.arguments,
    ) { backStackEntry ->
        val listUri = CatbirdNavigation.AddMemberToList.fromEntry(backStackEntry)
        PlaceholderScreen("Add Member to List")
    }
}

// ── Media viewer routes ──────────────────────────────────────────────────

private fun NavGraphBuilder.fullscreenImageViewerScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.FullscreenImageViewer.route,
        arguments = CatbirdNavigation.FullscreenImageViewer.arguments,
    ) { backStackEntry ->
        val imageIndex = CatbirdNavigation.FullscreenImageViewer.fromEntry(backStackEntry)
        // TODO: pass actual image data via shared state or navigation argument
        FullscreenImageViewer(
            images = emptyList(),
            initialIndex = imageIndex,
            onDismiss = onNavigateBack,
        )
    }
}

private fun NavGraphBuilder.videoPlayerScreen(onNavigateBack: () -> Unit) {
    composable(
        route = CatbirdNavigation.VideoPlayer.route,
        arguments = CatbirdNavigation.VideoPlayer.arguments,
    ) { backStackEntry ->
        val videoUrl = CatbirdNavigation.VideoPlayer.fromEntry(backStackEntry)
        VideoPlayerScreen(
            videoUrl = videoUrl,
            onDismiss = onNavigateBack,
        )
    }
}

// ── Utility routes ───────────────────────────────────────────────────────

private fun NavGraphBuilder.legacyProfileScreen(
    onNavigateToSettings: () -> Unit,
    onNavigateToAuth: () -> Unit,
) {
    composable(
        route = CatbirdNavigation.Profile.route,
        arguments = CatbirdNavigation.Profile.arguments,
    ) {
        ProfileScreen(
            onNavigateToSettings = onNavigateToSettings,
            onLogout = onNavigateToAuth,
        )
    }
}

private fun NavGraphBuilder.settingsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToAppearance: () -> Unit,
    onNavigateToContent: () -> Unit,
    onNavigateToNotifications: () -> Unit,
    onNavigateToAccount: () -> Unit,
    onNavigateToMutedAccounts: () -> Unit,
    onNavigateToBlockedAccounts: () -> Unit,
    onNavigateToAuth: () -> Unit,
) {
    composable(route = CatbirdNavigation.Settings.route) {
        SettingsScreen(
            onNavigateBack = onNavigateBack,
            onNavigateToAppearance = onNavigateToAppearance,
            onNavigateToContent = onNavigateToContent,
            onNavigateToNotifications = onNavigateToNotifications,
            onNavigateToAccount = onNavigateToAccount,
            onNavigateToMutedAccounts = onNavigateToMutedAccounts,
            onNavigateToBlockedAccounts = onNavigateToBlockedAccounts,
            onNavigateToAuth = onNavigateToAuth,
        )
    }
}

private fun NavGraphBuilder.appearanceSettingsScreen(onNavigateBack: () -> Unit) {
    composable(route = CatbirdNavigation.AppearanceSettings.route) {
        AppearanceSettingsScreen(onNavigateBack = onNavigateBack)
    }
}

private fun NavGraphBuilder.contentPreferencesScreen(onNavigateBack: () -> Unit) {
    composable(route = CatbirdNavigation.ContentPreferences.route) {
        ContentPreferencesScreen(onNavigateBack = onNavigateBack)
    }
}

private fun NavGraphBuilder.notificationPreferencesScreen(onNavigateBack: () -> Unit) {
    composable(route = CatbirdNavigation.NotificationPreferences.route) {
        NotificationPreferencesScreen(onNavigateBack = onNavigateBack)
    }
}

private fun NavGraphBuilder.accountSettingsScreen(onNavigateBack: () -> Unit) {
    composable(route = CatbirdNavigation.AccountSettings.route) {
        AccountSettingsScreen(onNavigateBack = onNavigateBack)
    }
}

// ==========================================================================
// Transition helpers
// ==========================================================================

private fun AnimatedContentTransitionScope<NavBackStackEntry>.defaultEnterTransition(): EnterTransition =
    slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Left,
        animationSpec = tween(300),
    ) + fadeIn(animationSpec = tween(300))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.defaultExitTransition(): ExitTransition =
    slideOutOfContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Left,
        animationSpec = tween(300),
    ) + fadeOut(animationSpec = tween(300))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.defaultPopEnterTransition(): EnterTransition =
    slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Right,
        animationSpec = tween(300),
    ) + fadeIn(animationSpec = tween(300))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.defaultPopExitTransition(): ExitTransition =
    slideOutOfContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Right,
        animationSpec = tween(300),
    ) + fadeOut(animationSpec = tween(300))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.bottomSheetEnterTransition(): EnterTransition =
    slideIntoContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Up,
        animationSpec = tween(400),
    ) + fadeIn(animationSpec = tween(400))

private fun AnimatedContentTransitionScope<NavBackStackEntry>.bottomSheetExitTransition(): ExitTransition =
    slideOutOfContainer(
        towards = AnimatedContentTransitionScope.SlideDirection.Down,
        animationSpec = tween(400),
    ) + fadeOut(animationSpec = tween(400))

// ── Post composer ─────────────────────────────────────────────────────────

private fun NavGraphBuilder.postComposerScreen(
    onNavigateBack: () -> Unit,
) {
    composable(
        route = CatbirdNavigation.PostComposer.route,
        arguments = CatbirdNavigation.PostComposer.arguments,
        enterTransition = { bottomSheetEnterTransition() },
        exitTransition = { bottomSheetExitTransition() },
        popEnterTransition = { bottomSheetEnterTransition() },
        popExitTransition = { bottomSheetExitTransition() },
    ) { entry ->
        val replyUri = entry.arguments?.getString("replyUri")
        val replyCid = entry.arguments?.getString("replyCid")
        val replyRootUri = entry.arguments?.getString("replyRootUri")
        val replyRootCid = entry.arguments?.getString("replyRootCid")
        val replyAuthor = entry.arguments?.getString("replyAuthor")?.decodeRouteParam()
        val replyText = entry.arguments?.getString("replyText")?.decodeRouteParam()

        val quoteUri = entry.arguments?.getString("quoteUri")
        val quoteCid = entry.arguments?.getString("quoteCid")
        val quoteAuthor = entry.arguments?.getString("quoteAuthor")?.decodeRouteParam()
        val quoteText = entry.arguments?.getString("quoteText")?.decodeRouteParam()

        val replyRef = if (replyUri != null && replyCid != null) {
            ReplyRef(
                parentUri = replyUri.decodeRouteParam(),
                parentCid = replyCid.decodeRouteParam(),
                rootUri = (replyRootUri ?: replyUri).decodeRouteParam(),
                rootCid = (replyRootCid ?: replyCid).decodeRouteParam(),
                parentAuthorHandle = replyAuthor ?: "",
                parentText = replyText ?: "",
            )
        } else null

        val quoteRef = if (quoteUri != null && quoteCid != null) {
            QuoteRef(
                uri = quoteUri.decodeRouteParam(),
                cid = quoteCid.decodeRouteParam(),
                authorHandle = quoteAuthor ?: "",
                text = quoteText ?: "",
            )
        } else null

        PostComposerScreen(
            onDismiss = onNavigateBack,
            replyTo = replyRef,
            quoteTo = quoteRef,
        )
    }
}
