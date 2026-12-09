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
- DI: Hilt. DB: Room for app data and caches; MLS state is not in Room (the Rust core owns its SQLCipher database, see below). Background: WorkManager. HTTP: Ktor (used by petrel-kotlin). Logging: Timber. Push: Firebase Cloud Messaging (configured manually, no Google Services plugin). UI: Material 3 incl. `material3-adaptive*` (adaptive/navigation-suite) and Lucide icons.

## Build, Test & Deploy

All commands run from `android/Catbird/`:

```bash
# Build a debuggable APK
./gradlew :app:assembleDebug

# Build + install on the connected device/emulator
./gradlew :app:installDebug

# Shrinked release (fails closed unless release signing credentials are configured)
./gradlew :app:assembleRelease

# Versioned release build (defaults to versionCode=1, versionName="1.0.0")
./gradlew :app:bundleRelease :app:assembleRelease \
  -PcatbirdVersionCode=10200 -PcatbirdVersionName=1.2.0 -PcatbirdRequireReleaseSigning=true

# Local-only shrinked release signed with ~/.android/debug.keystore (DO NOT SHIP)
./gradlew :app:assembleRelease -PcatbirdAllowDebugReleaseSigning=true

# Pure-JVM unit tests (skips cargo/pkl; runs all pure-JVM test classes)
./gradlew :app:testDebugUnitTest

# Host-JVM native JNA + MLS artifact coherence tests (builds/uses host libcatbird_mls)
./gradlew :app:testDebugNativeUnitTest -PcatbirdEnableNativeTests=true

# Instrumentation tests
./gradlew :app:connectedAndroidTest

# Verify pinned sibling repositories against Catbird/sibling-repos.lock.json
./gradlew :verifySiblingPins

# Kotlin formatting, Detekt static analysis, and strict Android Lint
./gradlew :app:ktlintFormat :baselineprofile:ktlintFormat
./gradlew :app:ktlintCheck :baselineprofile:ktlintCheck :app:detekt :baselineprofile:detekt
./gradlew :app:lintDebug :mlsffi:lintDebug

# Install repository pre-commit hooks (Git-only checkouts)
./scripts/install-git-hooks.sh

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

`local.properties` must point at the Android SDK (and NDK, required for `:mlsffi`). Do not commit `local.properties`, `keystore.properties`, `google-services.json`, keystores (`*.keystore`, `*.jks`, `*.p12`), or secrets — enforced by root `.gitignore`, `.githooks/pre-commit` (`./scripts/install-git-hooks.sh`), and `.github/workflows/secret-hygiene.yml` (`./scripts/check-secret-hygiene.sh --tracked`).

### Brand-token codegen (opt-in)

Generated `blue.catbird.brand.*` Kotlin sources (`app/src/generated/brand/kotlin/`) and `app/src/main/assets/brand/tokens.json` are committed so normal builds and CI do not require `pkl` or `pkl-codegen-kotlin`. After modifying `docs/brand/tokens/*.pkl`, regenerate with:

```bash
./gradlew :app:postProcessBrandTokens -PcatbirdRegenerateBrandTokens=true
```

Ensure `pkl`, `pkl-codegen-kotlin`, and `python3` are on PATH (the build also probes `~/.local/bin`, `/opt/homebrew/bin`, `/usr/local/bin`). Override the tokens path with `-PcatbirdBrandTokensDir=<path>`.

## Module Structure

| Module | Path | Role |
|--------|------|------|
| `:app` | `app/` | Compose UI, ViewModels, Hilt DI, MLS platform layer, Room/SQLCipher, services |
| `:mlsffi` | `mlsffi/` | Android library wrapping the Rust `catbird-mls` crate: UniFFI Kotlin bindings + `libcatbird_mls.so` JNI libs |
| `:petrel-kotlin` | `../../Petrel/kotlin` | ATProto SDK (cross-repo include, `settings.gradle.kts:45`) — edit in the Petrel repo, not here |
| `:petrel-catbird-kotlin` | `../../PetrelCatbird/kotlin` | Catbird lexicon overlay incl. `blue.catbird.chat.*` (cross-repo include, `settings.gradle.kts:47`) — edit in the PetrelCatbird repo, not here |

`:app` source is under `app/src/main/kotlin/blue/catbird/`, organized by feature (`feature/{auth,home,chat,composer,search,profile,thread,notifications}`) plus `data`, `domain`, `mls`, `services`, `network`, `navigation`, `theme`, `di`, `util`. ABI note: `:app` restricts to `arm64-v8a` (small APK for Apple-Silicon emulators / arm devices); `:mlsffi` ships all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`). For a multi-ABI release, widen the `app` `abiFilters`.

## Rust JNI Bridge (`:mlsffi`)

`mlsffi/` is **generated** — the Rust/UniFFI source of truth is the workspace crate `catbird-mls/`. Do **not** hand-edit `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt`, the `.so` files, or `mlsffi/src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt`. On this branch the whole bundle is tracked (force-added despite `mlsffi/.gitignore`): the four `libcatbird_mls.so`, `catbird_mls.kt`, the contract-version constant, and the receipts `native-build-manifest.json` and `native-packaged-manifest.json`.

```
catbird-mls/ (Rust, OpenMLS)
  → build-android.sh  (all four ABIs via NDK, features `labyrinth`, UniFFI, native-build-manifest.json)
  → mlsffi/src/main/jniLibs/<abi>/libcatbird_mls.so   (debug-stripped native libs)
  → mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt  (UniFFI Kotlin, pkg blue.catbird.mls, patched)
  → native-packaged-manifest.json + CatbirdMlsContractVersion.kt (source revision, bindings SHA-256, per-ABI hashes)
```

Regenerate after any Rust FFI change, from a checked-in (committed or checkpointed) `catbird-mls`:

```bash
cd android/Catbird/mlsffi && CMAKE_POLICY_VERSION_MINIMUM=3.5 ./regenerate.sh   # CATBIRD_MLS_DIR selects another checkout

# Verify the tracked bundle against its receipt without rebuilding
cd android/Catbird/mlsffi && python3 ../../../catbird-mls/scripts/native-artifact-manifest.py verify-android \
  --manifest native-packaged-manifest.json --root . --require-complete

# Validate
cd android/Catbird && ./gradlew :mlsffi:assembleDebug
```

`regenerate.sh` runs `catbird-mls/build-android.sh` for all four ABIs, verifies the build receipt, strips debug info, applies the Kotlin exception-field patch (`patch_clean_chat_bindings.py`), records the packaged receipt, and emits the contract-version constant. It rejects `--abi` and `--no-sync-android-module`; for a diagnostic single-ABI build call `catbird-mls/build-android.sh --abi arm64-v8a --no-sync-android-module` directly (that output cannot be packaged). Details: [mlsffi/README.md](mlsffi/README.md). UniFFI runtime uses JNA (`net.java.dev.jna:jna:5.14.0@aar`). If `catbird-mls` (or its `audiopus_sys` transitive dep) fails under CMake 4.x, export `CMAKE_POLICY_VERSION_MINIMUM=3.5` before building (see workspace CLAUDE.md, backlog N2).

**Status (2026-11-08):** the tracked four-ABI bundle is the unsealed Task 4 R4 candidate built from exact `catbird-mls@085e8a7435c2b1c61189040e626b680f7572559f` (R4 signed Space denial), `catbird-atproto@49c6fdb00671ffe96e58e3b5ebec7d5e6532f51f` and `labyrinth@f771b9c26558ce6a39ed87c657dc8bd6e331d94a`. Its schema-2 build receipt has build ID `0ae8aef9-94e2-46d7-9bb6-aa728b4a8168` and input identity `a45d3818361a64a53f4899e61c39fe039b829c91db7dfa28e199f08f73a47a65`; the build receipt verified before stripping and the complete packaged receipt verifies after stripping. This candidate is neither sealed nor release-qualified. The libraries are built without the `sim` feature, so `buggify!` is `false` and planted bugs never activate in the app.

## Architecture (Compose + MLS wiring)

- UI: Jetpack Compose + Material 3 (adaptive layout/navigation-suite for foldable/tablet); ViewModels (Hilt-injected) feed state to mostly-stateless composables; Navigation Compose for routing.
- MLS platform layer (`app/.../mls/`): `MlsSdkManager` owns the single UniFFI `CatbirdMlsClient` per account: Spaces gate (`I15`), `ctl #2` default-off (no network calls or SQLite files until the user opts in), push-gateway registration, and Labyrinth backup/restore. `MLSInitializer` drives `I9` (`prepareForBackground()` / `resumeFromBackground()`); `MLSMessageProcessor` delegates sends and reactions to `MlsSdkManager`. Platform callbacks: `AndroidPlatformTransport` (`PlatformTransport` + `PushFetchTransport`) and `AndroidKeyStoreBridge` (`PlatformKeyStore` + `PushKeystore`).
- MLS storage: the Rust core owns one SQLCipher database per account, `filesDir/catbird-mls/<accountDidHash>.db`. The app and the FCM wake path (`CatbirdFirebaseMessagingService`, which runs Rust `processPushNotification` under a 2 s timeout) share that file. `MlsSdkManager.wipePreCutoverAndroidArtifacts` deletes pre-cutover Room MLS databases and `filesDir/mls-state`.
- Spaces scopes: `MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES` holds the explicit Labyrinth Space scopes (`space:blue.catbird.labyrinth.mailbox?action=create&…&manage=delete` and `space:blue.catbird.labyrinth.conversation?action=create&…&collection=blue.catbird.labyrinth.mek`; exact strings in that list), plus create-only `blue.catbird.chat.device` and `blue.catbird.chat.deviceRevocation` grants. A session granted only the retired Space forms, or missing either create-only device grant, gets `SpacesUnavailableReason.MissingOAuthScopes` and must re-authorize; the app never widens those grants. Bluesky DMs stay available. The same strings are pinned in `catbird_mls::REQUIRED_LABYRINTH_OAUTH_SCOPES`, nest, CatbirdMLSCore and catmos.
- Recovery attention: recovery-code setup and either revocation API retain replacement recovery material per account in `AndroidKeyStoreBridge` before returning it to UI. Native `recoveryNeedsAttention` is authoritative even when the one-shot replacement receipt was lost: both recovery surfaces require generating a fresh code, durably storing it, and explicit user confirmation before native acknowledgement. Crashes before persistence leave attention set so generation can be retried; acknowledgement clears native state first and removes the wrapped receipt only after native success.
- Push: `MlsSdkManager` registers the FCM token with Nest's D2 gateway (`blue.catbird.push.registerKey`, `appId` `blue.catbird.android`, `platform` `fcm`) through the Nest session, or after a direct-PDS login with a PDS `getServiceAuth` token (`lxm=blue.catbird.push.registerKey`). It then registers the returned `pushKey` with the home DS (`blue.catbird.chat.registerPushGateway`). Wakes arrive as data-only FCM messages whose `data.catbird` JSON carries `wakeKind` (`applicationMessage`, `controlTransition`, `directRequest` or `welcome`) and the entry coordinates; Nest supplies no display text.
- Auth (`data/auth/`): login routes through the **nest gateway OAuth flow** — `AuthRepository.login(identifier, password)` calls `beginGatewayLogin(identifier)` to produce an OAuth URL (handled via Chrome Custom Tabs), then completes through `gatewayHandleCallback` / `handleOAuthCallback`. `identifier` accepts handle, email, or DID. Sessions are persisted via `AndroidGatewaySessionStore` + `SessionManager` keyed by DID. The cross-client protocol is specified in [the clean-slate consolidation design](../../../docs/superpowers/specs/2026-10-31-mls-clean-slate-consolidation-design.md).

## Known Issues / Current State

- **The `:mlsffi` bundle is tracked on this branch.** A fresh jj workspace builds `:app` without regenerating. If the bundle is missing or fails `verify-android`, run `mlsffi/regenerate.sh` rather than copying files from another checkout: the receipts and the contract-version constant must match the libraries.
- **Resolved 2026-08-14: the `blue.catbird.chat.*` Kotlin codegen outage.** For part of that day `:app` did not build at all, because the Kotlin generator emitted no declaration for `union`, `bytes`, or plain-`string` defs. Fixed in the Petrel generator; verified green (`:app:assembleDebug`, 540 unit tests). Kept as a pointer because the controls and measurement traps generalize to any future generated corpus: `docs/chat-v2/kotlin-codegen-compile-gate.md`.
- **MLS init IS wired into auth:** `AuthRepository.initializeMLSCore()` resolves the authenticated session's authoritative `granted_scopes`, DID-document PDS endpoint, and a read-only `com.atproto.space.listSpaces` capability probe before passing `MlsSessionEvidence` to `MlsSdkManager`. Missing or unreachable evidence fails closed and the Labyrinth screen offers a retry; no endpoint, capability, or scope is inferred. Under `ctl #2`, the resolver performs no MLS network calls and creates no SQLite files until the user opts in.
- Release signing fails closed by default: configure all four fields (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) in gitignored `Catbird/keystore.properties` or via `CATBIRD_RELEASE_STORE_FILE`, `CATBIRD_RELEASE_STORE_PASSWORD`, `CATBIRD_RELEASE_KEY_ALIAS`, and `CATBIRD_RELEASE_KEY_PASSWORD` environment variables. For local-only testing, pass `-PcatbirdAllowDebugReleaseSigning=true` (uses `~/.android/debug.keystore`; never ship). CI can pass `-PcatbirdRequireReleaseSigning=true` (or `CATBIRD_REQUIRE_RELEASE_SIGNING=true`) to fail at configuration time if production credentials are missing.
- Firebase/FCM is optional and injected via `~/.gradle/gradle.properties` or env (`CATBIRD_FIREBASE_*` BuildConfig fields); absent config is tolerated.
- `:petrel-kotlin` is a cross-repo include — regenerate it in the Petrel repo (`cd Petrel && python run.py ... --language both`); never hand-edit generated ATProto types.

## Coding Style

- Kotlin 2.x, **4-space indent**, `kotlin.code.style=official` (`ktlint_code_style = ktlint_official` in `.editorconfig`). Prefer `val` and immutable data classes; explicit return types on public APIs. Enforced via `ktlintCheck` / `ktlintFormat`, `detekt` (`config/detekt/detekt.yml`, forbidding `android.util.Log`), strict Android Lint (`lint.xml` + `lint-baseline.xml`), and `.githooks/pre-commit`.
- Organize UI by feature; keep entry composables stateless, drive state through Hilt-injected ViewModels.
- Resource names lowercase-with-underscores (`ic_`, `img_`, `bg_`); layout IDs camelCase. Dependency versions live in `gradle/libs.versions.toml`.
- Use Timber for logging; reserve `android.util.Log` for early bring-up only.
- Commits: Conventional Commits (`feat:`, `fix:`, `chore:`, `docs:`), imperative present tense.
