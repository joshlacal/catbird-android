package blue.catbird.di

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * MLS Dependency Injection Module.
 *
 * All MLS layer components use @Singleton @Inject constructor and are
 * auto-discovered by Hilt. This module serves as the central registry
 * documentation for the MLS dependency graph:
 *
 * - MLSClient (wraps catbird-mls UniFFI bindings, manages MlsContext lifecycle)
 * - MLSPlatformLayer (Room DAO bridge for OrchestratorStorageCallback/ApiCallback/CredentialCallback)
 * - MLSDeviceManager (spec §3.1: device registration)
 * - MLSKeyPackageManager (spec §3.2: key package lifecycle)
 * - MLSMessageProcessor (spec §5: send/receive, own-commit tracking)
 * - MLSSyncEngine (spec §6: sync loop, circuit breaker)
 * - MLSEventStream (spec §7: WebSocket real-time events)
 * - MLSRecoveryManager (spec §8: recovery state machine)
 */
@Module
@InstallIn(SingletonComponent::class)
object MLSModule
