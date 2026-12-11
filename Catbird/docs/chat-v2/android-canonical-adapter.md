# Android canonical chat adapter

> **Historical design.** This document records the migration to the shared messaging core. For the current Android modules, native bundle and account setup, use the [Android guide](../../README.md).

This lane adds `CanonicalChatClient`, the Android routing boundary for the
`blue.catbird.chat.*` corpus. It adds device binding headers, enforces the
generated endpoint method profile, refuses legacy `blue.catbird.mlsChat.*`
NSIDs, refuses the direct-delivery socket through the nest transport, and folds
capability-changing responses into `CleanChatGate` before surfacing the typed
error to UI/recovery.

The adapter accepts serialized canonical JSON rather than constructing generated
lexicon values itself. That is intentional: the generated v2 payloads are not
shape-compatible with the current `OrchestratorApiCallback` methods. For
example, v2 `sendMessage` requires `signedRequest`, while the current callback
provides `(convoId, ciphertext, epoch, msgId)`. Treating those values as a
rename would send an invalid request and could lose MLS recovery state.

## Required upstream propagation

When the Rust contract is ready, land the following in order:

1. Update `catbird-mls` `OrchestratorApiCallback`/orchestrator API methods to
   produce and consume the canonical signed request and response envelopes,
   including inventory sessions, event cursors, reset/recovery records, and
   direct-delivery subscription tickets. Keep all local MLS state transitions in
   Rust; Android must not synthesize or migrate group state in this adapter.
2. Run `catbird-mls/build-android.sh --android-module-dir
   android/Catbird/mlsffi` (or `mlsffi/regenerate.sh`) from that exact Rust
   revision. Do not hand-edit `catbird_mls.kt` or native libraries.
3. Replace the `MLSPlatformLayer` legacy callback implementations with a
   canonical serializer/client that calls `CanonicalChatClient.call`. Preserve
   the existing `OrchestratorBridgeException.ServerException` status/body
   mapping so 409/429/423 and recovery failures retain their retry semantics.
4. Add durable Room fields for the v2 inventory session, snapshot event cursor,
   page cursor, and expiry before replacing conversation sync. A v1 cursor or
   `lastSyncedSeq` must never be sent as a v2 cursor.
5. Move `MLSEventStream` to the canonical ticket request followed by the
   delivery-service URL returned by that ticket. The delivery origin must come
   from the response/refusal, never a hardcoded host.
6. Wire enrollment/rebind to the Rust signing API and the generated
   `BlueCatbirdChatEnrollDevice*` / `BlueCatbirdChatRebindDeviceAuthentication*`
   values. The existing v1 challenge signature is not a substitute for the
   canonical transcript.

## Legacy paths still present

The following files remain v1 call sites until the upstream propagation above is
complete; no generated files were edited in this lane:

- `mls/MLSPlatformLayer.kt`: conversation, message, commit, key-package,
  metadata, welcome, and recovery callbacks.
- `mls/MLSEventStream.kt`: subscription ticket/socket.
- `mls/MLSDeviceAuthBinding.kt`: device list and device-auth binding.
- `mls/MLSGroupMetadataResolver.kt`, `MLSImageCache.kt`, `MLSImageSender.kt`:
  blob and metadata operations.
- `mls/AndroidAuthorizedDeviceRecords.kt` and `workers/MLSPushTokenSyncWorker.kt`:
  device-record and registration operations.
- `feature/chat/GroupDetailViewModel.kt`: group metadata and admin actions.

The exact inventory can be refreshed with:

```bash
rg -n 'blue\\.catbird\\.mlsChat' app/src/main/kotlin --glob '*.kt'
```

