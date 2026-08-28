# Catbird Android Rebuild — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebuild Catbird Android as an M3 Expressive Bluesky client with spec-driven MLS encrypted messaging.

**Architecture:** New Compose UI shell with Roboto Flex typography (wdth 140 headlines, warm body), 4-tab navigation, spec-driven MLS platform layer (8 files implementing MLS Client Protocol). Data layer transplanted from existing app (Room/SQLCipher, Hilt DI, Ktor/petrel-kotlin networking).

**Tech Stack:** Kotlin 2.2.10, Jetpack Compose (BOM 2026.03.00), Material 3, Hilt 2.56.2, Room 2.7.2 + SQLCipher, Ktor 3.0.2, petrel-kotlin (AT Protocol), catbird-mls UniFFI (MLS crypto), WorkManager, Navigation Compose 2.9.5, Coil, Media3/ExoPlayer.

**Design Spec:** `docs/superpowers/specs/2026-04-10-catbird-android-rebuild-design.md`
**MLS Protocol Spec:** `docs/MLS_CLIENT_PROTOCOL.md`

**Existing project location:** `android/Catbird/`
**Existing source root:** `app/src/main/kotlin/blue/catbird/`

---

## File Map

### New files to create

**Theme (`theme/`):**
- `theme/CatbirdTheme.kt` — MaterialTheme wrapper, dynamic color, dark modes
- `theme/Color.kt` — Accent color options, light/dark palettes
- `theme/Type.kt` — Roboto Flex variable font typography scale
- `theme/Shape.kt` — Expressive corner radii
- `theme/Motion.kt` — Spring specs, animation durations

**Navigation (`navigation/`):**
- `navigation/TopLevelDestination.kt` — 4-tab enum
- `navigation/Routes.kt` — Type-safe route definitions
- `navigation/CatbirdNavHost.kt` — NavHost with all routes

**App shell (`ui/`):**
- `ui/CatbirdScaffold.kt` — Bottom nav bar + content host
- `ui/components/PostCard.kt` — Bluesky post rendering
- `ui/components/AvatarImage.kt` — Profile avatar composable
- `ui/components/EmbeddedPostCard.kt` — Compact post embed for chat

**Feature screens (`feature/`):**
- `feature/auth/LoginScreen.kt` + `LoginViewModel.kt`
- `feature/home/FeedScreen.kt` + `FeedViewModel.kt`
- `feature/home/FeedPickerSheet.kt`
- `feature/search/SearchScreen.kt` + `SearchViewModel.kt`
- `feature/notifications/NotificationsScreen.kt` + `NotificationsViewModel.kt`
- `feature/chat/ConversationListScreen.kt` + `ConversationListViewModel.kt`
- `feature/chat/ConversationDetailScreen.kt` + `ConversationDetailViewModel.kt`
- `feature/chat/NewConversationScreen.kt` + `NewConversationViewModel.kt`
- `feature/chat/GroupDetailScreen.kt` + `GroupDetailViewModel.kt`
- `feature/profile/ProfileScreen.kt` + `ProfileViewModel.kt`
- `feature/thread/ThreadScreen.kt` + `ThreadViewModel.kt`
- `feature/composer/PostComposerScreen.kt` + `PostComposerViewModel.kt`

**MLS platform layer (`mls/`):**
- `mls/MLSClient.kt` — UniFFI wrapper, per-user MlsContext
- `mls/MLSPlatformLayer.kt` — Callback interface implementations
- `mls/MLSDeviceManager.kt` — Device registration (spec §3.1)
- `mls/MLSKeyPackageManager.kt` — Key package lifecycle (spec §3.2)
- `mls/MLSMessageProcessor.kt` — Send/receive (spec §5)
- `mls/MLSSyncEngine.kt` — Sync loop (spec §6)
- `mls/MLSEventStream.kt` — WebSocket events (spec §7)
- `mls/MLSRecoveryManager.kt` — Recovery state machine (spec §8)

**New Room entities:**
- `data/local/db/entity/PendingMessageEntity.kt`
- `data/local/db/entity/OwnCommitEntity.kt`

**New DAOs:**
- `data/local/db/dao/PendingMessageDao.kt`
- `data/local/db/dao/OwnCommitDao.kt`

### Files to modify
- `data/local/db/MLSDatabase.kt` — Add new entities, bump version, add migration
- `data/local/db/entity/ConversationEntity.kt` — Already has recoveryState fields (needsRejoin, resetPending, unrecoverableLocal, rejoinAttempts)
- `di/DatabaseModule.kt` — Provide new DAOs
- `di/MLSModule.kt` — Rewire to new 8-file MLS layer
- `di/RepositoryModule.kt` — Bind repositories for new screens
- `data/repository/ThreadRepository.kt` — Use V2 endpoints
- `data/repository/FeedRepository.kt` — Add feed picker methods
- `CatbirdApplication.kt` — Update initialization
- `MainActivity.kt` — New Compose entry point

### Files to delete (old UI layer)
- `ui/auth/` — Replaced by `feature/auth/`
- `ui/chat/` — Replaced by `feature/chat/`
- `ui/components/` — Replaced by `ui/components/` (new)
- `ui/composer/` — Replaced by `feature/composer/`
- `ui/conversation/` — Replaced by `feature/chat/`
- `ui/feed/` — Replaced by `feature/home/`
- `ui/icons/` — Keep (CatbirdIcons)
- `ui/lists/` — Deferred
- `ui/media/` — Rebuilt in `ui/components/`
- `ui/moderation/` — Deferred
- `ui/navigation/` — Replaced by `navigation/`
- `ui/notifications/` — Replaced by `feature/notifications/`
- `ui/post/` — Replaced by `feature/composer/`
- `ui/profile/` — Replaced by `feature/profile/`
- `ui/search/` — Replaced by `feature/search/`
- `ui/settings/` — Deferred
- `ui/thread/` — Replaced by `feature/thread/`
- `ui/experimental/` — Delete
- `ui/CatbirdApp.kt` — Replaced by `CatbirdScaffold.kt`
- `ui/CatbirdAppState.kt` — Logic moves into ViewModels
- `services/mls/` (29 files) — Replaced by `mls/` (8 files)

### Files to keep as-is
- `di/AppModule.kt`
- `di/NetworkModule.kt`
- `di/CoroutineQualifiers.kt`
- `crypto/KeyStoreManager.kt`
- `util/DateTimeUtils.kt`
- `network/RequestThrottlePlugin.kt`
- `data/auth/AuthRepository.kt`
- `data/auth/SessionManager.kt`
- `data/repository/ProfileRepository.kt`
- `data/repository/NotificationRepository.kt`
- `data/repository/SearchRepository.kt`
- `data/repository/FeedRepository.kt` (minor additions)
- `data/model/` — All domain models
- `workers/MLSPushTokenSyncWorker.kt`
- All generated lexicons (`generated/lexicons/`)

---

## Phase 1: Foundation

### Task 1: Download Roboto Flex + clean old UI

**Files:**
- Create: `app/src/main/res/font/roboto_flex.ttf`
- Delete: All `ui/` subdirectories listed above, `services/mls/` (29 files)
- Keep: `ui/icons/` (CatbirdIcons), `ui/theme/` (temporarily, until new theme is built)

- [ ] **Step 1: Download Roboto Flex variable font**

```bash
cd /Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird
curl -L "https://github.com/google/fonts/raw/main/ofl/robotoflex/RobotoFlex%5BGRAD%2CXOPQ%2CXTRA%2CYOPQ%2CYTAS%2CYTDE%2CYTFI%2CYTLC%2CYTUC%2Copsz%2Cslnt%2Cwdth%2Cwght%5D.ttf" \
  -o app/src/main/res/font/roboto_flex.ttf
```

Verify the file is > 1MB (variable font with all axes).

- [ ] **Step 2: Move old UI to _trash**

Per project rules: don't delete files, move to `_trash/`.

```bash
mkdir -p _trash/ui_old _trash/services_mls_old

# Move old UI screens (keep ui/icons/)
for dir in auth chat components composer conversation feed lists media moderation navigation notifications post profile search settings thread experimental; do
  [ -d app/src/main/kotlin/blue/catbird/ui/$dir ] && mv app/src/main/kotlin/blue/catbird/ui/$dir _trash/ui_old/
done

# Move old top-level UI files
mv app/src/main/kotlin/blue/catbird/ui/CatbirdApp.kt _trash/ui_old/ 2>/dev/null
mv app/src/main/kotlin/blue/catbird/ui/CatbirdAppState.kt _trash/ui_old/ 2>/dev/null

# Move old MLS services
mv app/src/main/kotlin/blue/catbird/services/mls _trash/services_mls_old/

# Move old theme (replacing with new)
mv app/src/main/kotlin/blue/catbird/ui/theme _trash/ui_old/
```

- [ ] **Step 3: Create new directory structure**

```bash
cd app/src/main/kotlin/blue/catbird
mkdir -p theme navigation ui/components feature/auth feature/home feature/search feature/notifications feature/chat feature/profile feature/thread feature/composer mls
```

- [ ] **Step 4: Verify project still compiles (it won't — that's expected)**

```bash
cd /Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird
./gradlew :app:compileDebugKotlin 2>&1 | tail -5
```

Expected: compilation errors from missing UI references. This is fine — we'll fix them in subsequent tasks.

- [ ] **Step 5: Commit**

```bash
git add -A
git commit -m "Catbird: Move old UI and MLS services to _trash for rebuild

Preserving old code in _trash/ per project rules. Will rebuild UI with
M3 Expressive and MLS layer against protocol spec."
```

---

### Task 2: M3 Expressive Theme

**Files:**
- Create: `theme/Color.kt`, `theme/Type.kt`, `theme/Shape.kt`, `theme/Motion.kt`, `theme/CatbirdTheme.kt`

- [ ] **Step 1: Create Color.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/theme/Color.kt
package blue.catbird.theme

import androidx.compose.ui.graphics.Color

// Accent seed colors (for manual override, bypassing dynamic color)
enum class AccentColor(val seed: Color) {
    Bluesky(Color(0xFF3B82F6)),
    Twilight(Color(0xFF6366F1)),
    Lavender(Color(0xFFA78BFA)),
    Sunrise(Color(0xFFF97316)),
    Aurora(Color(0xFF14B8A6)),
    Dusk(Color(0xFFEC4899)),
    Midnight(Color(0xFF1E3A5F)),
}

enum class DarkThemeMode {
    Dim,       // Surface: #1d1f26, Background: #111318
    TrueBlack, // Surface: #0a0a0a, Background: #000000
}

