# Android clean-chat live-call inventory

This inventory is anchored to the Android working copy at `13fb63adb23`
(`feat(android): add canonical chat transport seam`) and the propagated
`catbird-mls` source revision `c7edab04`. It covers the
`blue.catbird.mlsChat` references in Kotlin sources and separates executable
calls from compatibility/documentation text.

## Counts

| Class | At base | After this lane | Notes |
| --- | ---: | ---: | --- |
| Executable legacy calls | 37 | 33 | Remaining direct transport calls are callback implementation details, plus typed device-auth, event-stream, UI admin, and push-registration blockers |
| Compatibility/docs/constants | 5 | 5 | Device record collection plus explanatory compatibility text |
| Total legacy references | 42 | 38 | Four blob-path references migrated |
| Canonical blob paths migrated | 0 | 4 | Image read, metadata read, avatar read, and image upload boundary |

## Migrated paths

- `MLSImageCache` reads encrypted ciphertext through the generated
  `blue.catbird.chat.getBlob` API via `CanonicalBlobReader`.
- `MLSGroupMetadataResolver` uses the same canonical blob reader for metadata
  and avatar locators, retaining the existing MLS decryption and best-effort
  UI fallback behavior.
- `MLSImageSender` no longer calls `blue.catbird.mlsChat.uploadBlob`. It hands
  an opaque upload request to `CanonicalBlobUploader`; the current
  implementation fails closed because Rust has not yet supplied the canonical
  signed-request material.

## Deferred classes

The propagated generated `OrchestratorApiCallback` now exposes the complete
26-method clean-chat API, and `MLSPlatformLayer` supplies that callback while
preserving signed device/auth context, retry/rejoin behavior, typed errors,
and UX state. The 33 remaining source references are therefore classified as
callback transport implementation calls or compatibility paths rather than
Kotlin callers that can safely be guessed into a different API. Generic
encrypted-blob upload, signed device-auth challenge signing, and WebSocket
transport remain typed fail-closed blockers because c7ed exposes no matching
public FFI operation. `UnavailableCanonicalBlobUploader` stays at that
boundary until a dedicated adapter is propagated; there is no legacy fallback.
