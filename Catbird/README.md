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
./gradlew :app:assembleDebug                              # build APK
./gradlew :app:testDebugUnitTest :app:lintDebug            # tests and lint
./gradlew :app:installDebug                               # deploy to device/emulator
```

Sibling workspaces can supply brand tokens with
`-PcatbirdBrandTokensDir=/absolute/path/to/workspace/docs/brand/tokens`.

Unit-test JVMs include Robolectric's required Java module-access flags. On macOS
ARM64 they also use HotSpot's C1 compiler and a fresh JVM per test class: the
Robolectric/MockK test process reproducibly stalled with the optimizing compiler
on Java 21.0.10 and 21.0.13, and C1 alone still stalled when classes shared a JVM.
This affects only local JVM tests, keeps every test assertion enabled, and does
not change the Android application runtime or native-library compiler settings.

Generated code (Petrel modules, `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt`) is never hand-edited — regenerate from lexicons / the Rust crate. Regenerate `:mlsffi` only with `mlsffi/regenerate.sh`, which also rewrites its schema-2 receipts and contract-version constant. The tracked complete four-ABI bundle is the unsealed Task 4 R4 candidate from exact `catbird-mls@085e8a7435c2b1c61189040e626b680f7572559f` (R4 signed Space denial), `catbird-atproto@49c6fdb00671ffe96e58e3b5ebec7d5e6532f51f`, `labyrinth@f771b9c26558ce6a39ed87c657dc8bd6e331d94a`, `Petrel@f381cb844d33d76ad7ca948698480d381712304b` and `PetrelCatbird@e782e46ca8489c881517186fe0bf1a9c35c99634`; it is not release-qualified. See `CLAUDE.md` for the full contributor rules, architecture notes, and known issues.

## MLS `0x0010` & Invite-Link Parity

`mlsffi` wraps `catbird-mls` on OpenMLS `0.10.0-rc.1` (`0x0010` `MLS_128_MLKEM768X25519_AES128GCM_SHA256_Ed25519`) and refreshes conversation/roster state on encrypted group invite-link and join-request transitions. Validate packaged JNI artifacts with `verify-android` against `mlsffi/native-packaged-manifest.json` (`Catbird/AGENTS.md`).