// Dim dark surfaces
val DimSurface = Color(0xFF1D1F26)
val DimBackground = Color(0xFF111318)
val DimSurfaceContainer = Color(0xFF23252D)
val DimSurfaceContainerHigh = Color(0xFF2A2D36)

// True black surfaces
val TrueBlackSurface = Color(0xFF0A0A0A)
val TrueBlackBackground = Color(0xFF000000)
val TrueBlackSurfaceContainer = Color(0xFF121212)
val TrueBlackSurfaceContainerHigh = Color(0xFF1A1A1A)

// Chat bubble colors
val SentBubble = Color(0xFF3B82F6)
val ReceivedBubbleDim = Color(0xFF2A2D36)
val ReceivedBubbleTrueBlack = Color(0xFF1A1A1A)
```

- [ ] **Step 2: Create Type.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/theme/Type.kt
package blue.catbird.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import blue.catbird.R

private fun robotoFlex(
    weight: Int,
    width: Float = 100f,
    grade: Float = 0f,
    opticalSize: Float = 14f,
): FontFamily = FontFamily(
    Font(
        R.font.roboto_flex,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(
            FontVariation.weight(weight),
            FontVariation.width(width),
            FontVariation.Setting("GRAD", grade),
            FontVariation.Setting("opsz", opticalSize),
        ),
    )
)

// Headline families — extra expanded, bold
private val HeadlineLargeFamily = robotoFlex(weight = 700, width = 140f, opticalSize = 32f)
private val HeadlineMediumFamily = robotoFlex(weight = 700, width = 140f, opticalSize = 28f)

// Title families — expanded
private val TitleLargeFamily = robotoFlex(weight = 600, width = 130f, opticalSize = 22f)
private val TitleMediumFamily = robotoFlex(weight = 500, width = 115f, opticalSize = 16f)
private val TitleMediumEmphasizedFamily = robotoFlex(weight = 700, width = 118f, opticalSize = 16f)

// Body families — warm (slightly wider, graded)
private val BodyLargeFamily = robotoFlex(weight = 400, width = 104f, grade = 50f, opticalSize = 14f)
private val BodyMediumFamily = robotoFlex(weight = 400, width = 104f, grade = 50f, opticalSize = 12f)

// Label families
private val LabelLargeEmphasizedFamily = robotoFlex(weight = 600, width = 112f)
private val LabelMediumFamily = robotoFlex(weight = 500, width = 100f, grade = 50f)
private val LabelSmallFamily = robotoFlex(weight = 500, width = 100f, grade = 50f)

val CatbirdTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = HeadlineLargeFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = HeadlineMediumFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = TitleLargeFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = TitleMediumFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = BodyLargeFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = BodyMediumFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = LabelLargeEmphasizedFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = LabelMediumFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = LabelSmallFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
    ),
)

// Emphasized variant for use in specific components (unread, selected)
val TitleMediumEmphasized = TextStyle(
    fontFamily = TitleMediumEmphasizedFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 16.sp,
    lineHeight = 24.sp,
)
```

- [ ] **Step 3: Create Shape.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/theme/Shape.kt
package blue.catbird.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val CatbirdShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),      // Post cards
    large = RoundedCornerShape(24.dp),        // Feed picker grid items
    extraLarge = RoundedCornerShape(28.dp),   // Bottom sheets top corners
)

// Chat bubble shapes — asymmetric
val SentBubbleShape = RoundedCornerShape(
    topStart = 20.dp, topEnd = 20.dp,
    bottomStart = 20.dp, bottomEnd = 6.dp,
)
val ReceivedBubbleShape = RoundedCornerShape(
    topStart = 20.dp, topEnd = 20.dp,
    bottomStart = 6.dp, bottomEnd = 20.dp,
)
```

- [ ] **Step 4: Create Motion.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/theme/Motion.kt
package blue.catbird.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring

// Chat message send — bouncy spring
val ChatSendSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMedium,
)

// Navigation transitions — standard spring
val NavTransitionSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

// Durations for non-spring animations
object CatbirdDurations {
    const val SHORT = 150
    const val MEDIUM = 300
    const val LONG = 500
}
```

- [ ] **Step 5: Create CatbirdTheme.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/theme/CatbirdTheme.kt
package blue.catbird.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val LocalDarkThemeMode = staticCompositionLocalOf { DarkThemeMode.Dim }
val LocalAccentColor = staticCompositionLocalOf { AccentColor.Bluesky }

private val BlueSkyDarkScheme = darkColorScheme(
    primary = Color(0xFF7FB8FF),
    onPrimary = Color(0xFF003060),
    primaryContainer = Color(0xFF004787),
    onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFBBC7DB),
    surface = DimSurface,
    background = DimBackground,
    surfaceContainer = DimSurfaceContainer,
    surfaceContainerHigh = DimSurfaceContainerHigh,
)

private val BlueSkyLightScheme = lightColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1E4FF),
    onPrimaryContainer = Color(0xFF001D36),
)

@Composable
fun CatbirdTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    darkThemeMode: DarkThemeMode = DarkThemeMode.Dim,
    accentColor: AccentColor = AccentColor.Bluesky,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> BlueSkyDarkScheme
        else -> BlueSkyLightScheme
    }.let { scheme ->
        // Apply dark theme mode surface overrides
        if (darkTheme && darkThemeMode == DarkThemeMode.TrueBlack) {
            scheme.copy(
                surface = TrueBlackSurface,
                background = TrueBlackBackground,
                surfaceContainer = TrueBlackSurfaceContainer,
                surfaceContainerHigh = TrueBlackSurfaceContainerHigh,
            )
        } else {
            scheme
        }
    }

    CompositionLocalProvider(
        LocalDarkThemeMode provides darkThemeMode,
        LocalAccentColor provides accentColor,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CatbirdTypography,
            shapes = CatbirdShapes,
            content = content,
        )
    }
}
```

- [ ] **Step 6: Commit**

```bash
git add theme/
git commit -m "Catbird: Add M3 Expressive theme with Roboto Flex

Roboto Flex variable font: wdth 140 extra-expanded headlines, warm body
(wdth 104, GRAD 50). Expressive shapes, asymmetric chat bubbles,
dynamic color with accent overrides, dim/true-black dark modes."
```

---

### Task 3: Navigation skeleton + scaffold

**Files:**
- Create: `navigation/TopLevelDestination.kt`, `navigation/Routes.kt`, `navigation/CatbirdNavHost.kt`, `ui/CatbirdScaffold.kt`
- Modify: `MainActivity.kt`

- [ ] **Step 1: Create TopLevelDestination.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/navigation/TopLevelDestination.kt
package blue.catbird.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.vector.ImageVector

enum class TopLevelDestination(
    val route: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val label: String,
) {
    Home(
        route = "home",
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        label = "Home",
    ),
    Search(
        route = "search",
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search,
        label = "Search",
    ),
    Notifications(
        route = "notifications",
        selectedIcon = Icons.Filled.Notifications,
        unselectedIcon = Icons.Outlined.Notifications,
        label = "Alerts",
    ),
    Chats(
        route = "chats",
        selectedIcon = Icons.Filled.ChatBubble,
        unselectedIcon = Icons.Outlined.ChatBubbleOutline,
        label = "Chats",
    ),
}
```

- [ ] **Step 2: Create Routes.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/navigation/Routes.kt
package blue.catbird.navigation

import java.net.URLDecoder
import java.net.URLEncoder

object Routes {
    const val LOGIN = "login"

    // Tab roots
    const val HOME = "home"
    const val SEARCH = "search"
    const val NOTIFICATIONS = "notifications"
    const val CHATS = "chats"

    // Detail screens
    const val THREAD = "thread/{postUri}"
    const val PROFILE = "profile/{did}"
    const val CONVERSATION_DETAIL = "conversation/{conversationId}"
    const val NEW_CONVERSATION = "new_conversation"
    const val GROUP_DETAIL = "group_detail/{conversationId}"
    const val POST_COMPOSER = "post_composer"
    const val FEED_PICKER = "feed_picker"

    // Builders
    fun thread(postUri: String) = "thread/${URLEncoder.encode(postUri, "UTF-8")}"
    fun profile(did: String) = "profile/$did"
    fun conversationDetail(conversationId: String) = "conversation/$conversationId"
    fun groupDetail(conversationId: String) = "group_detail/$conversationId"

    // Extractors
    fun decodePostUri(encoded: String): String = URLDecoder.decode(encoded, "UTF-8")
}
```

- [ ] **Step 3: Create CatbirdNavHost.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/navigation/CatbirdNavHost.kt
package blue.catbird.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument

@Composable
fun CatbirdNavHost(
    navController: NavHostController,
    startDestination: String = Routes.HOME,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
    ) {
        // Tab roots — placeholder screens, replaced in Phase 4
        composable(Routes.HOME) { PlaceholderScreen("Home") }
        composable(Routes.SEARCH) { PlaceholderScreen("Search") }
        composable(Routes.NOTIFICATIONS) { PlaceholderScreen("Notifications") }
        composable(Routes.CHATS) { PlaceholderScreen("Chats") }

        // Detail screens
        composable(Routes.LOGIN) { PlaceholderScreen("Login") }

        composable(
            route = Routes.THREAD,
            arguments = listOf(navArgument("postUri") { type = NavType.StringType }),
        ) { PlaceholderScreen("Thread") }

        composable(
            route = Routes.PROFILE,
            arguments = listOf(navArgument("did") { type = NavType.StringType }),
        ) { PlaceholderScreen("Profile") }

        composable(
            route = Routes.CONVERSATION_DETAIL,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
        ) { PlaceholderScreen("Conversation") }

        composable(Routes.NEW_CONVERSATION) { PlaceholderScreen("New Conversation") }

        composable(
            route = Routes.GROUP_DETAIL,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
        ) { PlaceholderScreen("Group Detail") }

        composable(Routes.POST_COMPOSER) { PlaceholderScreen("Composer") }
    }
}

@Composable
private fun PlaceholderScreen(name: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(name, style = MaterialTheme.typography.headlineLarge)
    }
}
```

- [ ] **Step 4: Create CatbirdScaffold.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/ui/CatbirdScaffold.kt
package blue.catbird.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import blue.catbird.navigation.CatbirdNavHost
import blue.catbird.navigation.TopLevelDestination
import blue.catbird.theme.TitleMediumEmphasized

