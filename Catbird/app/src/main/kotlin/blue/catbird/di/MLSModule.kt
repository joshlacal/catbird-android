package blue.catbird.di

/**
 * MLS Dependency Injection Module — Phase 3
 *
 * This module will provide all MLS-related dependencies once the new
 * MLS layer is implemented (Tasks 6–11). Providers to add:
 *
 * - MLSClient (wraps catbird-mls UniFFI bindings)
 * - MLSPlatformLayer (Android-specific crypto/storage bridge)
 * - MLSDeviceManager
 * - MLSKeyPackageManager
 * - MLSMessageProcessor
 * - MLSSyncEngine
 * - MLSEventStream
 * - MLSRecoveryManager
 * - MLSAPIClient (network layer for mls-ds)
 *
 * TODO: Phase 3 — implement and wire up MLS providers
 */
object MLSClientConfiguration
