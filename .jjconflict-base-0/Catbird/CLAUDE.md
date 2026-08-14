# CLAUDE.md — Android (Catbird)

Guidance for Claude Code when working in the Android client. This is the Kotlin + Jetpack Compose Bluesky/MLS app with a Rust/UniFFI JNI bridge to `catbird-mls`.

## Build Root (READ FIRST)

**The Gradle project lives at `android/Catbird/`, NOT `android/`.** The wrapper (`gradlew`), `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, and `gradle/libs.versions.toml` are all under `android/Catbird/`. Always `cd android/Catbird` before any Gradle command.

```bash
cd android/Catbird && ./gradlew :app:assembleDebug
```

`android/compose-samples/` is an unrelated AOSP reference checkout — it is NOT the app. Ignore it.

## Overview

- Package / applicationId: `blue.catbird` (debug build appends `.debug` → `blue.catbird.debug`).
- Launcher activity: `blue.catbird/.MainActivity`.
- Modules: `:app` (Compose app), `:mlsffi` (Rust/UniFFI MLS bridge), `:petrel-kotlin` (ATProto SDK, sourced cross-repo from `../../Petrel/kotlin`), `:petrel-catbird-kotlin` (Catbird lexicon overlay, from `../../PetrelCatbird/kotlin`).
- Toolchain: AGP 9.2.0, Kotlin 2.2.10, KSP 2.3.2, JVM/Java 17, Compose BOM 2026.03.00.
- SDK levels: `compileSdk = 36`, `minSdk = 26`, `targetSdk = 35` (defined in `gradle/libs.versions.toml`).
- DI: Hilt. DB: Room + SQLCipher (encrypted MLS storage). Background: WorkManager. HTTP: Ktor (used by petrel-kotlin). Logging: Timber. Push: Firebase Cloud Messaging (configured manually, no Google Services plugin). UI: Material 3 incl. `material3-adaptive*` (adaptive/navigation-suite) and Lucide icons.

## Build, Test & Deploy

All commands run from `android/Catbird/`:

```bash
# Build a debuggable APK
./gradlew :app:assembleDebug

# Build + install on the connected device/emulator
./gradlew :app:installDebug

# Shrinked release (uses debug keystore until release signing is configured)
./gradlew :app:assembleRelease

# JVM unit tests / instrumentation
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedAndroidTest

# Lint
./gradlew :app:lint

# Clean
./gradlew clean
```

Tests: JUnit4 + MockK + Robolectric (JVM, `app/src/test`); Espresso + Compose UI Test + UiAutomator (instrumentation, `app/src/androidTest`).

Deploy + inspect manually:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n blue.catbird.debug/blue.catbird.MainActivity
adb shell am force-stop blue.catbird.debug

# Logcat (debug build is blue.catbird.debug). Filter to app + crash:
adb logcat -v threadtime -b main -b crash AndroidRuntime:E blue.catbird.debug:V '*:S'
# Or use the resilient helper (survives wireless adb drops, tees to ~/catbird-logs/):
./scripts/catbird-logs.sh            # app + crash
./scripts/catbird-logs.sh --filter MLSRust
```

`local.properties` must point at the Android SDK (and NDK, required for `:mlsffi`). Do not commit it, keystores, or secrets.

### Brand-token codegen (preBuild)

`:app`'s `preBuild` runs Pkl codegen over `../../docs/brand/tokens/*.pkl` (via the `pkl` and `pkl-codegen-kotlin` CLIs) to emit `blue.catbird.brand.*` Kotlin + a `tokens.json` asset. If a build fails in `generateBrandKotlin` / `generateBrandJson` / `postProcessBrandTokens`, ensure `pkl`, `pkl-codegen-kotlin`, and `python3` are on PATH (the build also probes `~/.local/bin`, `/opt/homebrew/bin`, `/usr/local/bin`).

## Module Structure

| Module | Path | Role |
|--------|------|------|
| `:app` | `app/` | Compose UI, ViewModels, Hilt DI, MLS platform layer, Room/SQLCipher, services |
| `:mlsffi` | `mlsffi/` | Android library wrapping the Rust `catbird-mls` crate: UniFFI Kotlin bindings + `libcatbird_mls.so` JNI libs |
| `:petrel-kotlin` | `../../Petrel/kotlin` | ATProto SDK (cross-repo include, `settings.gradle.kts:45`) — edit in the Petrel repo, not here |
| `:petrel-catbird-kotlin` | `../../PetrelCatbird/kotlin` | Catbird lexicon overlay incl. `blue.catbird.chat.*` (cross-repo include, `settings.gradle.kts:47`) — edit in the PetrelCatbird repo, not here |

`:app` source is under `app/src/main/kotlin/blue/catbird/`, organized by feature (`feature/{auth,home,chat,composer,search,profile,thread,notifications}`) plus `data`, `domain`, `mls`, `services`, `network`, `navigation`, `theme`, `di`, `util`. ABI note: `:app` restricts to `arm64-v8a` (small APK for Apple-Silicon emulators / arm devices); `:mlsffi` ships all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`). For a multi-ABI release, widen the `app` `abiFilters`.

## Rust JNI Bridge (`:mlsffi`)

`mlsffi/` is **generated** — the Rust/UniFFI source of truth is the workspace crate `catbird-mls/`. Do **not** hand-edit `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt` or the `.so` files.

```
catbird-mls/ (Rust, OpenMLS)
  → build-android.sh  (cross-compiles per-ABI .so via NDK, runs UniFFI)
  → mlsffi/src/main/jniLibs/<abi>/libcatbird_mls.so   (native)
  → mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt  (UniFFI Kotlin, pkg blue.catbird.mls)
