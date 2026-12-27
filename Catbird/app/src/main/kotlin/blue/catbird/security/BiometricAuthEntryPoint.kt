package blue.catbird.security

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BiometricAuthEntryPoint {
    fun biometricAuthManager(): BiometricAuthManager
}

val LocalBiometricAuthManager = staticCompositionLocalOf<BiometricAuthManager?> { null }

/**
 * Returns the nearest [LocalBiometricAuthManager], falling back to the Hilt `@Singleton`
 * [BiometricAuthManager] from the application graph (or `null` in unit tests without Hilt).
 */
@Composable
fun rememberBiometricAuthManager(): BiometricAuthManager? {
    val local = LocalBiometricAuthManager.current
    if (local != null) return local
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            EntryPointAccessors
                .fromApplication(
                    context.applicationContext,
                    BiometricAuthEntryPoint::class.java,
                ).biometricAuthManager()
        }.getOrNull()
    }
}

tailrec fun Context.findFragmentActivity(): FragmentActivity? =
    when (this) {
        is FragmentActivity -> this
        is ContextWrapper -> baseContext.findFragmentActivity()
        else -> null
    }
