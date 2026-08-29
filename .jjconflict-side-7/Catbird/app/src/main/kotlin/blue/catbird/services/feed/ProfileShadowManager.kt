package blue.catbird.services.feed

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class ProfileShadow(
    val followingUri: ShadowUri? = null,
    val muted: Boolean? = null,
    val blockingUri: ShadowUri? = null
)

@Singleton
class ProfileShadowManager @Inject constructor() {

    private val shadows = ConcurrentHashMap<String, ProfileShadow>()
    private val revCounter = AtomicLong(0)
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _filteredAuthorDids = MutableStateFlow<Set<String>>(emptySet())
    val filteredAuthorDids: StateFlow<Set<String>> = _filteredAuthorDids.asStateFlow()

    fun shadow(did: String): ProfileShadow? = shadows[did]

    fun update(did: String, transform: (ProfileShadow) -> ProfileShadow) {
        shadows.compute(did) { _, existing ->
            transform(existing ?: ProfileShadow())
        }
        recomputeFilteredDids()
        _revision.value = revCounter.incrementAndGet()
    }

    private fun recomputeFilteredDids() {
        val filtered = shadows.entries.filter { (_, s) ->
            s.muted == true || s.blockingUri is ShadowUri.Pending || s.blockingUri is ShadowUri.Set
        }.map { it.key }.toSet()
        _filteredAuthorDids.value = filtered
    }

    fun clearAll() {
        shadows.clear()
        _filteredAuthorDids.value = emptySet()
        _revision.value = revCounter.incrementAndGet()
    }
}
