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
import blue.catbird.mls.MLSInitializer
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.CatbirdScaffold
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
    @Inject lateinit var authRepository: AuthRepository
    @Inject lateinit var mlsInitializer: MLSInitializer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        lifecycle.addObserver(mlsInitializer)

        setContent {
            CatbirdTheme {
                CatbirdScaffold()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // TODO: reconnect deep link handling
    }

    // -----------------------------------------------------------------------
    // Private helpers — TODO: reconnect after rebuild
    // -----------------------------------------------------------------------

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
