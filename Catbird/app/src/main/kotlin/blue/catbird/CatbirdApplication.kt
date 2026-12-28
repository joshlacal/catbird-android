package blue.catbird

import android.app.Application
import android.os.Build
import android.os.StrictMode
import blue.catbird.BuildConfig
import coil3.ImageLoader
import coil3.SingletonImageLoader
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Application class for Catbird
 *
 * Responsibilities:
 * - Initialize Hilt dependency injection (@HiltAndroidApp)
 * - Set up Timber logging for debug and production
 * - Configure StrictMode for debug builds to catch violations early
 * - Provide application-level lifecycle hooks
 * - Manage Coil memory cache on system memory pressure events
 */
@HiltAndroidApp
class CatbirdApplication : Application(), androidx.work.Configuration.Provider, SingletonImageLoader.Factory {
    @Inject
    lateinit var authRepository: blue.catbird.data.auth.AuthRepository

    @Inject
    @blue.catbird.di.ApplicationScope
    lateinit var applicationScope: kotlinx.coroutines.CoroutineScope

    @Inject
    lateinit var injectedImageLoader: dagger.Lazy<ImageLoader>

    @Inject
    lateinit var workerFactory: androidx.hilt.work.HiltWorkerFactory

    @Inject
    lateinit var supportTipStore: blue.catbird.services.billing.SupportTipStore

    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()

        // Initialize logging
        initializeLogging()

        // Capture last sanitized crash trace locally for manual user export (no third-party telemetry SDK)
        blue.catbird.util.LocalCrashLogStore.install(this)

        // StrictMode is useful when profiling, but detectAll()+penaltyLog()
        // can dominate debug sessions. Keep it opt-in for targeted checks.
        if (BuildConfig.DEBUG && isStrictModeEnabled()) {
            enableStrictMode()
        }

        // Create notification channels
        blue.catbird.services.notifications.NotificationHelper.createNotificationChannels(this)

        Timber.i("Catbird application initialized (version ${BuildConfig.VERSION_NAME})")

        restoreSession()
        supportTipStore.start()
    }

    override fun newImageLoader(context: android.content.Context): ImageLoader = injectedImageLoader.get()

    private fun restoreSession() {
        applicationScope.launch {
            try {
                authRepository.restoreSession()
            } catch (e: Exception) {
                Timber.e(e, "Failed to restore gateway session")
            }
        }
    }

    /**
     * Initialize Timber logging
     *
     * In debug builds:
     * - Logs to Logcat with clickable links to source code
     * - Shows method names and line numbers
     *
     * In release builds:
     * - Could add Crashlytics or other production logging
     * - Currently disabled for performance
     */
    private fun initializeLogging() {
        if (BuildConfig.DEBUG) {
            Timber.plant(object : Timber.DebugTree() {
                override fun createStackElementTag(element: StackTraceElement): String {
                    // Include line number in tag for easier debugging
                    return "${super.createStackElementTag(element)}:${element.lineNumber}"
                }
            })
            Timber.d("Timber logging initialized (DEBUG)")
        } else {
            // In production, you might want to add a crash reporting tree
            // Timber.plant(CrashlyticsTree())
            Timber.d("Timber logging initialized (RELEASE)")
        }
    }

    /**
     * Enable StrictMode for debug builds
     *
     * StrictMode helps catch common performance issues during development:
     * - Disk reads/writes on the main thread
     * - Network operations on the main thread
     * - Leaked SQLite cursors
     * - File URI exposure (requires FileProvider)
     *
     * Violations are logged and can optionally crash the app (penaltyDeath)
     */
    private fun enableStrictMode() {
        // Detect violations in thread policy (main thread)
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectAll() // Detect all types of violations
                .penaltyLog() // Log violations to Logcat
                // .penaltyDeath() // Uncomment to crash on violations
                .build()
        )

        // Detect violations in VM policy (process-wide)
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectAll() // Detect all types of violations
                .penaltyLog() // Log violations to Logcat
                // .penaltyDeath() // Uncomment to crash on violations
                .build()
        )

        Timber.d("StrictMode enabled for debug build")
    }

    private fun isStrictModeEnabled(): Boolean =
        getSharedPreferences("catbird_debug", MODE_PRIVATE)
            .getBoolean("strict_mode_enabled", false)

    override fun onLowMemory() {
        super.onLowMemory()
        Timber.w("Application received low memory warning")
        try {
            injectedImageLoader.get().memoryCache?.clear()
        } catch (e: Exception) {
            Timber.e(e, "Failed to clear Coil memory cache on low memory")
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Timber.d("Application trimming memory (level=$level)")
        try {
            val memoryCache = injectedImageLoader.get().memoryCache ?: return
            if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_MODERATE || level >= TRIM_MEMORY_BACKGROUND) {
                memoryCache.clear()
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to trim Coil memory cache on trim memory level $level")
        }
    }
}
