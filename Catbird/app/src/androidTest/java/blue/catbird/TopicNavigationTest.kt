package blue.catbird

import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import blue.catbird.navigation.DeepLinkHandler
import blue.catbird.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TopicNavigationTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun topicArgumentsSurviveNavigationSharingAndReopening() {
        lateinit var controller: NavHostController
        ui.setContent {
            controller = rememberNavController()
            NavHost(controller, startDestination = Routes.SEARCH) {
                composable(Routes.SEARCH) {}
                composable(Routes.TOPIC, arguments = listOf(navArgument("topic") { type = NavType.StringType })) {}
            }
        }

        fun readTopic(): String {
            val entry = requireNotNull(controller.currentBackStackEntry)
            assertEquals(Routes.TOPIC, entry.destination.route)
            return Routes.decodeRouteParam(requireNotNull(entry.savedStateHandle.get<String>("topic")))
        }

        for (topic in listOf("C++", "Machine Learning", "%2B", "A/B", "#cats", "猫 🐦")) {
            ui.runOnIdle {
                controller.navigate(Routes.topic(topic))
                val selected = readTopic()
                assertEquals(topic, selected)
                val shared = Uri.parse(Routes.topicShareUrl(selected))
                assertEquals(listOf("topic", topic), shared.pathSegments)
                controller.popBackStack()
                controller.navigate(requireNotNull(DeepLinkHandler.parseUri(shared).route))
                assertEquals(topic, readTopic())
                controller.popBackStack()
            }
        }
    }
}
