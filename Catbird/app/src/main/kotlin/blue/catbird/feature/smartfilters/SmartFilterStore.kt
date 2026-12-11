package blue.catbird.feature.smartfilters

import android.annotation.SuppressLint
import android.content.Context
import blue.catbird.data.auth.AccountManager
import blue.catbird.domain.feed.SmartFilterRule
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SmartFilterStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val accounts: AccountManager,
    ) {
        private val prefs by lazy { context.getSharedPreferences("home_smart_filters", Context.MODE_PRIVATE) }
        private val json = Json { ignoreUnknownKeys = true }
        private val revision = MutableStateFlow(0L)
        private val lock = Mutex()

        private fun read(did: String): List<SmartFilterRule> =
            prefs.getString(did, null)?.let { json.decodeFromString<List<SmartFilterRule>>(it) }.orEmpty()

        fun observe(did: String): Flow<List<SmartFilterRule>> = revision.map { read(did) }.distinctUntilChanged().flowOn(Dispatchers.IO)

        @SuppressLint("UseKtx")
        suspend fun update(
            did: String,
            transform: (List<SmartFilterRule>) -> List<SmartFilterRule>,
        ) {
            withContext(Dispatchers.IO) {
                lock.withLock {
                    check(did.isNotBlank() && did == accounts.currentDid.value) { "Account changed" }
                    val next = transform(read(did))
                    check(prefs.edit().putString(did, json.encodeToString(next)).commit()) { "Could not save filters" }
                    revision.update { it + 1 }
                }
            }
        }
    }
