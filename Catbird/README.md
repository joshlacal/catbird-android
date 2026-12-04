# Catbird Android

Native Android client for [Bluesky](https://bsky.app) with end-to-end encrypted MLS group chat. Part of the Catbird+Petrel workspace; sibling of the iOS client (`Catbird/`), the Rust MLS core (`catbird-mls/`), and the delivery service (`mls-ds/`).

## Modules

| Module | Path | Purpose |
|---|---|---|
| `:app` | `app/` | Compose UI, ViewModels, Hilt DI, MLS platform layer (`MlsSdkManager`), Room app data |
| `:mlsffi` | `mlsffi/` | UniFFI Kotlin bindings + `libcatbird_mls.so` for the Rust `catbird-mls` crate, with build receipts; the Rust core owns the per-account SQLCipher MLS database |
| `:petrel-kotlin` | `../../Petrel/kotlin` (cross-repo include) | Generated AT Protocol SDK (`app.bsky`, `com.atproto`, `chat.bsky`) |
| `:petrel-catbird-kotlin` | `../../PetrelCatbird/kotlin` (cross-repo include) | Generated Catbird lexicons (`blue.catbird.*`, MLS chat types) |

## Build

Use a current Java 21 patch release for Gradle, Android SDK 37.2, and NDK
30.0.16248370. The Gradle daemon requires Java 21 without restricting the JVM
vendor; application bytecode still targets Java 17. `./gradlew --version` shows
the launcher JVM and daemon requirements; use `--info` on a build to confirm
the selected JVM, because daemon criteria take precedence over `JAVA_HOME`.
Gradle and Android library versions are pinned in the wrapper and
`gradle/libs.versions.toml`.

```bash
CMAKE_POLICY_VERSION_MINIMUM=3.5 ./mlsffi/regenerate.sh    # first build in a source checkout
./gradlew :app:assembleDebug                              # build APK
./gradlew :app:testDebugUnitTest :app:lintDebug            # tests and lint
./gradlew :app:installDebug                               # deploy to device/emulator
```

For the Android brand palette in this checkout, use workspace brand tokens at `e81311c6a20833d08eb62e2c7313aa330d736c08`. Pass their directory with `-PcatbirdBrandTokensDir=/absolute/path/to/docs/brand/tokens`.

Unit-test JVMs include Robolectric's required Java module-access flags. On macOS
ARM64 they also use HotSpot's C1 compiler and a fresh JVM per test class: the
Robolectric/MockK test process reproducibly stalled with the optimizing compiler
on Java 21.0.10 and 21.0.13, and C1 alone still stalled when classes shared a JVM.
This affects only local JVM tests, keeps every test assertion enabled, and does
not change the Android application runtime or native-library compiler settings.

Generated code (Petrel modules, `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt`) is never hand-edited — regenerate from lexicons / the Rust crate. Regenerate `:mlsffi` only with `mlsffi/regenerate.sh`, which also rewrites its schema-2 receipts and contract-version constant. The public repository contains the bindings, contract and receipts. Generate the four native libraries locally using the [pinned sibling checkouts](mlsffi/README.md#reproduce-the-petrel-backed-bundle). See `CLAUDE.md` for the full contributor rules, architecture notes, and known issues.

## MLS `0x0010` & Invite-Link Parity

`mlsffi` wraps `catbird-mls` on OpenMLS `0.10.0-rc.1` (`0x0010` `MLS_128_MLKEM768X25519_AES128GCM_SHA256_Ed25519`) and refreshes conversation/roster state on encrypted group invite-link and join-request transitions. Validate packaged JNI artifacts with `verify-android` against `mlsffi/native-packaged-manifest.json` (`Catbird/AGENTS.md`).

### Enable encrypted chat and backup

Open **Spaces & Labyrinth Backup** and turn on **Encrypted Spaces Chat**. The app checks the signed-in account's OAuth grants and its personal data server's Spaces support, then registers the device and publishes its direct-request keys and MLS KeyPackages. A device awaiting approval shows a prompt to approve it from an existing device. Retry the eligibility check after approval. Standard Bluesky direct messages remain available on accounts without Spaces support.

Select **Enable Labyrinth Backup** to create or open the account's encrypted history archive. An existing backup on a new device requires recovery with a code, passkey or another device. The settings screen reports an epoch after the archive has been established. The current Android app exposes encrypted chat and backup settings. Its native library also supports Circles encryption, while Circle feed and composer screens are a separate Android feature.

The Android protocol and foreground chat tests exercise an independent native messaging peer on an emulator. Build and run instructions are in the [fixture guide](mlsffi/test-fixture/README.md).

The app reserves a single-use credential for background message retrieval while the account is active. A notification can use that credential once to fetch and verify a missing entry. If the credential has expired or was already used, the notification shows a generic preview until the app can sync again.
