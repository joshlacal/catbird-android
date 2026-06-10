package blue.catbird.ui.settings

import org.junit.Ignore
import org.junit.Test

/**
 * SettingsViewModel and SettingsEvent were moved to _trash/ui_old/ during the April 2026 M3 Expressive rebuild (commit 2226ce4). The settings data layer (blue.catbird.data.settings.SettingsRepository) still exists, but no ViewModel counterpart has been rebuilt under feature/.
 *
 * The original test class is preserved verbatim in the comment block at the
 * bottom of this file so it can be revived when the feature is rebuilt.
 * Do not delete; see backlog item N12.
 */
@Ignore("SettingsViewModel/SettingsEvent moved to _trash/ui_old in Apr 2026 M3 Expressive rebuild (2226ce4); rebuilt app has no settings ViewModel yet — 2026-06-09, N12")
class SettingsViewModelTest {
    @Test
    fun placeholderUntilFeatureIsRebuilt() {
        // Intentionally empty: class-level @Ignore keeps this suite skipped.
    }
}

/* ───────────────────── Original pre-rebuild tests (commented) ───────────────────── */
// package blue.catbird.ui.settings
// 
// import android.content.SharedPreferences
// import blue.catbird.data.settings.ContentLabelPref
// import blue.catbird.data.settings.SettingsRepository
// import blue.catbird.data.settings.TextSize
// import blue.catbird.data.settings.ThemeMode
// import blue.catbird.data.settings.ThreadSort
// import kotlinx.coroutines.Dispatchers
// import kotlinx.coroutines.ExperimentalCoroutinesApi
// import kotlinx.coroutines.test.StandardTestDispatcher
// import kotlinx.coroutines.test.resetMain
// import kotlinx.coroutines.test.setMain
// import org.junit.After
// import org.junit.Assert.assertEquals
// import org.junit.Assert.assertFalse
// import org.junit.Assert.assertTrue
// import org.junit.Before
// import org.junit.Test
// 
// /**
//  * Unit tests for [SettingsViewModel].
//  *
//  * Uses an in-memory [SharedPreferences] via [FakeContext] so the real
//  * [SettingsRepository] works without Android instrumentation.
//  * AuthRepository interactions (sign-out) are tested at the state-transition
//  * level since AuthRepository is a concrete class with heavy dependencies.
//  */
// @OptIn(ExperimentalCoroutinesApi::class)
// class SettingsViewModelTest {
// 
//   private val testDispatcher = StandardTestDispatcher()
//   private lateinit var settingsRepo: SettingsRepository
//   private lateinit var viewModel: SettingsViewModel
// 
//   @Before
//   fun setup() {
//     Dispatchers.setMain(testDispatcher)
//     val fakeContext = FakeContext()
//     settingsRepo = SettingsRepository(fakeContext)
//     // Pass null authRepository — sign-out tests verify state only
//     viewModel = SettingsViewModel(settingsRepo, authRepository = null)
//   }
// 
//   @After
//   fun tearDown() {
//     Dispatchers.resetMain()
//   }
// 
//   // -- Theme ----------------------------------------------------------------
// 
//   @Test
//   fun `initial theme is SYSTEM`() {
//     assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
//   }
// 
//   @Test
//   fun `setTheme to DARK updates state and persists`() {
//     viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.DARK))
//     assertEquals(ThemeMode.DARK, viewModel.uiState.value.themeMode)
//     assertEquals(ThemeMode.DARK, settingsRepo.themeMode)
//   }
// 
//   @Test
//   fun `setTheme to LIGHT updates state`() {
//     viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.LIGHT))
//     assertEquals(ThemeMode.LIGHT, viewModel.uiState.value.themeMode)
//     assertEquals(ThemeMode.LIGHT, settingsRepo.themeMode)
//   }
// 
//   @Test
//   fun `setTheme back to SYSTEM updates state`() {
//     viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.DARK))
//     viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.SYSTEM))
//     assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
//   }
// 
//   // -- Text size ------------------------------------------------------------
// 
//   @Test
//   fun `initial text size is DEFAULT`() {
//     assertEquals(TextSize.DEFAULT, viewModel.uiState.value.textSize)
//   }
// 
//   @Test
//   fun `setTextSize updates state and persists`() {
//     viewModel.onEvent(SettingsEvent.SetTextSize(TextSize.LARGE))
//     assertEquals(TextSize.LARGE, viewModel.uiState.value.textSize)
//     assertEquals(TextSize.LARGE, settingsRepo.textSize)
//   }
// 
//   @Test
//   fun `setTextSize to EXTRA_LARGE`() {
//     viewModel.onEvent(SettingsEvent.SetTextSize(TextSize.EXTRA_LARGE))
//     assertEquals(TextSize.EXTRA_LARGE, viewModel.uiState.value.textSize)
//   }
// 
//   // -- Content preferences --------------------------------------------------
// 
//   @Test
//   fun `adultContent defaults to false`() {
//     assertFalse(viewModel.uiState.value.adultContentEnabled)
//   }
// 
//   @Test
//   fun `setAdultContent toggles adult content`() {
//     viewModel.onEvent(SettingsEvent.SetAdultContent(true))
//     assertTrue(viewModel.uiState.value.adultContentEnabled)
//     assertTrue(settingsRepo.adultContentEnabled)
//   }
// 
//   @Test
//   fun `setThreadSort updates thread sort preference`() {
//     viewModel.onEvent(SettingsEvent.SetThreadSort(ThreadSort.NEWEST))
//     assertEquals(ThreadSort.NEWEST, viewModel.uiState.value.threadSort)
//     assertEquals(ThreadSort.NEWEST, settingsRepo.threadSort)
//   }
// 
//   @Test
//   fun `setThreadSort to MOST_LIKED`() {
//     viewModel.onEvent(SettingsEvent.SetThreadSort(ThreadSort.MOST_LIKED))
//     assertEquals(ThreadSort.MOST_LIKED, viewModel.uiState.value.threadSort)
//   }
// 
//   @Test
//   fun `setContentLabel updates individual label preference`() {
//     viewModel.onEvent(SettingsEvent.SetContentLabel("nsfw", ContentLabelPref.HIDE))
//     assertEquals(ContentLabelPref.HIDE, viewModel.uiState.value.contentLabelPrefs["nsfw"])
//     assertEquals(ContentLabelPref.HIDE, settingsRepo.getContentLabelPref("nsfw"))
//   }
// 
//   @Test
//   fun `setContentLabel to SHOW`() {
//     viewModel.onEvent(SettingsEvent.SetContentLabel("gore", ContentLabelPref.SHOW))
//     assertEquals(ContentLabelPref.SHOW, viewModel.uiState.value.contentLabelPrefs["gore"])
//   }
// 
//   // -- Notification preferences ---------------------------------------------
// 
//   @Test
//   fun `initial notification preferences are all true`() {
//     val state = viewModel.uiState.value
//     assertTrue(state.notifyLikes)
//     assertTrue(state.notifyReposts)
//     assertTrue(state.notifyFollows)
//     assertTrue(state.notifyMentions)
//     assertTrue(state.notifyReplies)
//     assertTrue(state.notifyQuotes)
//     assertTrue(state.notifyDirectMessages)
//   }
// 
//   @Test
//   fun `toggle likes notification off and on`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyLikes(false))
//     assertFalse(viewModel.uiState.value.notifyLikes)
//     assertFalse(settingsRepo.notifyLikes)
// 
//     viewModel.onEvent(SettingsEvent.SetNotifyLikes(true))
//     assertTrue(viewModel.uiState.value.notifyLikes)
//   }
// 
//   @Test
//   fun `toggle reposts notification off`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyReposts(false))
//     assertFalse(viewModel.uiState.value.notifyReposts)
//   }
// 
//   @Test
//   fun `toggle follows notification off`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyFollows(false))
//     assertFalse(viewModel.uiState.value.notifyFollows)
//   }
// 
//   @Test
//   fun `toggle mentions notification off`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyMentions(false))
//     assertFalse(viewModel.uiState.value.notifyMentions)
//   }
// 
//   @Test
//   fun `toggle replies notification off`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyReplies(false))
//     assertFalse(viewModel.uiState.value.notifyReplies)
//   }
// 
//   @Test
//   fun `toggle quotes notification off`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyQuotes(false))
//     assertFalse(viewModel.uiState.value.notifyQuotes)
//   }
// 
//   @Test
//   fun `toggle DMs notification off`() {
//     viewModel.onEvent(SettingsEvent.SetNotifyDirectMessages(false))
//     assertFalse(viewModel.uiState.value.notifyDirectMessages)
//   }
// 
//   // -- Privacy --------------------------------------------------------------
// 
//   @Test
//   fun `hideReadReceipts defaults to false`() {
//     assertFalse(viewModel.uiState.value.hideReadReceipts)
//   }
// 
//   @Test
//   fun `setHideReadReceipts updates state`() {
//     viewModel.onEvent(SettingsEvent.SetHideReadReceipts(true))
//     assertTrue(viewModel.uiState.value.hideReadReceipts)
//     assertTrue(settingsRepo.hideReadReceipts)
//   }
// 
//   // -- Sign out flow (state transitions only) -------------------------------
// 
//   @Test
//   fun `confirmSignOut shows confirmation dialog`() {
//     viewModel.onEvent(SettingsEvent.ConfirmSignOut)
//     assertTrue(viewModel.uiState.value.showSignOutConfirmation)
//   }
// 
//   @Test
//   fun `dismissSignOut hides confirmation dialog`() {
//     viewModel.onEvent(SettingsEvent.ConfirmSignOut)
//     viewModel.onEvent(SettingsEvent.DismissSignOut)
//     assertFalse(viewModel.uiState.value.showSignOutConfirmation)
//   }
// 
//   @Test
//   fun `signOut sets isSigningOut and dismisses dialog`() {
//     viewModel.onEvent(SettingsEvent.ConfirmSignOut)
//     viewModel.onEvent(SettingsEvent.SignOut)
//     assertTrue(viewModel.uiState.value.isSigningOut)
//     assertFalse(viewModel.uiState.value.showSignOutConfirmation)
//   }
// 
//   // -- Delete account dialog ------------------------------------------------
// 
//   @Test
//   fun `showDeleteConfirmation toggles dialog`() {
//     viewModel.onEvent(SettingsEvent.ShowDeleteConfirmation)
//     assertTrue(viewModel.uiState.value.showDeleteConfirmation)
//     viewModel.onEvent(SettingsEvent.DismissDeleteConfirmation)
//     assertFalse(viewModel.uiState.value.showDeleteConfirmation)
//   }
// 
//   // -- Preference persistence round-trip ------------------------------------
// 
//   @Test
//   fun `preferences survive ViewModel recreation`() {
//     viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.DARK))
//     viewModel.onEvent(SettingsEvent.SetTextSize(TextSize.EXTRA_LARGE))
//     viewModel.onEvent(SettingsEvent.SetAdultContent(true))
//     viewModel.onEvent(SettingsEvent.SetThreadSort(ThreadSort.MOST_LIKED))
//     viewModel.onEvent(SettingsEvent.SetNotifyLikes(false))
//     viewModel.onEvent(SettingsEvent.SetHideReadReceipts(true))
// 
//     // Recreate ViewModel with same backing repo
//     val reloaded = SettingsViewModel(settingsRepo, authRepository = null)
//     val state = reloaded.uiState.value
//     assertEquals(ThemeMode.DARK, state.themeMode)
//     assertEquals(TextSize.EXTRA_LARGE, state.textSize)
//     assertTrue(state.adultContentEnabled)
//     assertEquals(ThreadSort.MOST_LIKED, state.threadSort)
//     assertFalse(state.notifyLikes)
//     assertTrue(state.hideReadReceipts)
//   }
// }
// 
// // ===========================================================================
// // Test doubles
// // ===========================================================================
// 
// /**
//  * Minimal [android.content.ContextWrapper] that returns an in-memory
//  * [SharedPreferences] so [SettingsRepository] works without Android.
//  */
// private class FakeContext : android.content.ContextWrapper(null) {
//   private val prefs = InMemorySharedPreferences()
// 
//   override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
// }
// 
// /**
//  * In-memory SharedPreferences for unit tests.
//  */
// private class InMemorySharedPreferences : SharedPreferences {
//   private val data = mutableMapOf<String, Any?>()
//   private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()
// 
//   override fun getAll(): MutableMap<String, *> = data.toMutableMap()
//   override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
//   override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
//     @Suppress("UNCHECKED_CAST") (data[key] as? MutableSet<String> ?: defValues)
//   override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
//   override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
//   override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
//   override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
//   override fun contains(key: String?): Boolean = data.containsKey(key)
// 
//   override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
//     private val pending = mutableMapOf<String, Any?>()
//     private val removals = mutableSetOf<String>()
//     private var clearAll = false
// 
//     override fun putString(key: String?, value: String?) = apply { key?.let { pending[it] = value } }
//     override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { key?.let { pending[it] = values } }
//     override fun putInt(key: String?, value: Int) = apply { key?.let { pending[it] = value } }
//     override fun putLong(key: String?, value: Long) = apply { key?.let { pending[it] = value } }
//     override fun putFloat(key: String?, value: Float) = apply { key?.let { pending[it] = value } }
//     override fun putBoolean(key: String?, value: Boolean) = apply { key?.let { pending[it] = value } }
//     override fun remove(key: String?) = apply { key?.let { removals.add(it) } }
//     override fun clear() = apply { clearAll = true }
// 
//     override fun commit(): Boolean { doApply(); return true }
//     override fun apply() { doApply() }
//     private fun doApply() {
//       if (clearAll) data.clear()
//       removals.forEach { data.remove(it) }
//       data.putAll(pending)
//       pending.keys.forEach { key ->
//         listeners.forEach { it.onSharedPreferenceChanged(this@InMemorySharedPreferences, key) }
//       }
//     }
//   }
// 
//   override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
//     listener?.let { listeners.add(it) }
//   }
// 
//   override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
//     listener?.let { listeners.remove(it) }
//   }
// }
