package blue.catbird

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.services.deeplink.DeepLinkResult
import blue.catbird.services.deeplink.ShareIntentHandler
import blue.catbird.services.deeplink.ShareIntentResult
import blue.catbird.services.mls.MLSService
import blue.catbird.ui.CatbirdApp
import blue.catbird.ui.CatbirdAppState
import blue.catbird.ui.rememberCatbirdAppState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Main entry point for the Catbird Android application.
 *
 * Responsibilities:
 * - Edge-to-edge display and system bar configuration
 * - Deep link handling for `at://`, `https://bsky.app/`, and `blue.catbird://` URIs
 * - Share intent handling (ACTION_SEND / ACTION_SEND_MULTIPLE)
 * - OAuth callback handling (gateway authentication)
 * - Background MLS service initialization
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var mlsService: MLSService
    @Inject lateinit var authRepository: AuthRepository

    /** Held after setContent so onNewIntent can forward deep links. */
    private var appState: CatbirdAppState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        initializeMLS()

        setContent {
            val state = rememberCatbirdAppState()
            appState = state

            // Process the launch intent (deep link or share)
            intent?.let { processIntent(it, state, consume = true) }

            CatbirdApp(appState = state)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        appState?.let { processIntent(intent, it, consume = false) }
    }

    // -----------------------------------------------------------------------
    // Unified intent processing
    // -----------------------------------------------------------------------

    /**
     * Routes an incoming intent through [ShareIntentHandler] and then
     * [CatbirdAppState.handleDeepLink] as appropriate.
     */
    private fun processIntent(intent: Intent, state: CatbirdAppState, consume: Boolean) {
        when (val result = ShareIntentHandler.handle(intent)) {
            is ShareIntentResult.ShareText -> {
                Log.d(TAG, "Share text received [${result.text.length} chars]")
                // TODO: navigate to composer with pre-filled text
            }

            is ShareIntentResult.ShareImage -> {
                Log.d(TAG, "Share image received")
                // TODO: navigate to composer with image attachment
            }

            is ShareIntentResult.ShareImages -> {
                Log.d(TAG, "Share ${result.imageUris.size} images")
                // TODO: navigate to composer with image attachments
            }

            is ShareIntentResult.DeepLink -> {
                val deepResult = state.handleDeepLink(result.uri)
                if (deepResult is DeepLinkResult.OAuthCallback) {
                    handleOAuthCallback(result.uri)
                }
                if (consume) intent.data = null
            }

            ShareIntentResult.Unsupported -> {
                // Check raw data URI as a fallback (e.g. MAIN intent with data)
                intent.data?.let { uri ->
                    val deepResult = state.handleDeepLink(uri)
                    if (deepResult is DeepLinkResult.OAuthCallback) {
                        handleOAuthCallback(uri)
                    }
                    if (consume) intent.data = null
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Private helpers
    // -----------------------------------------------------------------------

    private fun initializeMLS() {
        lifecycleScope.launch {
            try {
                mlsService.initialize()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize MLS", e)
            }
        }
    }

    private fun handleOAuthCallback(uri: Uri) {
        lifecycleScope.launch {
            try {
                authRepository.completeGatewayLogin(uri.toString())
            } catch (e: Exception) {
                Log.e(TAG, "OAuth callback failed", e)
            }
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}
