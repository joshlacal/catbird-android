package blue.catbird.feature.settings

import android.os.Bundle
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsAdaptiveScaffoldTest {

    @Test
    fun fromRoute_mapsAll24SettingsDestinations() {
        val testCases = mapOf(
            Routes.SETTINGS_ACCOUNT to SettingsDestination.Account,
            Routes.SETTINGS_PRIVACY to SettingsDestination.Privacy,
            Routes.SETTINGS_PRIVACY_ACTIVITY to SettingsDestination.PrivacyActivity,
            Routes.SETTINGS_MODERATION to SettingsDestination.Moderation,
            Routes.MODERATION to SettingsDestination.Moderation,
            Routes.MODERATION_MUTED to SettingsDestination.ModerationMuted,
            Routes.MODERATION_BLOCKED to SettingsDestination.ModerationBlocked,
            Routes.MODERATION_LISTS to SettingsDestination.ModerationLists,
            Routes.MODERATION_INTERACTION_SETTINGS to SettingsDestination.ModerationInteraction,
            Routes.MODERATION_VERIFICATION_SETTINGS to SettingsDestination.ModerationVerification,
            Routes.SETTINGS_NOTIFICATIONS to SettingsDestination.Notifications,
            Routes.SETTINGS_NOTIFICATIONS_ACTIVITY to SettingsDestination.NotificationsActivity,
            Routes.SETTINGS_CONTENT to SettingsDestination.ContentMedia,
            Routes.SETTINGS_EXTERNAL_MEDIA to SettingsDestination.ExternalMedia,
            Routes.SETTINGS_FOLLOWING_FEED_PREFS to SettingsDestination.FollowingFeedPrefs,
            Routes.SETTINGS_THREAD_PREFS to SettingsDestination.ThreadPrefs,
            Routes.SETTINGS_APPEARANCE to SettingsDestination.Appearance,
            Routes.SETTINGS_ACCESSIBILITY to SettingsDestination.Accessibility,
            Routes.SETTINGS_LANGUAGES to SettingsDestination.Languages,
            Routes.SETTINGS_APP_ICON to SettingsDestination.AppIcon,
            Routes.SETTINGS_AUTOMATION_LABEL to SettingsDestination.AutomationLabel,
            Routes.SETTINGS_BETA_FEATURES to SettingsDestination.BetaFeatures,
            Routes.SETTINGS_CHAT to SettingsDestination.Chat,
            Routes.DEVICE_MANAGEMENT to SettingsDestination.Devices,
            Routes.SETTINGS_ABOUT to SettingsDestination.About,
        )

        assertEquals("Expected 25 route mappings (24 destinations + 1 alias)", 25, testCases.size)

        for ((route, expectedDestination) in testCases) {
            val resolved = SettingsDestination.fromRoute(route)
            assertNotNull("Route '$route' should resolve to a valid SettingsDestination", resolved)
            assertEquals("Route '$route' resolved incorrectly", expectedDestination, resolved)
        }
    }

    @Test
    fun fromRoute_unknownRouteReturnsNull() {
        assertNull(SettingsDestination.fromRoute("nonexistent_route"))
        assertNull(SettingsDestination.fromRoute(""))
        assertNull(SettingsDestination.fromRoute("feed/timeline"))
    }

    @Test
    fun settingsDestinations_routesAreNonBlankAndUnique() {
        val destinations = listOf(
            SettingsDestination.Account,
            SettingsDestination.Privacy,
            SettingsDestination.PrivacyActivity,
            SettingsDestination.Moderation,
            SettingsDestination.ModerationMuted,
            SettingsDestination.ModerationBlocked,
            SettingsDestination.ModerationLists,
            SettingsDestination.ModerationInteraction,
            SettingsDestination.ModerationVerification,
            SettingsDestination.Notifications,
            SettingsDestination.NotificationsActivity,
            SettingsDestination.ContentMedia,
            SettingsDestination.ExternalMedia,
            SettingsDestination.FollowingFeedPrefs,
            SettingsDestination.ThreadPrefs,
            SettingsDestination.Appearance,
            SettingsDestination.Accessibility,
            SettingsDestination.Languages,
            SettingsDestination.AppIcon,
            SettingsDestination.AutomationLabel,
            SettingsDestination.BetaFeatures,
            SettingsDestination.Chat,
            SettingsDestination.Devices,
            SettingsDestination.About,
        )

        assertEquals(24, destinations.size)
        val routes = destinations.map { it.route }
        for (route in routes) {
            assertNotNull(route)
            org.junit.Assert.assertTrue("Route must not be blank", route.isNotBlank())
        }
        val uniqueRoutes = routes.toSet()
        assertEquals("All destination routes should be distinct", destinations.size, uniqueRoutes.size)
    }

    @Test
    fun settingsDestination_survivesBundleStateRestoration() {
        val destinations = listOf(
            SettingsDestination.Account,
            SettingsDestination.Appearance,
            SettingsDestination.ModerationMuted,
            SettingsDestination.ThreadPrefs,
            SettingsDestination.BetaFeatures,
        )

        for (dest in destinations) {
            val bundle = Bundle()
            bundle.putParcelable("key", dest)
            val restored = bundle.getParcelable<SettingsDestination>("key")
            assertEquals("Parcelable roundtrip failed for $dest", dest, restored)
        }
    }

    @Test
    fun settingsAdaptiveScaffold_unselectedDualPane_destinationIsNull() {
        // Verifies that null initialDestination does not coerce to Account in dual-pane
        val currentActiveDestination = calculateSettingsActiveDestination(
            navigatorDestination = null,
            initialDestination = null,
        )
        assertNull("When unselected, current active destination must be null to show placeholder", currentActiveDestination)
    }

    @Test
    fun calculateSettingsActiveDestination_prefersNavigatorOverInitial() {
        val active = calculateSettingsActiveDestination(
            navigatorDestination = SettingsDestination.Appearance,
            initialDestination = SettingsDestination.Account,
        )
        assertEquals(SettingsDestination.Appearance, active)
    }

    @Test
    fun calculateSettingsActiveDestination_fallsBackToInitialWhenNavigatorNull() {
        val active = calculateSettingsActiveDestination(
            navigatorDestination = null,
            initialDestination = SettingsDestination.About,
        )
        assertEquals(SettingsDestination.About, active)
    }
}
