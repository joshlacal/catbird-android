package blue.catbird

import android.app.Application
import android.os.Build
import android.os.StrictMode
import blue.catbird.BuildConfig
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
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
 *
 * This class is the entry point for the application and is automatically
 * instantiated by Android before any other application code.
 */
@HiltAndroidApp
class CatbirdApplication : Application(), androidx.work.Configuration.Provider, ImageLoaderFactory {
    @Inject
    lateinit var authRepository: blue.catbird.data.auth.AuthRepository

    @Inject
    @blue.catbird.di.ApplicationScope
    lateinit var applicationScope: kotlinx.coroutines.CoroutineScope

    override fun onCreate() {
        super.onCreate()

        // Initialize logging
        initializeLogging()

        // StrictMode is useful when profiling, but detectAll()+penaltyLog()
        // can dominate debug sessions. Keep it opt-in for targeted checks.
        if (BuildConfig.DEBUG && isStrictModeEnabled()) {
            enableStrictMode()
        }

        // Create notification channels
        blue.catbird.services.notifications.NotificationHelper.createNotificationChannels(this)

        Timber.i("Catbird application initialized (version ${BuildConfig.VERSION_NAME})")

        restoreSession()
    }

    @javax.inject.Inject
    lateinit var workerFactory: androidx.hilt.work.HiltWorkerFactory

    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    /**
     * Coil ImageLoader configuration tuned for low-RAM devices (e.g. Moto G 2025 — 3.7 GB RAM).
     *
     * Defaults to ARGB_8888 + 25 % of free RAM as memory cache, which is excessive on entry-level
     * devices. Drops memory budget to 15 %, caps disk cache at 50 MB, and disables crossfade
     * (per-swap allocation cost is brutal during scroll).
     *
     * Note: do NOT set bitmapConfig(RGB_565) here — apply per-request only (PostCard image embeds)
     * because avatars and stickers can carry alpha. Do NOT set respectCacheHeaders(false) until
     * URL immutability is verified for Bluesky avatars/banners.
     */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(50L * 1024 * 1024)
                    .build()
            }
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .crossfade(false)
            .build()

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
        // Could trigger cleanup of caches or non-essential resources
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Timber.d("Application trimming memory (level=$level)")
        // Could trigger cleanup based on trim level
    }
}
