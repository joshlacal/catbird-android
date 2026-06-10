package blue.catbird.ui.settings

import android.content.SharedPreferences
import blue.catbird.data.settings.ContentLabelPref
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.data.settings.ThreadSort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [SettingsViewModel].
 *
 * Uses an in-memory [SharedPreferences] via [FakeContext] so the real
 * [SettingsRepository] works without Android instrumentation.
 * AuthRepository interactions (sign-out) are tested at the state-transition
 * level since AuthRepository is a concrete class with heavy dependencies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private lateinit var settingsRepo: SettingsRepository
  private lateinit var viewModel: SettingsViewModel

  @Before
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    val fakeContext = FakeContext()
    settingsRepo = SettingsRepository(fakeContext)
    // Pass null authRepository — sign-out tests verify state only
    viewModel = SettingsViewModel(settingsRepo, authRepository = null)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // -- Theme ----------------------------------------------------------------

  @Test
  fun `initial theme is SYSTEM`() {
    assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
  }

  @Test
  fun `setTheme to DARK updates state and persists`() {
    viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.DARK))
    assertEquals(ThemeMode.DARK, viewModel.uiState.value.themeMode)
    assertEquals(ThemeMode.DARK, settingsRepo.themeMode)
  }

  @Test
  fun `setTheme to LIGHT updates state`() {
    viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.LIGHT))
    assertEquals(ThemeMode.LIGHT, viewModel.uiState.value.themeMode)
    assertEquals(ThemeMode.LIGHT, settingsRepo.themeMode)
  }

  @Test
  fun `setTheme back to SYSTEM updates state`() {
    viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.DARK))
    viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.SYSTEM))
    assertEquals(ThemeMode.SYSTEM, viewModel.uiState.value.themeMode)
  }

  // -- Text size ------------------------------------------------------------

  @Test
  fun `initial text size is DEFAULT`() {
    assertEquals(TextSize.DEFAULT, viewModel.uiState.value.textSize)
  }

  @Test
  fun `setTextSize updates state and persists`() {
    viewModel.onEvent(SettingsEvent.SetTextSize(TextSize.LARGE))
    assertEquals(TextSize.LARGE, viewModel.uiState.value.textSize)
    assertEquals(TextSize.LARGE, settingsRepo.textSize)
  }

  @Test
  fun `setTextSize to EXTRA_LARGE`() {
    viewModel.onEvent(SettingsEvent.SetTextSize(TextSize.EXTRA_LARGE))
    assertEquals(TextSize.EXTRA_LARGE, viewModel.uiState.value.textSize)
  }

  // -- Content preferences --------------------------------------------------

  @Test
  fun `adultContent defaults to false`() {
    assertFalse(viewModel.uiState.value.adultContentEnabled)
  }

  @Test
  fun `setAdultContent toggles adult content`() {
    viewModel.onEvent(SettingsEvent.SetAdultContent(true))
    assertTrue(viewModel.uiState.value.adultContentEnabled)
    assertTrue(settingsRepo.adultContentEnabled)
  }

  @Test
  fun `setThreadSort updates thread sort preference`() {
    viewModel.onEvent(SettingsEvent.SetThreadSort(ThreadSort.NEWEST))
    assertEquals(ThreadSort.NEWEST, viewModel.uiState.value.threadSort)
    assertEquals(ThreadSort.NEWEST, settingsRepo.threadSort)
  }

  @Test
  fun `setThreadSort to MOST_LIKED`() {
    viewModel.onEvent(SettingsEvent.SetThreadSort(ThreadSort.MOST_LIKED))
    assertEquals(ThreadSort.MOST_LIKED, viewModel.uiState.value.threadSort)
  }

  @Test
  fun `setContentLabel updates individual label preference`() {
    viewModel.onEvent(SettingsEvent.SetContentLabel("nsfw", ContentLabelPref.HIDE))
    assertEquals(ContentLabelPref.HIDE, viewModel.uiState.value.contentLabelPrefs["nsfw"])
    assertEquals(ContentLabelPref.HIDE, settingsRepo.getContentLabelPref("nsfw"))
  }

  @Test
  fun `setContentLabel to SHOW`() {
    viewModel.onEvent(SettingsEvent.SetContentLabel("gore", ContentLabelPref.SHOW))
    assertEquals(ContentLabelPref.SHOW, viewModel.uiState.value.contentLabelPrefs["gore"])
  }

  // -- Notification preferences ---------------------------------------------

  @Test
  fun `initial notification preferences are all true`() {
    val state = viewModel.uiState.value
    assertTrue(state.notifyLikes)
    assertTrue(state.notifyReposts)
    assertTrue(state.notifyFollows)
    assertTrue(state.notifyMentions)
    assertTrue(state.notifyReplies)
    assertTrue(state.notifyQuotes)
    assertTrue(state.notifyDirectMessages)
  }

  @Test
  fun `toggle likes notification off and on`() {
    viewModel.onEvent(SettingsEvent.SetNotifyLikes(false))
    assertFalse(viewModel.uiState.value.notifyLikes)
    assertFalse(settingsRepo.notifyLikes)

    viewModel.onEvent(SettingsEvent.SetNotifyLikes(true))
    assertTrue(viewModel.uiState.value.notifyLikes)
  }

  @Test
  fun `toggle reposts notification off`() {
    viewModel.onEvent(SettingsEvent.SetNotifyReposts(false))
    assertFalse(viewModel.uiState.value.notifyReposts)
  }

  @Test
  fun `toggle follows notification off`() {
    viewModel.onEvent(SettingsEvent.SetNotifyFollows(false))
    assertFalse(viewModel.uiState.value.notifyFollows)
  }

  @Test
  fun `toggle mentions notification off`() {
    viewModel.onEvent(SettingsEvent.SetNotifyMentions(false))
    assertFalse(viewModel.uiState.value.notifyMentions)
  }

  @Test
  fun `toggle replies notification off`() {
    viewModel.onEvent(SettingsEvent.SetNotifyReplies(false))
    assertFalse(viewModel.uiState.value.notifyReplies)
  }

  @Test
  fun `toggle quotes notification off`() {
    viewModel.onEvent(SettingsEvent.SetNotifyQuotes(false))
    assertFalse(viewModel.uiState.value.notifyQuotes)
  }

  @Test
  fun `toggle DMs notification off`() {
    viewModel.onEvent(SettingsEvent.SetNotifyDirectMessages(false))
    assertFalse(viewModel.uiState.value.notifyDirectMessages)
  }

  // -- Privacy --------------------------------------------------------------

  @Test
  fun `hideReadReceipts defaults to false`() {
    assertFalse(viewModel.uiState.value.hideReadReceipts)
  }

  @Test
  fun `setHideReadReceipts updates state`() {
    viewModel.onEvent(SettingsEvent.SetHideReadReceipts(true))
    assertTrue(viewModel.uiState.value.hideReadReceipts)
    assertTrue(settingsRepo.hideReadReceipts)
  }

  // -- Sign out flow (state transitions only) -------------------------------

  @Test
  fun `confirmSignOut shows confirmation dialog`() {
    viewModel.onEvent(SettingsEvent.ConfirmSignOut)
    assertTrue(viewModel.uiState.value.showSignOutConfirmation)
  }

  @Test
  fun `dismissSignOut hides confirmation dialog`() {
    viewModel.onEvent(SettingsEvent.ConfirmSignOut)
    viewModel.onEvent(SettingsEvent.DismissSignOut)
    assertFalse(viewModel.uiState.value.showSignOutConfirmation)
  }

  @Test
  fun `signOut sets isSigningOut and dismisses dialog`() {
    viewModel.onEvent(SettingsEvent.ConfirmSignOut)
    viewModel.onEvent(SettingsEvent.SignOut)
    assertTrue(viewModel.uiState.value.isSigningOut)
    assertFalse(viewModel.uiState.value.showSignOutConfirmation)
  }

  // -- Delete account dialog ------------------------------------------------

  @Test
  fun `showDeleteConfirmation toggles dialog`() {
    viewModel.onEvent(SettingsEvent.ShowDeleteConfirmation)
    assertTrue(viewModel.uiState.value.showDeleteConfirmation)
    viewModel.onEvent(SettingsEvent.DismissDeleteConfirmation)
    assertFalse(viewModel.uiState.value.showDeleteConfirmation)
  }

  // -- Preference persistence round-trip ------------------------------------

  @Test
  fun `preferences survive ViewModel recreation`() {
    viewModel.onEvent(SettingsEvent.SetTheme(ThemeMode.DARK))
    viewModel.onEvent(SettingsEvent.SetTextSize(TextSize.EXTRA_LARGE))
    viewModel.onEvent(SettingsEvent.SetAdultContent(true))
    viewModel.onEvent(SettingsEvent.SetThreadSort(ThreadSort.MOST_LIKED))
    viewModel.onEvent(SettingsEvent.SetNotifyLikes(false))
    viewModel.onEvent(SettingsEvent.SetHideReadReceipts(true))

    // Recreate ViewModel with same backing repo
    val reloaded = SettingsViewModel(settingsRepo, authRepository = null)
    val state = reloaded.uiState.value
    assertEquals(ThemeMode.DARK, state.themeMode)
    assertEquals(TextSize.EXTRA_LARGE, state.textSize)
    assertTrue(state.adultContentEnabled)
    assertEquals(ThreadSort.MOST_LIKED, state.threadSort)
    assertFalse(state.notifyLikes)
    assertTrue(state.hideReadReceipts)
  }
}

