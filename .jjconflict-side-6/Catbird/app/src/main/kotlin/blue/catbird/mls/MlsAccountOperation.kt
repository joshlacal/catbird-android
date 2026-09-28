package blue.catbird.mls

import kotlinx.coroutines.withContext

/** A host operation keeps the creating runtime and its account through every suspension. */
internal class MlsAccountOperation(
    private val fence: MlsCallbackAccountFence,
    val client: CatbirdClientBridge,
    val orchestrator: OrchestratorBridge,
    val context: MlsContext,
) {
    val owner: String get() = fence.owner
    fun check() = fence.check()
    suspend fun <T> run(action: suspend MlsAccountOperation.() -> T): T =
        withContext(MlsCallbackAccountContext.coroutineContext(fence)) {
            check()
            val result = action()
            check()
            result
        }
}
