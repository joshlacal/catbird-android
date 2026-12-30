package blue.catbird.feature.settings

import android.os.Bundle
import android.os.Parcel
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsRoutingStressTest {
    private val all25Destinations: List<SettingsDestination> =
        listOf(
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
            SettingsDestination.Interests,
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

    // =========================================================================
    // 1. Destination Uniqueness & Canonical Mapping
    // =========================================================================

    @Test
    fun destinationUniqueness_noTwoSealedSubclassesShareSameRoute() {
        assertEquals("Expected exactly 25 canonical settings destinations", 25, all25Destinations.size)

        val routeToDest = mutableMapOf<String, SettingsDestination>()
        for (dest in all25Destinations) {
            val route = dest.route
            assertTrue("Destination route must not be blank: $dest", route.isNotBlank())
            val existing = routeToDest.put(route, dest)
            assertNull("Route collision detected for route '$route' between $existing and $dest", existing)
        }

        assertEquals("All 25 destinations must map to 25 distinct routes", 25, routeToDest.size)
    }

    @Test
    fun fromRoute_allCanonicalRoutesResolveToExactDestinations() {
        for (dest in all25Destinations) {
            val resolved = SettingsDestination.fromRoute(dest.route)
            assertNotNull("Canonical route '${dest.route}' must resolve to destination", resolved)
            assertEquals("Canonical route '${dest.route}' resolved to wrong destination", dest, resolved)
        }

        // Test alias for Moderation
        val moderationAlias = SettingsDestination.fromRoute(Routes.MODERATION)
        assertEquals(
            "Routes.MODERATION alias must resolve to SettingsDestination.Moderation",
            SettingsDestination.Moderation,
            moderationAlias,
        )
    }

    // =========================================================================
    // 2. Parcelable Bundle & Parcel Round-Trip Serialization / Deserialization
    // =========================================================================

    @Test
    fun bundleSerialization_all25DestinationsRoundTripIndividuallyWithoutTruncation() {
        for (dest in all25Destinations) {
            val bundle = Bundle()
            val key = "destination_${dest.route}"
            bundle.putParcelable(key, dest)

            // Write Bundle to Parcel and restore to simulate process death / IPC boundary
            val parcel = Parcel.obtain()
            bundle.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)

            val restoredBundle = parcel.readBundle(SettingsDestination::class.java.classLoader)
            assertNotNull("Restored bundle must not be null for $dest", restoredBundle)
            restoredBundle!!.classLoader = SettingsDestination::class.java.classLoader

            @Suppress("DEPRECATION")
            val restored = restoredBundle.getParcelable<SettingsDestination>(key)
            assertNotNull("Restored destination must not be null for $dest", restored)
            assertEquals("Restored destination must equal original data object for $dest", dest, restored)
            assertEquals("Restored destination route must match original route for $dest", dest.route, restored!!.route)

            parcel.recycle()
        }
    }

    @Test
    fun bundleSerialization_all25DestinationsTogetherInSingleBundleWithoutTruncation() {
        val bundle = Bundle()
        for ((index, dest) in all25Destinations.withIndex()) {
            bundle.putParcelable("dest_$index", dest)
        }

        // Parcel IPC round-trip
        val parcel = Parcel.obtain()
        bundle.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)

        val restoredBundle = parcel.readBundle(SettingsDestination::class.java.classLoader)
        assertNotNull("Restored bundle must not be null", restoredBundle)
        restoredBundle!!.classLoader = SettingsDestination::class.java.classLoader

        for ((index, expectedDest) in all25Destinations.withIndex()) {
            @Suppress("DEPRECATION")
            val restored = restoredBundle.getParcelable<SettingsDestination>("dest_$index")
            assertNotNull("Restored destination at index $index must not be null", restored)
            assertEquals("Restored destination at index $index must equal original", expectedDest, restored)
            assertEquals("Restored destination route at index $index must match", expectedDest.route, restored!!.route)
        }

        parcel.recycle()
    }

    @Test
    fun directParcelSerialization_all25DestinationsRoundTrip() {
        for (dest in all25Destinations) {
            val parcel = Parcel.obtain()
            parcel.writeParcelable(dest, 0)
            parcel.setDataPosition(0)

            @Suppress("DEPRECATION")
            val restored = parcel.readParcelable<SettingsDestination>(SettingsDestination::class.java.classLoader)
            assertNotNull("Direct parcel read must not be null for $dest", restored)
            assertEquals("Direct parcel restored object must equal original for $dest", dest, restored)
            assertEquals("Direct parcel restored route must equal original route for $dest", dest.route, restored!!.route)

            parcel.recycle()
        }
    }

    // =========================================================================
    // 3. 100+ Malformed, Edge Case & Exhaustion Route Stress Tests
    // =========================================================================

    @Test
    fun fromRoute_exhaustionStressTestWithOver150MalformedAndAdversarialInputs() {
        val adversarialInputs = mutableListOf<String>()

        // Empty and blank strings
        adversarialInputs.addAll(
            listOf(
                "",
                " ",
                "  ",
                "\t",
                "\n",
                "\r\n",
                "   \t  \n \r  ",
                "\u00A0", // non-breaking space
                "\u200B", // zero-width space
                "\uFEFF", // byte order mark
            ),
        )

        // Leading slashes
        for (dest in all25Destinations) {
            adversarialInputs.add("/" + dest.route)
            adversarialInputs.add("//" + dest.route)
            adversarialInputs.add("///" + dest.route)
        }
        adversarialInputs.add("/" + Routes.MODERATION)
        adversarialInputs.add("//" + Routes.MODERATION)

        // Trailing slashes
        for (dest in all25Destinations) {
            adversarialInputs.add(dest.route + "/")
            adversarialInputs.add(dest.route + "//")
            adversarialInputs.add(dest.route + "///")
        }
        adversarialInputs.add(Routes.MODERATION + "/")
        adversarialInputs.add(Routes.MODERATION + "//")

        // Both leading and trailing slashes
        for (dest in all25Destinations) {
            adversarialInputs.add("/" + dest.route + "/")
            adversarialInputs.add("//" + dest.route + "//")
        }
        adversarialInputs.add("/" + Routes.MODERATION + "/")

        // Query parameters
        for (dest in all25Destinations) {
            adversarialInputs.add(dest.route + "?")
            adversarialInputs.add(dest.route + "?section=main")
            adversarialInputs.add(dest.route + "?filter=true&sort=desc&page=1")
            adversarialInputs.add(dest.route + "?=")
            adversarialInputs.add(dest.route + "?&&&")
        }

        // URL fragments / hashes
        for (dest in all25Destinations) {
            adversarialInputs.add(dest.route + "#")
            adversarialInputs.add(dest.route + "#section1")
            adversarialInputs.add(dest.route + "#header?param=1")
        }

        // Relative path traversal and dots
        adversarialInputs.addAll(
            listOf(
                ".",
                "..",
                "...",
                "./",
                "../",
                "settings/..",
                "settings/../settings/account",
                "./settings/account",
                "settings/./account",
                "settings/account/..",
                "settings/account/.",
                "../settings/account",
                "../../settings/account",
                "settings/.../account",
                "settings//account",
                "settings///account",
            ),
        )

        // Case variations (all routes are lowercase canonical)
        adversarialInputs.addAll(
            listOf(
                "SETTINGS/ACCOUNT",
                "Settings/Account",
                "settings/Account",
                "sEtTiNgS/aCcOuNt",
                "SETTINGS/APPEARANCE",
                "Settings/Appearance",
                "SETTINGS/NOTIFICATIONS",
                "SETTINGS/PRIVACY",
                "SETTINGS/MODERATION",
                "MODERATION",
                "Moderation",
                "MoDeRaTiOn",
                "DEVICE_MANAGEMENT",
                "Settings/Devices",
                "SETTINGS/ABOUT",
                "Settings/About",
            ),
        )

        // URL encoding variations
        adversarialInputs.addAll(
            listOf(
                "settings%2Faccount",
                "settings%2faccount",
                "settings%20/account",
                "settings/account%20",
                "%2Fsettings%2Faccount",
                "settings%2Fappearance",
                "settings%2Fmoderation",
                "settings/acc%6Funt",
                "%73ettings/account",
            ),
        )

        // Null bytes and control characters
        adversarialInputs.addAll(
            listOf(
                "settings/account\u0000",
                "\u0000settings/account",
                "settings/\u0000account",
                "settings/account\u0007",
                "settings/account\u001B",
                "settings/account\b",
                "settings/account\u001F",
                "settings/account\u007F",
            ),
        )

        // Deep subpaths, prefixes, and schema prefixes
        adversarialInputs.addAll(
            listOf(
                "settings",
                "setting",
                "settings/",
                "settings/account/sub",
                "settings/account/extra/path",
                "settings/privacy/activity/export",
                "settings/appearance/theme",
                "catbird://settings/account",
                "https://catbird.blue/settings/account",
                "file:///settings/account",
                "content://blue.catbird/settings/account",
            ),
        )

        // Unicode, emoji, RTL, and homoglyphs
        adversarialInputs.addAll(
            listOf(
                "settings/account😀",
                "⚙️/settings",
                "settings/🔑",
                "settings/аccount", // Cyrillic 'а' (U+0430)
                "ѕettings/account", // Cyrillic 'ѕ' (U+0455)
                "settings/аppearance",
                "ｓｅｔｔｉｎｇｓ／ａｃｃｏｕｎｔ", // Fullwidth
                "\u202Esettings/account\u202C", // BiDi override
                "إعدادات/حساب",
                "设置/账户",
                "設定/アカウント",
            ),
        )

        // Code injection payloads
        adversarialInputs.addAll(
            listOf(
                "settings/account' OR '1'='1",
                "settings/account; DROP TABLE settings;--",
                "<script>alert('xss')</script>",
                "settings/account\"><script>",
                "settings/account\${7*7}",
                "settings/account$(whoami)",
                "settings/account`id`",
                "settings/account*?.*",
                "^settings/account$",
                "\\bsettings/account\\b",
            ),
        )

        // Buffer overflow / extreme length strings
        adversarialInputs.addAll(
            listOf(
                "a".repeat(1000),
                "a".repeat(10000),
                "settings/" + "b".repeat(5000),
                "/".repeat(2000),
                "settings/account" + "?param=" + "x".repeat(5000),
                "settings/account/" + "segment/".repeat(200),
            ),
        )

        // Unknown non-settings routes
        adversarialInputs.addAll(
            listOf(
                "feed/timeline",
                "feed_picker",
                "profile/alice.bsky.social",
                "thread/at://did:plc:123/app.bsky.feed.post/456",
                "post_composer",
                "lists",
                "bookmarks",
                "video_feed",
                "null",
                "undefined",
                "NaN",
                "0",
                "1",
                "-1",
                "true",
                "false",
            ),
        )

        assertTrue(
            "Stress test suite must contain at least 100 malformed inputs (actual: ${adversarialInputs.size})",
            adversarialInputs.size >= 100,
        )

        // Verify that EVERY adversarial input safely returns null and does NOT throw
        var testedCount = 0
        for (input in adversarialInputs) {
            val result =
                try {
                    SettingsDestination.fromRoute(input)
                } catch (t: Throwable) {
                    throw AssertionError("SettingsDestination.fromRoute() threw an unhandled exception for input: '$input'", t)
                }
            assertNull("Malformed/unknown route '$input' must resolve to null, but returned $result", result)
            testedCount++
        }

        assertTrue("Verified all $testedCount malformed inputs safely rejected with null", testedCount >= 200)
    }
}