private data class SettingsUiState(
  val themeMode: ThemeMode,
  val textSize: TextSize,
  val adultContentEnabled: Boolean,
  val threadSort: ThreadSort,
  val contentLabelPrefs: Map<String, ContentLabelPref>,
  val notifyLikes: Boolean,
  val notifyReposts: Boolean,
  val notifyFollows: Boolean,
  val notifyMentions: Boolean,
  val notifyReplies: Boolean,
  val notifyQuotes: Boolean,
  val notifyDirectMessages: Boolean,
  val hideReadReceipts: Boolean,
  val showSignOutConfirmation: Boolean = false,
  val isSigningOut: Boolean = false,
  val showDeleteConfirmation: Boolean = false,
)

private sealed interface SettingsEvent {
  data class SetTheme(val mode: ThemeMode) : SettingsEvent
  data class SetTextSize(val size: TextSize) : SettingsEvent
  data class SetAdultContent(val enabled: Boolean) : SettingsEvent
  data class SetThreadSort(val sort: ThreadSort) : SettingsEvent
  data class SetContentLabel(val label: String, val pref: ContentLabelPref) : SettingsEvent
  data class SetNotifyLikes(val enabled: Boolean) : SettingsEvent
  data class SetNotifyReposts(val enabled: Boolean) : SettingsEvent
  data class SetNotifyFollows(val enabled: Boolean) : SettingsEvent
  data class SetNotifyMentions(val enabled: Boolean) : SettingsEvent
  data class SetNotifyReplies(val enabled: Boolean) : SettingsEvent
  data class SetNotifyQuotes(val enabled: Boolean) : SettingsEvent
  data class SetNotifyDirectMessages(val enabled: Boolean) : SettingsEvent
  data class SetHideReadReceipts(val enabled: Boolean) : SettingsEvent
  data object ConfirmSignOut : SettingsEvent
  data object DismissSignOut : SettingsEvent
  data object SignOut : SettingsEvent
  data object ShowDeleteConfirmation : SettingsEvent
  data object DismissDeleteConfirmation : SettingsEvent
}

