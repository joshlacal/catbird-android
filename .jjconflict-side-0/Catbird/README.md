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

Generated code (Petrel modules, `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt`) is never hand-edited — regenerate from lexicons / the Rust crate. Regenerate `:mlsffi` only with `mlsffi/regenerate.sh`, which also rewrites its schema-2 receipts and contract-version constant. The tracked complete four-ABI bundle is the unsealed Task 4 R3 candidate from exact `catbird-mls@4078ac996aef9f8d2964000162551045fdbde374`, `catbird-atproto@8ead5353ab42a9b48dd46a1be70515dc87592273`, `labyrinth@c32ea45480c9fad875c57ceb79333df68d969c3d`, `Petrel@08508fb9d54cb46b02c595c0df16305c6ea88a58` and `PetrelCatbird@e11f2ac3d7d8273eea50e0f0c739bff3d7777478`; it is not release-qualified. See `CLAUDE.md` for the full contributor rules, architecture notes, and known issues.
