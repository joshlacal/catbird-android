package blue.catbird

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import blue.catbird.navigation.Routes
import blue.catbird.navigation.SCROLL_TO_TOP_KEY
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.ui.selectTopLevelDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class TabReselectionTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun reselectingHomeFromAnAuthorPopsFirstAndScrollsOnlyAtRoot() {
        lateinit var controller: NavHostController
        ui.setContent {
            controller = rememberNavController()
            NavHost(controller, startDestination = Routes.HOME) {
                composable(Routes.HOME) {}
                composable(Routes.PROFILE, arguments = listOf(navArgument("did") { type = NavType.StringType })) {}
            }
        }
        ui.runOnIdle {
            controller.navigate(Routes.profile("did:plc:other"))
            selectTopLevelDestination(controller, TopLevelDestination.Home, reselected = true)
            val entry = requireNotNull(controller.currentBackStackEntry)
            assertEquals(Routes.HOME, entry.destination.route)
            assertNull(entry.savedStateHandle.get<Int>(SCROLL_TO_TOP_KEY))
            selectTopLevelDestination(controller, TopLevelDestination.Home, reselected = true)
            assertEquals(1, entry.savedStateHandle.get<Int>(SCROLL_TO_TOP_KEY))
        }
    }

    @Test
    fun profileReselectionDistinguishesAnotherActorFromMyProfile() {
        lateinit var controller: NavHostController
        ui.setContent {
            controller = rememberNavController()
            NavHost(controller, startDestination = Routes.HOME) {
                composable(Routes.HOME) {}
                composable(Routes.PROFILE, arguments = listOf(navArgument("did") { type = NavType.StringType })) {}
            }
        }
        ui.runOnIdle {
            selectTopLevelDestination(controller, TopLevelDestination.Profile, reselected = false)
            controller.navigate(Routes.profile("did:plc:other"))
            selectTopLevelDestination(controller, TopLevelDestination.Profile, reselected = true)
            val entry = requireNotNull(controller.currentBackStackEntry)
            assertEquals("me", entry.arguments?.getString("did"))
            assertNull(entry.savedStateHandle.get<Int>(SCROLL_TO_TOP_KEY))
        }
    }
}