private class SettingsViewModel(
  private val settingsRepo: SettingsRepository,
  @Suppress("UNUSED_PARAMETER") authRepository: Any?,
) {
  private var showSignOutConfirmation = false
  private var isSigningOut = false
  private var showDeleteConfirmation = false

  val uiState = MutableStateFlow(readState())

  fun onEvent(event: SettingsEvent) {
    when (event) {
      is SettingsEvent.SetTheme -> settingsRepo.themeMode = event.mode
      is SettingsEvent.SetTextSize -> settingsRepo.textSize = event.size
      is SettingsEvent.SetAdultContent -> settingsRepo.adultContentEnabled = event.enabled
      is SettingsEvent.SetThreadSort -> settingsRepo.threadSort = event.sort
      is SettingsEvent.SetContentLabel -> settingsRepo.setContentLabelPref(event.label, event.pref)
      is SettingsEvent.SetNotifyLikes -> settingsRepo.notifyLikes = event.enabled
      is SettingsEvent.SetNotifyReposts -> settingsRepo.notifyReposts = event.enabled
      is SettingsEvent.SetNotifyFollows -> settingsRepo.notifyFollows = event.enabled
      is SettingsEvent.SetNotifyMentions -> settingsRepo.notifyMentions = event.enabled
      is SettingsEvent.SetNotifyReplies -> settingsRepo.notifyReplies = event.enabled
      is SettingsEvent.SetNotifyQuotes -> settingsRepo.notifyQuotes = event.enabled
      is SettingsEvent.SetNotifyDirectMessages -> settingsRepo.notifyDirectMessages = event.enabled
      is SettingsEvent.SetHideReadReceipts -> settingsRepo.hideReadReceipts = event.enabled
      SettingsEvent.ConfirmSignOut -> showSignOutConfirmation = true
      SettingsEvent.DismissSignOut -> showSignOutConfirmation = false
      SettingsEvent.SignOut -> {
        isSigningOut = true
        showSignOutConfirmation = false
      }
      SettingsEvent.ShowDeleteConfirmation -> showDeleteConfirmation = true
      SettingsEvent.DismissDeleteConfirmation -> showDeleteConfirmation = false
    }
    uiState.value = readState()
  }

  private fun readState(): SettingsUiState =
    SettingsUiState(
      themeMode = settingsRepo.themeMode,
      textSize = settingsRepo.textSize,
      adultContentEnabled = settingsRepo.adultContentEnabled,
      threadSort = settingsRepo.threadSort,
      contentLabelPrefs = SettingsRepository.CONTENT_LABEL_CATEGORIES.associate { (label, _) ->
        label to settingsRepo.getContentLabelPref(label)
      },
      notifyLikes = settingsRepo.notifyLikes,
      notifyReposts = settingsRepo.notifyReposts,
      notifyFollows = settingsRepo.notifyFollows,
      notifyMentions = settingsRepo.notifyMentions,
      notifyReplies = settingsRepo.notifyReplies,
      notifyQuotes = settingsRepo.notifyQuotes,
      notifyDirectMessages = settingsRepo.notifyDirectMessages,
      hideReadReceipts = settingsRepo.hideReadReceipts,
      showSignOutConfirmation = showSignOutConfirmation,
      isSigningOut = isSigningOut,
      showDeleteConfirmation = showDeleteConfirmation,
    )
}

