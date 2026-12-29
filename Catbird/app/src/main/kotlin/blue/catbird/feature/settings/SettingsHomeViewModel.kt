package blue.catbird.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.Account
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.FeatureFlags
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.ThemeMode
import blue.catbird.data.settings.UiPreferences
import blue.catbird.domain.model.ProfileDetailed
import blue.catbird.theme.AccentColor
import blue.catbird.util.AppIconVariant
import blue.catbird.util.AppLocales
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsHomeUiState(
    val currentProfile: ProfileDetailed? = null,
    val accounts: List<Account> = emptyList(),
    val isSigningOut: Boolean = false,
    val betaFeaturesAvailable: Boolean = false,
    val appearanceSummary: String? = null,
    val accessibilitySummary: String? = null,
    val languagesSummary: String? = null,
    val appIconSummary: String? = null,
    val notificationsSummary: String? = null,
)

private data class SettingsPreferenceSummaries(
    val appearance: String,
    val accessibility: String,
    val languages: String,
    val appIcon: String,
    val notifications: String,
)

@HiltViewModel
class SettingsHomeViewModel
    @Inject
    constructor(
        private val accountManager: AccountManager,
        private val profileRepository: ProfileRepository,
        private val authRepository: AuthRepository,
        private val featureFlags: FeatureFlags,
        private val settingsRepository: SettingsRepository,
    ) : ViewModel() {
        private val _currentProfile = MutableStateFlow<ProfileDetailed?>(null)
        private val _isSigningOut = MutableStateFlow(false)

        private val notificationsSummaryFlow: Flow<String> =
            combine(
                listOf(
                    settingsRepository.observeNotifyLikes(),
                    settingsRepository.observeNotifyReposts(),
                    settingsRepository.observeNotifyFollows(),
                    settingsRepository.observeNotifyMentions(),
                    settingsRepository.observeNotifyReplies(),
                    settingsRepository.observeNotifyQuotes(),
                    settingsRepository.observeNotifyDirectMessages(),
                ),
            ) { enabledFlags ->
                formatNotificationsSummary(enabledFlags.toList())
            }

        private val preferenceSummariesFlow: Flow<SettingsPreferenceSummaries> =
            combine(
                settingsRepository.observeUiPreferences(),
                settingsRepository.observeAppLanguage(),
                settingsRepository.observePrimaryLanguage(),
                settingsRepository.observeSelectedAppIcon(),
                notificationsSummaryFlow,
            ) { uiPrefs, appLanguage, primaryLanguage, selectedAppIcon, notificationsSummary ->
                SettingsPreferenceSummaries(
                    appearance = formatAppearanceSummary(uiPrefs),
                    accessibility = formatAccessibilitySummary(uiPrefs),
                    languages = formatLanguagesSummary(appLanguage, primaryLanguage),
                    appIcon = AppIconVariant.fromId(selectedAppIcon).label,
                    notifications = notificationsSummary,
                )
            }

        val uiState: StateFlow<SettingsHomeUiState> =
            combine(
                _currentProfile,
                accountManager.accounts,
                _isSigningOut,
                preferenceSummariesFlow,
            ) { profile, accounts, isSigningOut, summaries ->
                SettingsHomeUiState(
                    currentProfile = profile,
                    accounts = accounts,
                    isSigningOut = isSigningOut,
                    betaFeaturesAvailable = featureFlags.betaFeaturesScreenAvailable,
                    appearanceSummary = summaries.appearance,
                    accessibilitySummary = summaries.accessibility,
                    languagesSummary = summaries.languages,
                    appIconSummary = summaries.appIcon,
                    notificationsSummary = summaries.notifications,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = buildInitialState(),
            )

        init {
            loadProfile()
        }

        private fun buildInitialState(): SettingsHomeUiState {
            val uiPrefs = settingsRepository.uiPreferences
            val notificationFlags =
                listOf(
                    settingsRepository.notifyLikes,
                    settingsRepository.notifyReposts,
                    settingsRepository.notifyFollows,
                    settingsRepository.notifyMentions,
                    settingsRepository.notifyReplies,
                    settingsRepository.notifyQuotes,
                    settingsRepository.notifyDirectMessages,
                )
            return SettingsHomeUiState(
                accounts = accountManager.accounts.value,
                betaFeaturesAvailable = featureFlags.betaFeaturesScreenAvailable,
                appearanceSummary = formatAppearanceSummary(uiPrefs),
                accessibilitySummary = formatAccessibilitySummary(uiPrefs),
                languagesSummary = formatLanguagesSummary(settingsRepository.appLanguage, settingsRepository.primaryLanguage),
                appIconSummary = AppIconVariant.fromId(settingsRepository.selectedAppIcon).label,
                notificationsSummary = formatNotificationsSummary(notificationFlags),
            )
        }

        private fun loadProfile() {
            val currentDid = accountManager.currentDid.value
            if (currentDid != null) {
                viewModelScope.launch {
                    val result = profileRepository.getProfile(currentDid)
                    result.onSuccess {
                        _currentProfile.value = it
                    }
                }
            }
        }

        fun signOutAll(onDone: () -> Unit) {
            if (_isSigningOut.value) return
            _isSigningOut.value = true

            viewModelScope.launch {
                try {
                    val allAccounts = accountManager.accounts.value
                    // Each account is named. Moving the selection and then signing out "the
                    // current account" only ever signed out the account that was signed in.
                    for (account in allAccounts) {
                        authRepository.logoutAccount(account.did)
                    }
                    authRepository.logout()
                    _isSigningOut.value = false
                    onDone()
                } catch (e: Exception) {
                    _isSigningOut.value = false
                    onDone()
                }
            }
        }
    }

internal fun formatAppearanceSummary(uiPreferences: UiPreferences): String {
    val themeLabel =
        when (uiPreferences.themeMode) {
            ThemeMode.SYSTEM -> "System"
            ThemeMode.LIGHT -> "Light"
            ThemeMode.DARK ->
                if (uiPreferences.darkThemeStyle == DarkThemeStyle.DARK) {
                    "True Black"
                } else {
                    "Dim"
                }
        }
    val accentLabel =
        when (val choice = uiPreferences.accentColor) {
            is AccentChoice.Dynamic -> "Dynamic"
            is AccentChoice.Brand -> accentDisplayName(AccentColor.fromTokenKey(choice.tokenKey))
        }
    return "$themeLabel · $accentLabel"
}

private fun accentDisplayName(accent: AccentColor): String =
    when (accent) {
        AccentColor.Catbird -> "Catbird Blue"
        AccentColor.Twilight -> "Twilight Indigo"
        AccentColor.Lavender -> "Lavender Purple"
        AccentColor.Sunrise -> "Sunrise Orange"
        AccentColor.Aurora -> "Aurora Teal"
        AccentColor.Dusk -> "Dusk Rose"
        AccentColor.Midnight -> "Midnight Slate"
    }

internal fun formatAccessibilitySummary(uiPreferences: UiPreferences): String {
    val active =
        buildList {
            if (uiPreferences.increaseContrast) add("High contrast")
            if (uiPreferences.reduceMotion) add("Reduce motion")
            if (uiPreferences.largeAltBadgeEnabled) add("Large ALT badge")
            if (uiPreferences.hapticsDisabled) add("Haptics off")
        }
    return if (active.isEmpty()) "Standard" else active.take(2).joinToString(" · ")
}

internal fun formatLanguagesSummary(
    appLanguage: String,
    primaryLanguage: String,
): String {
    val sanitizedAppLang = AppLocales.sanitizeAppLanguageTag(appLanguage)
    val appLabel =
        if (sanitizedAppLang.isNotEmpty()) {
            AppLocales.APP_LANGUAGES.find { it.first == sanitizedAppLang }?.second
        } else {
            null
        }
    return appLabel
        ?: AppLocales.ALL_LANGUAGES.find { it.first == primaryLanguage }?.second
        ?: primaryLanguage.ifBlank { "English" }
}

internal fun formatNotificationsSummary(enabledFlags: List<Boolean>): String {
    val enabledCount = enabledFlags.count { it }
    return when {
        enabledFlags.isEmpty() || enabledCount == enabledFlags.size -> "All enabled"
        enabledCount == 0 -> "Muted"
        else -> "$enabledCount of ${enabledFlags.size} enabled"
    }
}
