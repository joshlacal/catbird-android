package blue.catbird.mls

import io.mockk.mockk

internal fun testMlsAccountOperation(owner: String, client: CatbirdClientBridge = mockk(relaxed = true),
    orchestrator: OrchestratorBridge = mockk(relaxed = true), context: MlsContext = mockk(relaxed = true),
    requireCurrent: () -> Unit = {}): MlsAccountOperation =
    MlsAccountOperation(MlsCallbackAccountFence(owner, requireCurrent), client, orchestrator, context)
