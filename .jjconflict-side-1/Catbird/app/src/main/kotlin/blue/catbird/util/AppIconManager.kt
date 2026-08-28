package blue.catbird.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import blue.catbird.R
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class AppIconVariant(
    val id: String,
    val label: String,
    val aliasSuffix: String,
    val iconRes: Int,
) {
    DEFAULT("default", "Default", ".MainActivityDefault", R.mipmap.ic_launcher),
    LIGHT("light", "Light", ".MainActivityLight", R.mipmap.ic_launcher),
    DARK("dark", "Dark", ".MainActivityDark", R.mipmap.ic_launcher);

    companion object {
        fun fromId(id: String): AppIconVariant =
            entries.find { it.id == id } ?: DEFAULT
    }
}

@Singleton
class AppIconManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    fun current(): AppIconVariant {
        return AppIconVariant.fromId(settingsRepository.selectedAppIcon)
    }

    fun apply(variant: AppIconVariant) {
        val pm = context.packageManager
        val packageName = context.packageName

        try {
            val targetComponent = ComponentName(packageName, "$packageName${variant.aliasSuffix}")
            pm.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )

            for (other in AppIconVariant.entries) {
                if (other != variant) {
                    val otherComponent = ComponentName(packageName, "$packageName${other.aliasSuffix}")
                    pm.setComponentEnabledSetting(
                        otherComponent,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }

            settingsRepository.selectedAppIcon = variant.id
        } catch (e: Exception) {
            Timber.e(e, "Failed to apply app icon alias")
            settingsRepository.selectedAppIcon = variant.id
        }
    }
}