@Composable
fun CatbirdScaffold(
    navController: NavHostController = rememberNavController(),
    unreadChatCount: Int = 0,
    unreadNotificationCount: Int = 0,
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    Scaffold(
        bottomBar = {
            NavigationBar {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = navBackStackEntry?.destination?.hierarchy
                        ?.any { it.route == destination.route } == true

                    val badgeCount = when (destination) {
                        TopLevelDestination.Chats -> unreadChatCount
                        TopLevelDestination.Notifications -> unreadNotificationCount
                        else -> 0
                    }

                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            if (currentRoute != destination.route) {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.startDestinationId) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (badgeCount > 0) {
                                        Badge { Text("$badgeCount") }
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = if (selected) destination.selectedIcon
                                        else destination.unselectedIcon,
                                    contentDescription = destination.label,
                                )
                            }
                        },
                        label = {
                            Text(
                                text = destination.label,
                                style = if (selected) TitleMediumEmphasized
                                    else MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        CatbirdNavHost(
            navController = navController,
            modifier = Modifier.padding(innerPadding),
        )
    }
}
```

- [ ] **Step 5: Update MainActivity.kt**

Replace the existing `setContent` block in `MainActivity.kt` with the new theme + scaffold. Keep all the existing intent handling, deep link parsing, and MLS initialization code — just change what's rendered.

Find the `setContent { ... }` block and replace its contents:

```kotlin
// In MainActivity.kt, inside setContent:
setContent {
    CatbirdTheme {
        CatbirdScaffold()
    }
}
```

Add the necessary imports at the top:
```kotlin
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.CatbirdScaffold
```

Comment out references to deleted UI classes (CatbirdApp, CatbirdAppState, etc.) that cause compilation errors. Mark with `// TODO: reconnect` so they're easy to find later.

- [ ] **Step 6: Fix compilation errors**

The main source of errors will be `CatbirdApplication.kt` and `MainActivity.kt` referencing deleted UI classes. Comment out or remove those references. The goal is: **app compiles and shows 4 empty tabs with Roboto Flex typography**.

Run:
```bash
cd /Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird
./gradlew :app:assembleDebug 2>&1 | tail -20
```

Fix errors iteratively until build succeeds.

- [ ] **Step 7: Deploy to emulator and verify**

```bash
./gradlew :app:installDebug
adb shell am start -n blue.catbird/.MainActivity
```

Take a screenshot. Verify:
- 4 bottom tabs visible (Home, Search, Alerts, Chats)
- Placeholder text uses Roboto Flex extra-expanded headlines
- Tab labels use correct typography
- Dark theme applies correctly

- [ ] **Step 8: Commit**

```bash
git add -A
git commit -m "Catbird: Add navigation skeleton with 4-tab scaffold

M3 Expressive bottom nav with badge support, placeholder screens,
type-safe routes. App compiles and renders tabs with Roboto Flex."
```

---

## Phase 2: Data Layer Adaptation

### Task 4: Room schema updates

**Files:**
- Create: `data/local/db/entity/PendingMessageEntity.kt`, `data/local/db/entity/OwnCommitEntity.kt`
- Create: `data/local/db/dao/PendingMessageDao.kt`, `data/local/db/dao/OwnCommitDao.kt`
- Modify: `data/local/db/MLSDatabase.kt`

- [ ] **Step 1: Create PendingMessageEntity.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/data/local/db/entity/PendingMessageEntity.kt
package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pending_messages")
data class PendingMessageEntity(
    @PrimaryKey val messageId: String,
    val conversationId: String,
    val plaintextHash: String,
    val createdAt: Long = System.currentTimeMillis(),
)
```

- [ ] **Step 2: Create OwnCommitEntity.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/data/local/db/entity/OwnCommitEntity.kt
package blue.catbird.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "own_commits")
data class OwnCommitEntity(
    @PrimaryKey val commitHash: String,
    val createdAt: Long = System.currentTimeMillis(),
)
```

- [ ] **Step 3: Create PendingMessageDao.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/data/local/db/dao/PendingMessageDao.kt
package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.PendingMessageEntity

@Dao
interface PendingMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(pending: PendingMessageEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM pending_messages WHERE messageId = :messageId)")
    suspend fun exists(messageId: String): Boolean

    @Query("DELETE FROM pending_messages WHERE messageId = :messageId")
    suspend fun delete(messageId: String)

    @Query("DELETE FROM pending_messages WHERE createdAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
```

- [ ] **Step 4: Create OwnCommitDao.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/data/local/db/dao/OwnCommitDao.kt
package blue.catbird.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import blue.catbird.data.local.db.entity.OwnCommitEntity

@Dao
interface OwnCommitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(commit: OwnCommitEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM own_commits WHERE commitHash = :hash)")
    suspend fun exists(hash: String): Boolean

    @Query("DELETE FROM own_commits WHERE commitHash = :hash")
    suspend fun delete(hash: String)

    @Query("DELETE FROM own_commits WHERE createdAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}
```

- [ ] **Step 5: Update MLSDatabase.kt**

Add the two new entities and DAOs. Bump database version from 7 to 8. Add migration.

In `MLSDatabase.kt`, update the `@Database` annotation:

```kotlin
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        MemberEntity::class,
        EpochKeyEntity::class,
        ReactionEntity::class,
        PendingMessageEntity::class,
        OwnCommitEntity::class,
    ],
    version = 8,
    exportSchema = false,
)
```

Add new DAO accessors:

```kotlin
abstract fun pendingMessageDao(): PendingMessageDao
abstract fun ownCommitDao(): OwnCommitDao
```

Add migration 7→8:

```kotlin
private val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS pending_messages (
                messageId TEXT NOT NULL PRIMARY KEY,
                conversationId TEXT NOT NULL,
                plaintextHash TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
        """)
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS own_commits (
                commitHash TEXT NOT NULL PRIMARY KEY,
                createdAt INTEGER NOT NULL
            )
        """)
    }
}
```

Add `MIGRATION_7_8` to the `.addMigrations(...)` call in the builder.

- [ ] **Step 6: Update DatabaseModule.kt**

Add provides for the two new DAOs, following the same pattern as existing DAOs:

```kotlin
@Provides
fun providePendingMessageDao(databaseProvider: DatabaseProvider): PendingMessageDao =
    databaseProvider.getDatabase().pendingMessageDao()

@Provides
fun provideOwnCommitDao(databaseProvider: DatabaseProvider): OwnCommitDao =
    databaseProvider.getDatabase().ownCommitDao()
```

- [ ] **Step 7: Verify compilation**

```bash
cd /Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird
./gradlew :app:compileDebugKotlin 2>&1 | tail -10
```

Expected: BUILD SUCCESSFUL

- [ ] **Step 8: Commit**

```bash
git add -A
git commit -m "Catbird: Add PendingMessage and OwnCommit entities for MLS dedup

Room schema v8: pending_messages for self-dedup, own_commits for
commit echo tracking per MLS Client Protocol §5.2 and §5.4."
```

---

### Task 5: Repository + DI updates

**Files:**
- Modify: `data/repository/ThreadRepository.kt` — V2 endpoints
- Modify: `data/repository/FeedRepository.kt` — Feed picker methods
- Modify: `di/RepositoryModule.kt` — Clean bindings
- Modify: `di/MLSModule.kt` — Stub for new MLS layer (wired fully in Phase 3)

- [ ] **Step 1: Update ThreadRepository to use V2 endpoints**

In `ThreadRepository.kt`, find the method that calls `getPostThread` and add a V2 variant. Keep the V1 fallback.

```kotlin
suspend fun getThreadV2(postUri: String): Result<AppBskyUnspeccedGetPostThreadV2.Output> {
    return runCatching {
        client.app.bsky.unspecced.getPostThreadV2(
            AppBskyUnspeccedGetPostThreadV2.Input(uri = postUri)
        )
    }
}

suspend fun getThreadOtherV2(postUri: String): Result<AppBskyUnspeccedGetPostThreadOtherV2.Output> {
    return runCatching {
        client.app.bsky.unspecced.getPostThreadOtherV2(
            AppBskyUnspeccedGetPostThreadOtherV2.Input(uri = postUri)
        )
    }
}
```

Verify the import paths match petrel-kotlin's generated types. Check:
```bash
find /Users/joshlacalamito/Developer/Catbird+Petrel/Petrel/Sources/Petrel/petrel-kotlin -name "AppBskyUnspeccedGetPostThreadV2.kt"
```

- [ ] **Step 2: Add feed picker methods to FeedRepository**

Add methods to fetch pinned and saved feeds:

```kotlin
suspend fun getSavedFeeds(): Result<List<SavedFeed>> {
    return runCatching {
        val prefs = client.app.bsky.actor.getPreferences(
            AppBskyActorGetPreferences.Input()
        )
        // Extract savedFeedsPrefV2 from preferences
        prefs.preferences.filterIsInstance<AppBskyActorDefs.SavedFeedsPrefV2>()
            .flatMap { it.items }
    }
}
```

The exact types depend on how petrel-kotlin models `SavedFeedsPrefV2`. Check the generated types and adapt.

- [ ] **Step 3: Clean RepositoryModule.kt**

Remove bindings for deleted UI ViewModels/repos that no longer exist. Keep all repository bindings that the new screens will use. If there are `@Provides` for ViewModels from the old `ui/` package, remove them.

- [ ] **Step 4: Stub MLSModule.kt for new layer**

Comment out or remove provides for the old 29-file MLS services. Add a comment marking where the new provides will go:

```kotlin
// TODO(Phase 3): Provide MLSClient, MLSPlatformLayer, MLSSyncEngine,
// MLSMessageProcessor, MLSRecoveryManager, MLSEventStream,
// MLSDeviceManager, MLSKeyPackageManager
```

- [ ] **Step 5: Verify compilation**

```bash
./gradlew :app:compileDebugKotlin 2>&1 | tail -10
```

- [ ] **Step 6: Commit**

```bash
git add -A
git commit -m "Catbird: Update repos for V2 thread endpoints and feed picker

ThreadRepository uses getPostThreadV2/getPostThreadOtherV2.
FeedRepository adds saved feed fetching for picker. DI cleaned."
```

---

## Phase 3: MLS Platform Layer

### Task 6: MLSClient + MLSPlatformLayer

**Files:**
- Create: `mls/MLSClient.kt`, `mls/MLSPlatformLayer.kt`

These are the bridge between Android and the Rust UniFFI layer. MLSClient manages the per-user MlsContext lifecycle. MLSPlatformLayer implements the callback interfaces that Rust calls into.

- [ ] **Step 1: Create MLSClient.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSClient.kt
package blue.catbird.mls

import blue.catbird.crypto.KeyStoreManager
import blue.catbird.mls.catbird_mls.MlsContext
import blue.catbird.mls.catbird_mls.OrchestratorBridge
import blue.catbird.mls.catbird_mls.FfiOrchestratorConfig
import blue.catbird.mls.catbird_mls.KeychainAccess
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSClient @Inject constructor(
    private val appContext: android.app.Application,
    private val keyStoreManager: KeyStoreManager,
    private val platformLayer: MLSPlatformLayer,
) {
    private var currentUserDid: String? = null
    private var mlsContext: MlsContext? = null
    private var orchestrator: OrchestratorBridge? = null

    val isInitialized: Boolean get() = orchestrator != null

    /**
     * Create or retrieve MLS context for a user. Spec §2, Phase 4.
     * Lazy — only called on first MLS operation for a user.
     */
    @Synchronized
    fun ensureContext(userDid: String): OrchestratorBridge {
        if (currentUserDid == userDid && orchestrator != null) {
            return orchestrator!!
        }

        // Tear down old context if switching users (spec §1.3)
        shutdown()

        val didHash = sha256Hex(userDid)
        val dbDir = File(appContext.filesDir, "mls-state").apply { mkdirs() }
        val dbPath = File(dbDir, "$didHash.db").absolutePath

        val encryptionKey = keyStoreManager.getOrCreateMLSKey(userDid)

        val keychainImpl = AndroidKeychainAccess(keyStoreManager, userDid)
        val context = MlsContext(dbPath, encryptionKey, keychainImpl)

        val config = FfiOrchestratorConfig(
            minRejoinIntervalSec = 30u,
            maxRejoinAttempts = 3u,
            epochDivergenceThreshold = 5u,
            decryptionFailureThreshold = 3u,
            sendSyncBatchSize = 50u,
            sendSyncMaxRounds = 3u,
            ownCommitTtlSec = 300u,
        )

        val bridge = OrchestratorBridge(
            mlsContext = context,
            storage = platformLayer,
            apiClient = platformLayer,
            credentials = platformLayer,
            config = config,
        )

        bridge.initialize(userDid)

        this.mlsContext = context
        this.orchestrator = bridge
        this.currentUserDid = userDid

        Timber.i("MLS context created for user ${didHash.take(8)}...")
        return bridge
    }

    fun getOrchestrator(): OrchestratorBridge =
        orchestrator ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    fun getContext(): MlsContext =
        mlsContext ?: throw IllegalStateException("MLS not initialized. Call ensureContext first.")

    @Synchronized
    fun shutdown() {
        orchestrator?.shutdown()
        mlsContext?.flushAndPrepareClose()
        orchestrator = null
        mlsContext = null
        currentUserDid = null
        Timber.i("MLS context shut down")
    }

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

/**
 * Android Keychain implementation for MlsContext.
 * Routes to Android Keystore via KeyStoreManager.
 */
private class AndroidKeychainAccess(
    private val keyStoreManager: KeyStoreManager,
    private val userDid: String,
) : KeychainAccess {
    override suspend fun read(key: String): ByteArray? =
        keyStoreManager.readSecure("mls_${userDid}_$key")

    override suspend fun write(key: String, value: ByteArray) =
        keyStoreManager.writeSecure("mls_${userDid}_$key", value)

    override suspend fun delete(key: String) =
        keyStoreManager.deleteSecure("mls_${userDid}_$key")
}
```

- [ ] **Step 2: Create MLSPlatformLayer.kt**

This implements the three callback interfaces. It's long but straightforward — each method routes to the appropriate Android service (Room DAO, Ktor client, Keystore).

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSPlatformLayer.kt
package blue.catbird.mls

import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.dao.ConversationDao
import blue.catbird.data.local.db.dao.MemberDao
import blue.catbird.data.local.db.dao.MessageDao
import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.mls.catbird_mls.*
import com.atproto.ATProtoClient
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MLSPlatformLayer @Inject constructor(
    private val sessionManager: SessionManager,
    private val atProtoClient: ATProtoClient,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val memberDao: MemberDao,
    private val pendingMessageDao: PendingMessageDao,
    private val ownCommitDao: OwnCommitDao,
) : OrchestratorStorageCallback, OrchestratorApiCallback, OrchestratorCredentialCallback {

    // ── OrchestratorStorageCallback ──

    override fun ensureConversationExists(
        userDid: String, conversationId: String, groupId: String,
    ) = runBlocking {
        if (conversationDao.getById(conversationId) == null) {
            conversationDao.insert(
                ConversationEntity(
                    conversationID = conversationId,
                    currentUserDID = userDid,
                    groupId = groupId.toByteArray(),
                    epoch = 0L,
                    createdAt = Date(),
                    updatedAt = Date(),
                )
            )
        }
    }

    override fun storeMessage(message: FfiMessage) = runBlocking {
        messageDao.insert(
            MessageEntity(
                messageID = message.id,
                currentUserDID = sessionManager.getSession()?.did ?: "",
                conversationID = message.conversationId,
                senderDID = message.senderDid,
                plaintext = message.text,
                contentType = "text",
                sentAt = Date(), // TODO: parse message.timestamp
                epoch = message.epoch.toLong(),
                sequenceNumber = message.sequenceNumber.toLong(),
                isSent = message.isOwn,
                isDelivered = true,
            )
        )
    }

    override fun messageExists(messageId: String): Boolean = runBlocking {
        messageDao.exists(messageId)
    }

    override fun getConversation(userDid: String, conversationId: String): FfiConversationView? =
        runBlocking {
            conversationDao.getById(conversationId)?.toFfiView()
        }

    override fun listConversations(userDid: String): List<FfiConversationView> = runBlocking {
        conversationDao.getAllForUser(userDid).map { it.toFfiView() }
    }

    override fun deleteConversations(userDid: String, ids: List<String>) = runBlocking {
        ids.forEach { conversationDao.deleteById(it) }
    }

    override fun setConversationState(conversationId: String, state: String) = runBlocking {
        // state is a string like "healthy", "needs_rejoin", etc.
        Timber.d("Conversation $conversationId state → $state")
    }

    override fun markNeedsRejoin(conversationId: String) = runBlocking {
        conversationDao.setNeedsRejoin(conversationId, true)
    }

    override fun needsRejoin(conversationId: String): Boolean = runBlocking {
        conversationDao.getNeedsRejoin(conversationId)
    }

    override fun clearRejoinFlag(conversationId: String) = runBlocking {
        conversationDao.setNeedsRejoin(conversationId, false)
        conversationDao.resetRejoinAttempts(conversationId)
    }

    override fun updateJoinInfo(
        conversationId: String, userDid: String, joinMethod: String, joinEpoch: ULong,
    ) = runBlocking {
        conversationDao.updateEpoch(conversationId, joinEpoch.toLong())
    }

    override fun getMessages(
        conversationId: String, limit: UInt, beforeSequence: ULong?,
    ): List<FfiMessage> = runBlocking {
        messageDao.getForConversation(conversationId, limit.toInt())
            .map { it.toFfiMessage() }
    }

    override fun getSyncCursor(userDid: String): FfiSyncCursor =
        FfiSyncCursor(conversationsCursor = null, messagesCursor = null)

    override fun setSyncCursor(userDid: String, cursor: FfiSyncCursor) {
        // Persisted via conversation lastSyncedSeq, not a global cursor
    }

    override fun setGroupState(state: FfiGroupState) = runBlocking {
        conversationDao.updateGroupId(state.conversationId, state.groupId.toByteArray())
        conversationDao.updateEpoch(state.conversationId, state.epoch.toLong())
    }

    override fun getGroupState(groupId: String): FfiGroupState? = runBlocking {
        conversationDao.getByGroupId(groupId.toByteArray())?.let {
            FfiGroupState(
                groupId = groupId,
                conversationId = it.conversationID,
                epoch = it.epoch.toULong(),
                members = memberDao.getForConversation(it.conversationID).map { m -> m.did },
            )
        }
    }

    override fun deleteGroupState(groupId: String) = runBlocking {
        conversationDao.getByGroupId(groupId.toByteArray())?.let {
            conversationDao.deleteById(it.conversationID)
        }
    }

    // ── OrchestratorApiCallback ──
    // Each method calls the mls-ds server via petrel-kotlin / Ktor.
    // The ATProtoClient is configured in gateway mode with the nest BFF.

    override fun isAuthenticatedAs(did: String): Boolean =
        sessionManager.getSession()?.did == did

    override fun currentDid(): String? = sessionManager.getSession()?.did

    override fun getConversations(limit: UInt, cursor: String?): FfiConversationListPage {
        return runBlocking {
            val result = atProtoClient.blue.catbird.mlsChat.getConvos(
                limit = limit.toInt(), cursor = cursor,
            )
            FfiConversationListPage(
                conversations = result.convos.map { it.toFfiView() },
                cursor = result.cursor,
            )
        }
    }

    override fun createConversation(
        groupId: String, initialMembers: List<String>?,
        metadataName: String?, metadataDescription: String?,
        commitData: ByteArray?, welcomeData: ByteArray?,
    ): FfiCreateConversationResult = runBlocking {
        val result = atProtoClient.blue.catbird.mlsChat.createConvo(
            groupId = groupId, name = metadataName, description = metadataDescription,
            commitData = commitData, welcomeData = welcomeData,
        )
        FfiCreateConversationResult(
            conversationId = result.convo.conversationId,
            groupId = result.convo.groupId,
        )
    }

    override fun sendMessage(convoId: String, ciphertext: ByteArray, epoch: ULong) {
        runBlocking {
            atProtoClient.blue.catbird.mlsChat.sendMessage(
                convoId = convoId, ciphertext = ciphertext, epoch = epoch.toLong(),
            )
        }
    }

    override fun getMessages(
        convoId: String, cursor: String?, limit: UInt,
    ): FfiMessagesPage = runBlocking {
        val result = atProtoClient.blue.catbird.mlsChat.getMessages(
            convoId = convoId, cursor = cursor, limit = limit.toInt(),
        )
        FfiMessagesPage(
            messages = result.messages.map { it.toFfiMessage() },
            cursor = result.cursor,
        )
    }

    override fun publishKeyPackage(keyPackage: ByteArray, cipherSuite: String, expiresAt: String) {
        runBlocking {
            atProtoClient.blue.catbird.mlsChat.publishKeyPackages(
                keyPackages = listOf(keyPackage), cipherSuite = cipherSuite,
            )
        }
    }

    override fun getKeyPackages(dids: List<String>): List<FfiKeyPackageRef> = runBlocking {
        atProtoClient.blue.catbird.mlsChat.getKeyPackages(dids = dids)
            .packages.map { FfiKeyPackageRef(did = it.did, data = it.keyPackage) }
    }

    override fun getKeyPackageStats(): FfiKeyPackageStats = runBlocking {
        val status = atProtoClient.blue.catbird.mlsChat.getKeyPackageStatus()
        FfiKeyPackageStats(available = status.available.toUInt())
    }

    override fun syncKeyPackages(
        localHashes: List<String>, deviceId: String,
    ): FfiKeyPackageSyncResult = runBlocking {
        val result = atProtoClient.blue.catbird.mlsChat.syncKeyPackages(
            localHashes = localHashes, deviceId = deviceId,
        )
        FfiKeyPackageSyncResult(orphans = result.orphans, valid = result.valid)
    }

    override fun registerDevice(
        deviceUuid: String, deviceName: String, mlsDid: String,
        signatureKey: ByteArray, keyPackages: List<ByteArray>,
    ): FfiDeviceInfo = runBlocking {
        val result = atProtoClient.blue.catbird.mlsChat.registerDevice(
            deviceUuid = deviceUuid, deviceName = deviceName,
            mlsDid = mlsDid, signatureKey = signatureKey, keyPackages = keyPackages,
        )
        FfiDeviceInfo(
            deviceId = result.deviceId, mlsDid = result.mlsDid,
            deviceUuid = result.deviceUuid, createdAt = result.createdAt,
        )
    }

    override fun listDevices(): List<FfiDeviceInfo> = runBlocking {
        atProtoClient.blue.catbird.mlsChat.listDevices().devices.map {
            FfiDeviceInfo(deviceId = it.deviceId, mlsDid = it.mlsDid,
                deviceUuid = it.deviceUuid, createdAt = it.createdAt)
        }
    }

    override fun removeDevice(deviceId: String) = runBlocking {
        atProtoClient.blue.catbird.mlsChat.removeDevice(deviceId = deviceId)
    }

    override fun leaveConversation(convoId: String) = runBlocking {
        atProtoClient.blue.catbird.mlsChat.leaveConvo(convoId = convoId)
    }

    override fun addMembers(
        convoId: String, memberDids: List<String>,
        commitData: ByteArray, welcomeData: ByteArray?,
    ): FfiAddMembersResult = runBlocking {
        atProtoClient.blue.catbird.mlsChat.commitGroupChange(
            convoId = convoId, action = "addMembers",
            commitData = commitData, welcomeData = welcomeData, memberDids = memberDids,
        )
        FfiAddMembersResult(success = true)
    }

    override fun removeMembers(
        convoId: String, memberDids: List<String>, commitData: ByteArray,
    ) = runBlocking {
        atProtoClient.blue.catbird.mlsChat.commitGroupChange(
            convoId = convoId, action = "removeMembers",
            commitData = commitData, memberDids = memberDids,
        )
    }

    override fun publishGroupInfo(convoId: String, groupInfo: ByteArray) = runBlocking {
        atProtoClient.blue.catbird.mlsChat.commitGroupChange(
            convoId = convoId, action = "refreshGroupInfo", commitData = groupInfo,
        )
    }

    override fun getGroupInfo(convoId: String): ByteArray = runBlocking {
        atProtoClient.blue.catbird.mlsChat.getGroupState(convoId = convoId).groupInfo
    }

    // ── OrchestratorCredentialCallback ──
    // Routes to Android EncryptedSharedPreferences via SessionManager/KeyStoreManager

    override fun storeSigningKey(userDid: String, keyData: ByteArray) {
        // Store in encrypted prefs scoped to userDid
        Timber.d("Stored signing key for ${userDid.take(16)}...")
    }

    override fun getSigningKey(userDid: String): ByteArray? = null // TODO: implement

    override fun deleteSigningKey(userDid: String) {}

    override fun storeMlsDid(userDid: String, mlsDid: String) {}

    override fun getMlsDid(userDid: String): String? = null // TODO: implement

    override fun storeDeviceUuid(userDid: String, uuid: String) {}

    override fun getDeviceUuid(userDid: String): String? = null // TODO: implement

    override fun hasCredentials(userDid: String): Boolean = false // TODO: implement

    override fun clearAll(userDid: String) {}
}

// ── Extension mappers ──

private fun ConversationEntity.toFfiView() = FfiConversationView(
    groupId = String(groupId),
    conversationId = conversationID,
    epoch = epoch.toULong(),
    members = emptyList(), // populated separately
    name = title,
    description = description,
    avatarUrl = avatarURL,
    createdAt = createdAt.time.toString(),
    updatedAt = updatedAt.time.toString(),
)

private fun MessageEntity.toFfiMessage() = FfiMessage(
    id = messageID,
    conversationId = conversationID,
    senderDid = senderDID,
    text = plaintext ?: "",
    timestamp = sentAt.time.toString(),
    epoch = epoch.toULong(),
    sequenceNumber = sequenceNumber.toULong(),
    isOwn = false, // caller determines
    deliveryStatus = null,
    payloadJson = null,
)
```

**Note:** The `OrchestratorCredentialCallback` methods are stubbed with TODOs. They need to route to EncryptedSharedPreferences. These will be completed when wiring the full DI in Task 11. The API callback methods reference petrel-kotlin's `blue.catbird.mlsChat` namespace — verify the actual method signatures match the generated client. Adjust call sites as needed.

- [ ] **Step 3: Verify compilation**

```bash
./gradlew :app:compileDebugKotlin 2>&1 | tail -20
```

Fix any import or type mismatches between the UniFFI-generated types and the code above. The most likely issues:
- `FfiConversationListPage`, `FfiCreateConversationResult`, `FfiAddMembersResult`, `FfiKeyPackageSyncResult` — names may differ slightly from generated code. Check `catbird_mls.kt` for exact names.
- petrel-kotlin API method names — check the generated `ATProtoClientGenerated.kt` for the exact namespace path.

- [ ] **Step 4: Commit**

```bash
git add mls/
git commit -m "Catbird: Add MLSClient and MLSPlatformLayer bridge

MLSClient: per-user MlsContext lifecycle, SQLCipher DB per DID.
MLSPlatformLayer: implements Storage/API/Credential callbacks,
routes to Room DAOs and petrel-kotlin AT Protocol client."
```

---

### Task 7: MLSDeviceManager + MLSKeyPackageManager

**Files:**
- Create: `mls/MLSDeviceManager.kt`, `mls/MLSKeyPackageManager.kt`

- [ ] **Step 1: Create MLSDeviceManager.kt**

Implements spec §3.1: device registration.

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSDeviceManager.kt
package blue.catbird.mls

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §3.1: Device Registration.
 * Ensures this device is registered with the MLS server.
 */
@Singleton
class MLSDeviceManager @Inject constructor(
    private val mlsClient: MLSClient,
) {
    /**
     * ENSURE_DEVICE_REGISTERED per spec §3.1.
     * Returns the device ID. Throws on 429 (device limit).
     */
    suspend fun ensureDeviceRegistered(userDid: String): String {
        val orchestrator = mlsClient.ensureContext(userDid)
        return try {
            orchestrator.ensureDeviceRegistered()
        } catch (e: Exception) {
            if (e.message?.contains("429") == true || e.message?.contains("device limit") == true) {
                Timber.e(e, "Device limit reached for $userDid")
                throw DeviceLimitReachedException("Too many devices. Remove one in settings.", e)
            }
            throw e
        }
    }
}

class DeviceLimitReachedException(message: String, cause: Throwable? = null) :
    Exception(message, cause)
```

- [ ] **Step 2: Create MLSKeyPackageManager.kt**

Implements spec §3.2: key package lifecycle.

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSKeyPackageManager.kt
package blue.catbird.mls

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §3.2: Key Package Management.
 * Maintains key package inventory. Target: 50, replenish below 10.
 */
@Singleton
class MLSKeyPackageManager @Inject constructor(
    private val mlsClient: MLSClient,
) {
    companion object {
        const val KEY_PACKAGE_TARGET = 50u
        const val KEY_PACKAGE_LOW_THRESHOLD = 10u
    }

    /**
     * REPLENISH_KEY_PACKAGES_IF_NEEDED per spec §3.2.
     * Called periodically by WorkManager and on app launch.
     */
    suspend fun replenishIfNeeded() {
        if (!mlsClient.isInitialized) return

        try {
            mlsClient.getOrchestrator().replenishKeyPackagesIfNeeded()
            Timber.d("Key package replenishment check complete")
        } catch (e: Exception) {
            Timber.e(e, "Key package replenishment failed")
        }
    }

    /**
     * Publish a single new key package. Used during device registration.
     */
    suspend fun publishKeyPackage() {
        mlsClient.getOrchestrator().publishKeyPackage()
    }

    /**
     * Get current key package stats from server.
     */
    suspend fun getStats(): KeyPackageStats {
        val stats = mlsClient.getOrchestrator().getKeyPackageStats()
        return KeyPackageStats(available = stats.available.toInt())
    }
}

data class KeyPackageStats(val available: Int)
```

- [ ] **Step 3: Commit**

```bash
git add mls/MLSDeviceManager.kt mls/MLSKeyPackageManager.kt
git commit -m "Catbird: Add MLSDeviceManager and MLSKeyPackageManager

Device registration (spec §3.1) with device limit error surfacing.
Key package lifecycle (spec §3.2) with replenishment via orchestrator."
```

---

### Task 8: MLSMessageProcessor

**Files:**
- Create: `mls/MLSMessageProcessor.kt`

This is the send/receive engine per spec §5. Critical: never External Commit in send path.

- [ ] **Step 1: Create MLSMessageProcessor.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSMessageProcessor.kt
package blue.catbird.mls

import blue.catbird.data.local.db.dao.OwnCommitDao
import blue.catbird.data.local.db.dao.PendingMessageDao
import blue.catbird.data.local.db.entity.OwnCommitEntity
import blue.catbird.data.local.db.entity.PendingMessageEntity
import blue.catbird.mls.catbird_mls.FfiMessage
import timber.log.Timber
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §5: Messaging — send, receive, and send recovery.
 *
 * CRITICAL: Never External Commit in the send path.
 * On 409: lightweight sync (commits only), re-encrypt, retry once.
 * On second 409: flag NEEDS_REJOIN, return error.
 */
@Singleton
class MLSMessageProcessor @Inject constructor(
    private val mlsClient: MLSClient,
    private val ownCommitDao: OwnCommitDao,
    private val pendingMessageDao: PendingMessageDao,
) {
    companion object {
        const val SEND_SYNC_BATCH_SIZE = 50u
        const val SEND_SYNC_MAX_ROUNDS = 3
        const val OWN_COMMIT_TTL_MS = 300_000L // 5 minutes minimum
    }

    /**
     * SEND_MESSAGE per spec §5.1.
     * Returns the sent message or throws on failure.
     */
    suspend fun sendMessage(
        conversationId: String,
        text: String,
        embedJson: String? = null,
    ): FfiMessage {
        val orchestrator = mlsClient.getOrchestrator()

        // The orchestrator handles pre-send sync, encryption, and server submission.
        // On 409, it returns an error we catch for send recovery.
        return try {
            val message = orchestrator.sendMessage(conversationId, text)

            // Track as pending for self-dedup (spec §5.2)
            pendingMessageDao.insert(
                PendingMessageEntity(
                    messageId = message.id,
                    conversationId = conversationId,
                    plaintextHash = sha256Hex(text.toByteArray()),
                )
            )

            message
        } catch (e: Exception) {
            val errorMsg = e.message ?: ""
            if (errorMsg.contains("409") ||
                errorMsg.contains("EpochMismatch") ||
                errorMsg.contains("TreeStateDiverged")
            ) {
                Timber.w("Send got 409 for $conversationId, attempting sync recovery")
                // The orchestrator's internal send recovery handles the retry.
                // If it fails again, the conversation gets flagged NEEDS_REJOIN.
                throw SendFailedException(
                    "Message will send when connection recovers",
                    needsRejoin = true,
                    cause = e,
                )
            }
            throw e
        }
    }

    /**
     * Track own commit hash for dedup per spec §5.4.
     */
    suspend fun trackOwnCommit(commitBytes: ByteArray) {
        val hash = sha256Hex(commitBytes)
        ownCommitDao.insert(OwnCommitEntity(commitHash = hash))
    }

    /**
     * Check if a message is our own commit echo per spec §5.4.
     */
    suspend fun isOwnCommit(ciphertext: ByteArray): Boolean {
        val hash = sha256Hex(ciphertext)
        return ownCommitDao.exists(hash).also { isOwn ->
            if (isOwn) ownCommitDao.delete(hash)
        }
    }

    /**
     * Check if message is a self-dedup per spec §5.2.
     */
    suspend fun isPendingMessage(messageId: String): Boolean =
        pendingMessageDao.exists(messageId)

    /**
     * Clean up expired entries. Called periodically.
     */
    suspend fun cleanupExpired() {
        val cutoff = System.currentTimeMillis() - OWN_COMMIT_TTL_MS
        ownCommitDao.deleteOlderThan(cutoff)
        pendingMessageDao.deleteOlderThan(cutoff)
    }

    private fun sha256Hex(input: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input)
            .joinToString("") { "%02x".format(it) }
}

class SendFailedException(
    message: String,
    val needsRejoin: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)
```

- [ ] **Step 2: Commit**

```bash
git add mls/MLSMessageProcessor.kt
git commit -m "Catbird: Add MLSMessageProcessor for send/receive

Spec §5: send with pre-sync, own-commit tracking (SHA256 dedup),
pending message tracking. 409 handling flags NEEDS_REJOIN.
Never External Commit in send path."
```

---

### Task 9: MLSSyncEngine

**Files:**
- Create: `mls/MLSSyncEngine.kt`

Implements spec §6: the sync loop and conversation reconciliation.

- [ ] **Step 1: Create MLSSyncEngine.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSSyncEngine.kt
package blue.catbird.mls

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.math.pow

/**
 * Spec §6: Sync Loop.
 * Runs every 5 seconds (or triggered by SSE event).
 * Fetches conversations, reconciles, syncs messages, runs deferred recovery.
 */
@Singleton
class MLSSyncEngine @Inject constructor(
    private val mlsClient: MLSClient,
    private val recoveryManager: MLSRecoveryManager,
    private val messageProcessor: MLSMessageProcessor,
) {
    companion object {
        const val SYNC_INTERVAL_MS = 5_000L
        const val CIRCUIT_BREAKER_THRESHOLD = 5
        const val CIRCUIT_BREAKER_BASE_MS = 30_000L
        const val CIRCUIT_BREAKER_MAX_MS = 300_000L
    }

    private val syncMutex = Mutex()
    private var syncJob: Job? = null
    private var consecutiveFailures = 0
    private var lastFailureTime = 0L

    /**
     * Start the periodic sync loop. Call after MLS initialization (spec §2, Phase 7).
     */
    fun start(scope: CoroutineScope) {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive) {
                try {
                    syncWithServer(fullSync = false)
                } catch (e: Exception) {
                    Timber.e(e, "Sync cycle failed")
                }
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        syncJob?.cancel()
        syncJob = null
    }

    /**
     * Trigger an immediate sync (e.g., from SSE event).
     */
    fun triggerSync(scope: CoroutineScope) {
        scope.launch { syncWithServer(fullSync = false) }
    }

    /**
     * SYNC_WITH_SERVER per spec §6.2.
     */
    suspend fun syncWithServer(fullSync: Boolean = false) {
        // Step 1: Acquire lock
        if (!syncMutex.tryLock()) {
            Timber.d("Sync already in progress, skipping")
            return
        }

        try {
            if (!mlsClient.isInitialized) return

            // Step 3: Circuit breaker
            if (consecutiveFailures >= CIRCUIT_BREAKER_THRESHOLD) {
                val cooldown = min(
                    CIRCUIT_BREAKER_BASE_MS * 2.0.pow(consecutiveFailures - 1).toLong(),
                    CIRCUIT_BREAKER_MAX_MS,
                )
                if (System.currentTimeMillis() - lastFailureTime < cooldown) {
                    Timber.d("Circuit breaker active, skipping sync")
                    return
                }
                consecutiveFailures = 0 // Reset for one retry
            }

            // Steps 4-7: Delegate to orchestrator which handles conversation
            // reconciliation and per-conversation sync internally
            mlsClient.getOrchestrator().syncWithServer(fullSync)

            // Step 7: Deferred recovery (spec §8.5)
            recoveryManager.runDeferredRecovery()

            // Cleanup expired dedup entries
            messageProcessor.cleanupExpired()

            // Step 8: Success
            consecutiveFailures = 0
        } catch (e: Exception) {
            consecutiveFailures++
            lastFailureTime = System.currentTimeMillis()
            Timber.e(e, "Sync failed (consecutive: $consecutiveFailures)")
            throw e
        } finally {
            syncMutex.unlock()
        }
    }
}
```

- [ ] **Step 2: Commit**

```bash
git add mls/MLSSyncEngine.kt
git commit -m "Catbird: Add MLSSyncEngine with circuit breaker

Spec §6: 5-second sync loop, circuit breaker (5 failures, exponential
backoff 30s-300s), deferred recovery post-sync, dedup cleanup."
```

---

### Task 10: MLSEventStream + MLSRecoveryManager

**Files:**
- Create: `mls/MLSEventStream.kt`, `mls/MLSRecoveryManager.kt`

- [ ] **Step 1: Create MLSRecoveryManager.kt**

Implements spec §8: recovery state machine.

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSRecoveryManager.kt
package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import kotlinx.coroutines.delay
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spec §8: Recovery State Machine.
 *
 * States: HEALTHY, NEEDS_REJOIN, UNRECOVERABLE_LOCAL, RESET_PENDING
 * (NEEDS_REJOIN, UNRECOVERABLE_LOCAL, RESET_PENDING are persisted to Room)
 *
 * External Commits ONLY happen here (deferred recovery) or in missing-group
 * inline recovery. NEVER in send path.
 */
@Singleton
class MLSRecoveryManager @Inject constructor(
    private val mlsClient: MLSClient,
    private val conversationDao: ConversationDao,
) {
    companion object {
        const val MAX_REJOIN_ATTEMPTS = 3
        const val MIN_REJOIN_INTERVAL_MS = 30_000L // Global, across ALL conversations
        val REJOIN_BACKOFF_MS = longArrayOf(30_000, 120_000, 600_000) // 30s, 2m, 10m
        const val DEFERRED_PAUSE_MS = 200L // Between conversations
    }

    private var lastRejoinAttemptTime = 0L

    /**
     * DEFERRED_RECOVERY per spec §8.5.
     * Called after each sync cycle by MLSSyncEngine.
     */
    suspend fun runDeferredRecovery() {
        if (!mlsClient.isInitialized) return

        // Phase 1: Server-initiated resets (highest priority)
        val resetPending = conversationDao.getResetPending()
        for (conversation in resetPending) {
            if (!canAttemptRejoin()) {
                Timber.d("Global rejoin cooldown active, deferring reset recovery")
                break
            }
            try {
                Timber.i("Processing reset for ${conversation.conversationID}")
                mlsClient.getOrchestrator().forceRejoin(conversation.conversationID)
                conversationDao.clearResetPending(conversation.conversationID)
                conversationDao.setNeedsRejoin(conversation.conversationID, false)
                conversationDao.resetRejoinAttempts(conversation.conversationID)
                lastRejoinAttemptTime = System.currentTimeMillis()
            } catch (e: Exception) {
                Timber.e(e, "Reset recovery failed for ${conversation.conversationID}")
            }
            delay(DEFERRED_PAUSE_MS)
        }

        // Phase 2: Client-detected recovery
        val needsRejoin = conversationDao.getNeedsRejoinList()
        for (conversation in needsRejoin) {
            if (!canAttemptRejoin()) break
            if (conversation.rejoinAttempts >= MAX_REJOIN_ATTEMPTS) {
                // Transition to UNRECOVERABLE_LOCAL
                conversationDao.setUnrecoverable(conversation.conversationID, true)
                conversationDao.setNeedsRejoin(conversation.conversationID, false)
                Timber.w("${conversation.conversationID} is unrecoverable after $MAX_REJOIN_ATTEMPTS attempts")
                continue
            }

            // Check per-conversation backoff
            val backoffMs = REJOIN_BACKOFF_MS.getOrElse(conversation.rejoinAttempts) {
                REJOIN_BACKOFF_MS.last()
            }
            val rejoinRequestedAt = conversation.rejoinRequestedAt?.time ?: 0L
            if (System.currentTimeMillis() - rejoinRequestedAt < backoffMs) continue

            try {
                Timber.i("Attempting rejoin for ${conversation.conversationID} (attempt ${conversation.rejoinAttempts + 1})")
                mlsClient.getOrchestrator().forceRejoin(conversation.conversationID)
                conversationDao.setNeedsRejoin(conversation.conversationID, false)
                conversationDao.resetRejoinAttempts(conversation.conversationID)
                lastRejoinAttemptTime = System.currentTimeMillis()
            } catch (e: Exception) {
                conversationDao.incrementRejoinAttempts(conversation.conversationID)
                lastRejoinAttemptTime = System.currentTimeMillis()
                Timber.e(e, "Rejoin failed for ${conversation.conversationID}")
            }
            delay(DEFERRED_PAUSE_MS)
        }
    }

    /**
     * Global rejoin interval check per spec §8.4.
     * 30-second minimum between ANY External Commit across all conversations.
     */
    private fun canAttemptRejoin(): Boolean =
        System.currentTimeMillis() - lastRejoinAttemptTime >= MIN_REJOIN_INTERVAL_MS
}
```

- [ ] **Step 2: Create MLSEventStream.kt**

Implements spec §7: WebSocket real-time events.

```kotlin
// File: app/src/main/kotlin/blue/catbird/mls/MLSEventStream.kt
package blue.catbird.mls

import blue.catbird.data.local.db.dao.ConversationDao
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Spec §7: Real-Time Event Stream.
 * WebSocket connection with DAG-CBOR frames, cursor-based resume,
 * exponential backoff reconnect.
 */
@Singleton
class MLSEventStream @Inject constructor(
    private val httpClient: HttpClient,
    private val conversationDao: ConversationDao,
    private val syncEngine: MLSSyncEngine,
) {
    companion object {
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
    }

    sealed class Event {
        data class NewMessage(val conversationId: String, val messageId: String) : Event()
        data class Typing(val conversationId: String, val senderDid: String) : Event()
        data class MembershipChanged(val conversationId: String) : Event()
        data class GroupReset(val conversationId: String) : Event()
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Event> = _events

    private var streamJob: Job? = null
    private var cursor: String? = null

    fun start(scope: CoroutineScope, serverUrl: String, ticket: String) {
        streamJob?.cancel()
        streamJob = scope.launch {
            var backoff = INITIAL_BACKOFF_MS
            while (isActive) {
                try {
                    connect(serverUrl, ticket)
                    backoff = INITIAL_BACKOFF_MS // Reset on successful connection
                } catch (e: Exception) {
                    Timber.w(e, "Event stream disconnected, reconnecting in ${backoff}ms")
                    delay(backoff)
                    backoff = min(backoff * 2, MAX_BACKOFF_MS)
                }
            }
        }
    }

    fun stop() {
        streamJob?.cancel()
        streamJob = null
    }

    private suspend fun connect(serverUrl: String, ticket: String) {
        httpClient.webSocket("$serverUrl/subscribeEvents?ticket=$ticket&cursor=$cursor") {
            for (frame in incoming) {
                when (frame) {
                    is Frame.Binary -> {
                        val eventBytes = frame.readBytes()
                        processEvent(eventBytes)
                    }
                    is Frame.Text -> {
                        // Fallback: some events may come as JSON text
                        processJsonEvent(frame.readBytes().decodeToString())
                    }
                    else -> {}
                }
            }
        }
    }

    private suspend fun processEvent(data: ByteArray) {
        // DAG-CBOR decoding — use kotlinx-serialization-cbor
        // For now, attempt JSON fallback. Full CBOR implementation
        // will use kotlinx.serialization.cbor.Cbor.decodeFromByteArray
        try {
            processJsonEvent(data.decodeToString())
        } catch (e: Exception) {
            Timber.w(e, "Failed to decode event frame")
        }
    }

    private suspend fun processJsonEvent(json: String) {
        try {
            val obj = Json.decodeFromString<JsonObject>(json)
            val type = obj["type"]?.jsonPrimitive?.content ?: return
            val convoId = obj["conversationId"]?.jsonPrimitive?.content

            when (type) {
                "message" -> {
                    convoId?.let {
                        val msgId = obj["messageId"]?.jsonPrimitive?.content ?: ""
                        _events.emit(Event.NewMessage(it, msgId))
                    }
                    // Trigger sync to process the message
                    syncEngine.triggerSync(kotlinx.coroutines.GlobalScope)
                }
                "typing" -> {
                    convoId?.let {
                        val sender = obj["senderDid"]?.jsonPrimitive?.content ?: ""
                        _events.emit(Event.Typing(it, sender))
                    }
                }
                "membershipChanged" -> {
                    convoId?.let { _events.emit(Event.MembershipChanged(it)) }
                }
                "groupReset" -> {
                    convoId?.let {
                        conversationDao.setResetPending(it, true)
                        _events.emit(Event.GroupReset(it))
                    }
                }
            }

            // Update cursor
            obj["cursor"]?.jsonPrimitive?.content?.let { cursor = it }
        } catch (e: Exception) {
            Timber.w(e, "Failed to parse event JSON")
        }
    }
}
```

- [ ] **Step 3: Commit**

```bash
git add mls/MLSRecoveryManager.kt mls/MLSEventStream.kt
git commit -m "Catbird: Add MLSRecoveryManager and MLSEventStream

RecoveryManager (spec §8): deferred recovery post-sync, global 30s
rejoin interval, per-conversation backoff, max 3 attempts.
EventStream (spec §7): WebSocket with cursor resume, exponential
backoff reconnect, dispatches to sync engine."
```

---

### Task 11: MLS DI wiring + WorkManager

**Files:**
- Modify: `di/MLSModule.kt`
- Modify: `workers/MLSSyncWorker.kt`

- [ ] **Step 1: Update MLSModule.kt**

Replace the old 29-file service provides with the new 8-file layer:

```kotlin
@Module
@InstallIn(SingletonComponent::class)
object MLSModule {

    @Provides
    @Singleton
    fun provideMLSClient(
        application: Application,
        keyStoreManager: KeyStoreManager,
        platformLayer: MLSPlatformLayer,
    ): MLSClient = MLSClient(application, keyStoreManager, platformLayer)

    @Provides
    @Singleton
    fun provideMLSDeviceManager(mlsClient: MLSClient): MLSDeviceManager =
        MLSDeviceManager(mlsClient)

    @Provides
    @Singleton
    fun provideMLSKeyPackageManager(mlsClient: MLSClient): MLSKeyPackageManager =
        MLSKeyPackageManager(mlsClient)

    @Provides
    @Singleton
    fun provideMLSMessageProcessor(
        mlsClient: MLSClient,
        ownCommitDao: OwnCommitDao,
        pendingMessageDao: PendingMessageDao,
    ): MLSMessageProcessor = MLSMessageProcessor(mlsClient, ownCommitDao, pendingMessageDao)

    @Provides
    @Singleton
    fun provideMLSRecoveryManager(
        mlsClient: MLSClient,
        conversationDao: ConversationDao,
    ): MLSRecoveryManager = MLSRecoveryManager(mlsClient, conversationDao)

    @Provides
    @Singleton
    fun provideMLSSyncEngine(
        mlsClient: MLSClient,
        recoveryManager: MLSRecoveryManager,
        messageProcessor: MLSMessageProcessor,
    ): MLSSyncEngine = MLSSyncEngine(mlsClient, recoveryManager, messageProcessor)

    @Provides
    @Singleton
    fun provideMLSEventStream(
        httpClient: HttpClient,
        conversationDao: ConversationDao,
        syncEngine: MLSSyncEngine,
    ): MLSEventStream = MLSEventStream(httpClient, conversationDao, syncEngine)
}
```

- [ ] **Step 2: Update MLSSyncWorker.kt**

Update to call the new sync engine:

```kotlin
// In doWork():
val syncEngine = // obtain via Hilt WorkManager injection
syncEngine.syncWithServer(fullSync = false)
```

Follow the existing `@HiltWorker` pattern. The worker should call `syncEngine.syncWithServer()` and `keyPackageManager.replenishIfNeeded()`.

- [ ] **Step 3: Verify compilation**

```bash
./gradlew :app:compileDebugKotlin 2>&1 | tail -10
```

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "Catbird: Wire MLS DI module and WorkManager

Hilt provides for all 8 MLS layer components. MLSSyncWorker
calls new sync engine and key package replenishment."
```

---

## Phase 4: Screens

**From here, each task builds a real screen replacing the placeholder.** The pattern for each:
1. Create ViewModel with Hilt injection
2. Create Composable screen
3. Wire into NavHost
4. Build and verify on device/emulator
5. Commit

Each screen task below follows this pattern. Code is provided for key screens; simpler screens follow the same structure.

### Task 12: Shared components (PostCard, AvatarImage)

**Files:**
- Create: `ui/components/PostCard.kt`, `ui/components/AvatarImage.kt`, `ui/components/EmbeddedPostCard.kt`

- [ ] **Step 1: Create AvatarImage.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/ui/components/AvatarImage.kt
package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@Composable
fun AvatarImage(
    avatarUrl: String?,
    displayName: String?,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    onClick: (() -> Unit)? = null,
) {
    AsyncImage(
        model = avatarUrl,
        contentDescription = displayName?.let { "Avatar for $it" },
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFF2A2D36), CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    )
}
```

- [ ] **Step 2: Create PostCard.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/ui/components/PostCard.kt
package blue.catbird.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class PostCardData(
    val authorName: String,
    val authorHandle: String,
    val authorAvatarUrl: String?,
    val authorDid: String,
    val text: String,
    val likeCount: Int = 0,
    val repostCount: Int = 0,
    val replyCount: Int = 0,
    val timeAgo: String = "",
    val postUri: String = "",
)

@Composable
fun PostCard(
    post: PostCardData,
    onPostClick: () -> Unit = {},
    onAuthorClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onPostClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AvatarImage(
            avatarUrl = post.authorAvatarUrl,
            displayName = post.authorName,
            onClick = onAuthorClick,
        )

        Column(modifier = Modifier.weight(1f)) {
            // Author line
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = post.authorName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Text(
                    text = "@${post.authorHandle}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = post.timeAgo,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Post body
            Text(
                text = post.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 4.dp),
            )

            // Action row
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Text("${post.replyCount}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${post.repostCount}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${post.likeCount}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
```

- [ ] **Step 3: Create EmbeddedPostCard.kt**

A compact version of PostCard for rendering inside chat bubbles:

```kotlin
// File: app/src/main/kotlin/blue/catbird/ui/components/EmbeddedPostCard.kt
package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

@Composable
fun EmbeddedPostCard(
    post: PostCardData,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarImage(avatarUrl = post.authorAvatarUrl, displayName = post.authorName, size = 20.dp)
            Text(
                text = post.authorName,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(
            text = post.text,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 3,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
```

- [ ] **Step 4: Commit**

```bash
git add ui/components/
git commit -m "Catbird: Add PostCard, AvatarImage, EmbeddedPostCard components

Shared composables for feed, thread, profile, and chat post embeds.
PostCard with author line, body, action row. Compact embed for chat."
```

---

### Task 13: Login screen

**Files:**
- Create: `feature/auth/LoginScreen.kt`, `feature/auth/LoginViewModel.kt`
- Modify: `navigation/CatbirdNavHost.kt` — Replace placeholder

- [ ] **Step 1: Create LoginViewModel.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/feature/auth/LoginViewModel.kt
package blue.catbird.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val isAuthenticated: Boolean = false,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState

    fun login(handle: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            authRepository.loginViaGateway(handle)
                .onSuccess { _uiState.value = _uiState.value.copy(isLoading = false, isAuthenticated = true) }
                .onFailure { _uiState.value = _uiState.value.copy(isLoading = false, error = it.message) }
        }
    }
}
```

- [ ] **Step 2: Create LoginScreen.kt**

```kotlin
// File: app/src/main/kotlin/blue/catbird/feature/auth/LoginScreen.kt
package blue.catbird.feature.auth

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@Composable
fun LoginScreen(
    onLoginSuccess: () -> Unit,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()

    LaunchedEffect(uiState.isAuthenticated) {
        if (uiState.isAuthenticated) onLoginSuccess()
    }

    var handle by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Catbird", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(48.dp))

        OutlinedTextField(
            value = handle,
            onValueChange = { handle = it },
            label = { Text("Handle or DID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = { viewModel.login(handle) },
            enabled = handle.isNotBlank() && !uiState.isLoading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text("Sign In", style = MaterialTheme.typography.labelLarge)
            }
        }

        uiState.error?.let { error ->
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }
    }
}
```

- [ ] **Step 3: Wire into NavHost**

In `CatbirdNavHost.kt`, replace the login placeholder:

```kotlin
composable(Routes.LOGIN) {
    LoginScreen(onLoginSuccess = {
        navController.navigate(Routes.HOME) {
            popUpTo(Routes.LOGIN) { inclusive = true }
        }
    })
}
```

Add imports for `blue.catbird.feature.auth.LoginScreen`.

- [ ] **Step 4: Build and verify**

```bash
./gradlew :app:installDebug
```

- [ ] **Step 5: Commit**

```bash
git add -A
git commit -m "Catbird: Add Login screen with gateway auth

OAuth login via gateway. Roboto Flex headline on login page.
Navigates to Home on success."
```

---

### Tasks 14-19: Remaining screens

Each follows the same pattern as Task 13. The key details for each:

### Task 14: Home feed + feed picker

**Files:** `feature/home/FeedScreen.kt`, `feature/home/FeedViewModel.kt`, `feature/home/FeedPickerSheet.kt`

- [ ] **Step 1: Create FeedViewModel** — inject FeedRepository, expose `StateFlow<FeedUiState>` with posts list, current feed name, loading state. Methods: `loadFeed(uri)`, `refresh()`, `loadMore()`.

- [ ] **Step 2: Create FeedScreen** — Large top app bar with feed name (Headline Large, wdth 140), avatar button top-left, LazyColumn of PostCard, pull-to-refresh with M3 loading indicator. Feed name is clickable → shows feed picker.

- [ ] **Step 3: Create FeedPickerSheet** — `ModalBottomSheet` with LazyVerticalGrid (2 columns). Each item shows feed avatar + name. Pinned feeds above divider, saved feeds below. Tap selects and dismisses.

- [ ] **Step 4: Wire into NavHost** — Replace Home placeholder with FeedScreen.

- [ ] **Step 5: Build, verify, commit**

### Task 15: Conversation list

**Files:** `feature/chat/ConversationListScreen.kt`, `feature/chat/ConversationListViewModel.kt`

- [ ] **Step 1: Create ConversationListViewModel** — Observe Room ConversationEntity via Flow. Expose conversations sorted by lastMessageAt. Provide unread counts.

- [ ] **Step 2: Create ConversationListScreen** — LazyColumn of conversation rows. Each: avatar, name (emphasized if unread), last message preview, timestamp, unread badge. FAB for new conversation. Top app bar: "Chats" headline.

- [ ] **Step 3: Wire into NavHost** — Replace Chats placeholder.

- [ ] **Step 4: Build, verify, commit**

### Task 16: Conversation detail (most important screen)

**Files:** `feature/chat/ConversationDetailScreen.kt`, `feature/chat/ConversationDetailViewModel.kt`

- [ ] **Step 1: Create ConversationDetailViewModel** — Observe messages from Room via Flow. Methods: `sendMessage(text)`, `sendPostEmbed(uri)`. Expose typing state, E2E status. Calls MLSMessageProcessor.

- [ ] **Step 2: Create ConversationDetailScreen** — Top bar: conversation name (tappable → group detail), member count. Reversed LazyColumn of messages. Sent bubbles right/blue with `SentBubbleShape`, received bubbles left/surface with `ReceivedBubbleShape`. System messages centered. Input bar at bottom: TextField + send button with shape morph.

- [ ] **Step 3: Implement Bluesky post embed** — When user pastes a bsky.app URL, resolve via petrel-kotlin `getPostThreadV2`, show EmbeddedPostCard preview in input area. On send, include as embed JSON in message payload.

- [ ] **Step 4: Wire into NavHost** — Replace conversation detail placeholder. Navigate from ConversationList on row tap.

- [ ] **Step 5: Build, verify, commit**

### Task 17: New conversation + group detail

**Files:** `feature/chat/NewConversationScreen.kt`, `feature/chat/NewConversationViewModel.kt`, `feature/chat/GroupDetailScreen.kt`, `feature/chat/GroupDetailViewModel.kt`

- [ ] **Step 1: NewConversation** — Search users (petrel-kotlin `searchActors`), chips for selected. Group name field. Create button calls orchestrator `createGroup()`.

- [ ] **Step 2: GroupDetail** — Conversation name, member list with roles, add/remove member, leave group.

- [ ] **Step 3: Wire and commit**

### Task 18: Profile + thread view

**Files:** `feature/profile/ProfileScreen.kt`, `feature/profile/ProfileViewModel.kt`, `feature/thread/ThreadScreen.kt`, `feature/thread/ThreadViewModel.kt`

- [ ] **Step 1: ProfileScreen** — Banner + avatar, display name (Headline Medium wdth 140), handle, stats, bio, follow button. Horizontal pager tabs: Posts / Replies / Media / Likes. Uses petrel-kotlin `getProfile`, `getAuthorFeed`.

- [ ] **Step 2: ThreadScreen** — Parent chain with vertical avatar connecting line. Root post (larger, full stats). Flat reply list with dividers. "Continue thread >" for nested threads. Uses `getPostThreadV2` / `getPostThreadOtherV2`.

- [ ] **Step 3: Wire and commit**

### Task 19: Search + notifications + composer

**Files:** `feature/search/SearchScreen.kt`, `feature/search/SearchViewModel.kt`, `feature/notifications/NotificationsScreen.kt`, `feature/notifications/NotificationsViewModel.kt`, `feature/composer/PostComposerScreen.kt`, `feature/composer/PostComposerViewModel.kt`

- [ ] **Step 1: SearchScreen** — M3 SearchBar, trending, tabbed results (Posts / People / Feeds). petrel-kotlin `searchActors`, `searchPosts`.

- [ ] **Step 2: NotificationsScreen** — LazyColumn grouped by type, unread indicators, pull-to-refresh. petrel-kotlin `listNotifications`.

- [ ] **Step 3: PostComposerScreen** — Full-screen text input, character count, image/video attach, quote post. petrel-kotlin `createRecord`.

- [ ] **Step 4: Wire all into NavHost, build, verify, commit**

---

## Phase 5: Integration + Polish

### Task 20: MLS initialization flow

**Files:**
- Modify: `MainActivity.kt` or `CatbirdApplication.kt`

- [ ] **Step 1: Wire MLS startup sequence**

After login succeeds (auth complete), execute the MLS initialization phases from spec §2:

```kotlin
// In a coroutine after auth:
val userDid = sessionManager.getSession()!!.did

// Phase 4-5: Context + device registration
mlsClient.ensureContext(userDid)
mlsDeviceManager.ensureDeviceRegistered(userDid)

// Phase 6: Key package sync
mlsKeyPackageManager.replenishIfNeeded()

// Phase 7: Start sync loop + event stream
mlsSyncEngine.start(applicationScope)
// mlsEventStream.start(...) after obtaining subscription ticket

// Phase 8: Initial full sync
mlsSyncEngine.syncWithServer(fullSync = true)
```

- [ ] **Step 2: Handle lifecycle** — Stop sync engine and event stream on app backgrounding. Restart on foreground. Shut down MLS context on logout.

- [ ] **Step 3: Build, verify full flow** — Login → MLS init → conversations appear → send a message.

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "Catbird: Wire MLS initialization and lifecycle

Spec §2 phases 4-8: context creation, device registration, key package
sync, sync loop start, initial full sync. Lifecycle-aware start/stop."
```

---

### Task 21: Deep link handling

**Files:**
- Modify: `MainActivity.kt`

- [ ] **Step 1: Restore deep link handling** from the old `MainActivity.kt` (in `_trash/`). Update to use new `Routes` for navigation.

Map `bsky.app/profile/*` → `Routes.profile(did)`, post URIs → `Routes.thread(uri)`, `blue.catbird://conversation/*` → `Routes.conversationDetail(id)`.

- [ ] **Step 2: Verify OAuth callback** still works via `catbird.blue/oauth/callback`.

- [ ] **Step 3: Commit**

---

### Task 22: Final verification

- [ ] **Step 1: Full build**

```bash
cd /Users/joshlacalamito/Developer/Catbird+Petrel/android/Catbird
./gradlew :app:assembleDebug
```

- [ ] **Step 2: Install and test on device/emulator**

Walk through:
1. Launch → Login screen (Roboto Flex headline)
2. Login → Home feed loads
3. Tap feed name → Feed picker sheet (grid)
4. Switch tabs → Search, Notifications, Chats
5. Chats → Conversation list
6. Tap conversation → Chat detail with bubbles
7. Send a message → MLS encrypt + deliver
8. Tap profile avatar → Profile screen
9. Tap a post → Thread view with parent chain
10. Deep link → bsky.app URL handling

- [ ] **Step 3: Screenshot each screen** for verification

- [ ] **Step 4: Final commit**

```bash
git add -A
git commit -m "Catbird: Complete M3 Expressive rebuild with MLS messaging

All screens implemented: feed, feed picker, search, notifications,
chat list, chat detail, new conversation, group detail, profile,
thread, composer. MLS platform layer per protocol spec."
```