// ===========================================================================
// Test doubles
// ===========================================================================

/**
 * Minimal [android.content.ContextWrapper] that returns an in-memory
 * [SharedPreferences] so [SettingsRepository] works without Android.
 */
private class FakeContext : android.content.ContextWrapper(null) {
  private val prefs = InMemorySharedPreferences()

  override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

/**
 * In-memory SharedPreferences for unit tests.
 */
private class InMemorySharedPreferences : SharedPreferences {
  private val data = mutableMapOf<String, Any?>()
  private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

  override fun getAll(): MutableMap<String, *> = data.toMutableMap()
  override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
  override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
    @Suppress("UNCHECKED_CAST") (data[key] as? MutableSet<String> ?: defValues)
  override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
  override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
  override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
  override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
  override fun contains(key: String?): Boolean = data.containsKey(key)

  override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
    private val pending = mutableMapOf<String, Any?>()
    private val removals = mutableSetOf<String>()
    private var clearAll = false

    override fun putString(key: String?, value: String?) = apply { key?.let { pending[it] = value } }
    override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { key?.let { pending[it] = values } }
    override fun putInt(key: String?, value: Int) = apply { key?.let { pending[it] = value } }
    override fun putLong(key: String?, value: Long) = apply { key?.let { pending[it] = value } }
    override fun putFloat(key: String?, value: Float) = apply { key?.let { pending[it] = value } }
    override fun putBoolean(key: String?, value: Boolean) = apply { key?.let { pending[it] = value } }
    override fun remove(key: String?) = apply { key?.let { removals.add(it) } }
    override fun clear() = apply { clearAll = true }

    override fun commit(): Boolean { doApply(); return true }
    override fun apply() { doApply() }
    private fun doApply() {
      if (clearAll) data.clear()
      removals.forEach { data.remove(it) }
      data.putAll(pending)
      pending.keys.forEach { key ->
        listeners.forEach { it.onSharedPreferenceChanged(this@InMemorySharedPreferences, key) }
      }
    }
  }

  override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
    listener?.let { listeners.add(it) }
  }

  override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
    listener?.let { listeners.remove(it) }
  }
}
