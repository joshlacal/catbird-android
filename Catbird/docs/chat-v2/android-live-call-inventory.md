# Android clean-chat live-call inventory

This inventory is anchored to the Android working copy at `13fb63adb23`
(`feat(android): add canonical chat transport seam`). It covers the
`blue.catbird.mlsChat` references in Kotlin sources and separates executable
calls from compatibility/documentation text.

## Counts

| Class | At base | After this lane | Notes |
| --- | ---: | ---: | --- |
| Executable legacy calls | 37 | 33 | Remaining v1 calls in the Rust callback, device-auth, event-stream, UI admin, and push-registration paths |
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

The 33 remaining executable calls require the upcoming `catbird-mls`
OrchestratorApiCallback/UniFFI propagation: conversation and message sync,
signed transitions and recovery, key-package/device operations, realtime
inventory/ticket/socket setup, push registration, and admin metadata writes.
No Kotlin generated binding or Rust FFI artifact was edited here. The
canonical uploader boundary is intentionally typed so the generated binding
can replace `UnavailableCanonicalBlobUploader` without reopening a legacy
fallback.