```

Regenerate after any Rust FFI change:

```bash
# From the mlsffi module — wraps catbird-mls/build-android.sh
cd android/Catbird/mlsffi && ./regenerate.sh
# Equivalent direct invocation:
cd catbird-mls && ./build-android.sh --android-module-dir ../android/Catbird/mlsffi

# Validate
cd android/Catbird && ./gradlew :mlsffi:assembleDebug
```

`regenerate.sh` rebuilds the per-ABI libs, regenerates the UniFFI Kotlin, applies the Kotlin exception-field compatibility patch, and syncs both back into the module. UniFFI runtime uses JNA (`net.java.dev.jna:jna:5.14.0@aar`). If `catbird-mls` (or its `audiopus_sys` transitive dep) fails under CMake 4.x, export `CMAKE_POLICY_VERSION_MINIMUM=3.5` before building (see workspace CLAUDE.md, backlog N2).

## Architecture (Compose + MLS wiring)

- UI: Jetpack Compose + Material 3 (adaptive layout/navigation-suite for foldable/tablet); ViewModels (Hilt-injected) feed state to mostly-stateless composables; Navigation Compose for routing.
- MLS platform layer (`app/.../mls/`): `MLSPlatformLayer` implements the three orchestrator callbacks from the UniFFI crate — `OrchestratorStorageCallback`, `OrchestratorApiCallback`, `OrchestratorCredentialCallback`. The API callback is wired to the petrel-kotlin `ATProtoClient` (XRPC to the nest gateway / mls-ds under the `blue.catbird.mlsChat` namespace). Supporting classes: `MLSClient`, `MLSInitializer`, `MLSSyncEngine`, `MLSEventStream`, `MLSMessageProcessor`, `MLSKeyPackageManager`, `MLSCredentialStore`, `MLSRecoveryManager`, `MLSDeviceManager`.
- Auth (`data/auth/`): login routes through the **nest gateway OAuth flow** — `AuthRepository.login(identifier, password)` calls `beginGatewayLogin(identifier)` to produce an OAuth URL (handled via Chrome Custom Tabs), then completes through `gatewayHandleCallback` / `handleOAuthCallback`. `identifier` accepts handle, email, or DID. Sessions are persisted via `AndroidGatewaySessionStore` + `SessionManager` keyed by DID. The MLS stack (`docs/MLS_CLIENT_PROTOCOL.md`) is the cross-client source of truth.

## Known Issues / Current State

- **A fresh jj workspace cannot build `:app` until `:mlsffi` is populated.** Both UniFFI outputs — `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt` and `mlsffi/src/main/jniLibs/` — are gitignored, so a new workspace has neither and the build fails on missing symbols. Run `mlsffi/regenerate.sh`, or copy `mlsffi/src/main/{kotlin,jniLibs}` from a checkout that has them. This is workspace setup, not a broken checkout.
- **Resolved 2026-08-14: the `blue.catbird.chat.*` Kotlin codegen outage.** For part of that day `:app` did not build at all, because the Kotlin generator emitted no declaration for `union`, `bytes`, or plain-`string` defs. Fixed in the Petrel generator; verified green (`:app:assembleDebug`, 540 unit tests). Kept as a pointer because the controls and measurement traps generalize to any future generated corpus: `docs/chat-v2/kotlin-codegen-compile-gate.md`.
- **MLS init IS wired into auth** (verified 2026-07-11): `AuthRepository.initializeMLSCore()` calls `mlsSessionLifecycle.initializeForAuthenticatedUser(userDid)` and runs on all four auth paths (restore, OAuth, gateway login, callback), plus `scheduleAuthenticatedMLSWork()`. Ignore any older note claiming it is stubbed.
- **PostCard interactions (like/repost/reply) are not implemented** — `ui/components/PostCard.kt` renders counts only (`onPostClick`/`onAuthorClick` are the only callbacks). See `docs/superpowers/plans/2026-07-11-android-ios-parity-implementation.md` (workspace root docs/) for the parity work plan.
- **Composer UI is text-only** even though `services/posting/PostingService.kt` supports replies, quotes, images, facets, and threads; the composer route takes no arguments. Same parity plan covers this.
- **MLSDatabase singleton isolation:** The `MLSDatabase.create` singleton `INSTANCE` does not isolate database instances by `userDID`. If a user switches accounts without triggering a complete restart or calling `clearInstance()`, the prior user's database instance may be reused, leading to session/identity leaking. (Use `DatabaseProvider` to lazily resolve the proper database instance instead.)
- Release signing is stubbed (`:app` reuses `~/.android/debug.keystore`). Configure a real keystore before shipping.
- Firebase/FCM is optional and injected via `~/.gradle/gradle.properties` or env (`CATBIRD_FIREBASE_*` BuildConfig fields); absent config is tolerated.
- `:petrel-kotlin` is a cross-repo include — regenerate it in the Petrel repo (`cd Petrel && python run.py ... --language both`); never hand-edit generated ATProto types.

## Coding Style

- Kotlin 2.x, **4-space indent**, `kotlin.code.style=official` (see `.editorconfig`). Prefer `val` and immutable data classes; explicit return types on public APIs.
- Organize UI by feature; keep entry composables stateless, drive state through Hilt-injected ViewModels.
- Resource names lowercase-with-underscores (`ic_`, `img_`, `bg_`); layout IDs camelCase. Dependency versions live in `gradle/libs.versions.toml`.
- Use Timber for logging; reserve `android.util.Log` for early bring-up only.
- Commits: Conventional Commits (`feat:`, `fix:`, `chore:`, `docs:`), imperative present tense.
