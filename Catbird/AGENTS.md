# AGENTS.md — Android (`android/Catbird`)

Canonical instructions for coding agents working in the Catbird Android client (`CLAUDE.md` imports this file). This is the Kotlin 2.x + Jetpack Compose + Material 3 Expressive Bluesky/AT Protocol app with a Rust/UniFFI JNI bridge to `catbird-mls`.

## Build Root (READ FIRST)

**The Gradle project lives at `android/Catbird/`, NOT `android/`.** Always `cd android/Catbird` before running `./gradlew`, and wrap heavy Gradle or Cargo tasks in `ctl run --slot gradle|cargo -- <cmd>` after exporting `CTL_AGENT`. (`android/compose-samples/`, if present locally, is an untracked AOSP reference checkout — ignore it.)

## Overview & Module Structure

- **Application ID:** `blue.catbird` (debug appends `.debug` → `blue.catbird.debug`; launcher `blue.catbird/.MainActivity`).
- **Toolchain & SDKs:** Run Gradle under **Java 21** (targets Java 17 bytecode). Compile SDK `37.2` (`ndkVersion` `30.0.16248370`), Min SDK `26`, Target SDK `35`. Dependencies pinned in [gradle/libs.versions.toml](gradle/libs.versions.toml) (Maven Central resolves via GCS mirror first with CI retry resilience).
- **Stack:** Hilt DI, Room (app data/caches only — Rust owns MLS SQLCipher), WorkManager, Ktor (`petrel-kotlin`), Timber (`android.util.Log` forbidden in production code by Detekt), manual FCM via Nest push gateway, Material 3 Expressive (`MaterialExpressiveTheme`, `MaterialTheme.motionScheme`, `material3-adaptive*`, Lucide icons; see [DESIGN.md](DESIGN.md)).

| Module | Path | Role |
|--------|------|------|
| `:app` | `app/` | Material 3 Expressive Compose UI, ViewModels, Hilt DI, MLS/Partridge layer, Circles UI, Room, services. Packages `arm64-v8a` in debug, all 4 ABIs in release. |
| `:baselineprofile` | `baselineprofile/` | Device benchmarks and ART baseline profile generation. |
| `:mlsffi` | `mlsffi/` | Rust `catbird-mls` UniFFI Kotlin bindings + SHA-256-verified `libcatbird_mls.so` JNI libs + build/packaged receipts. |
| `:petrel-kotlin` | `../../Petrel/kotlin` | Cross-repo ATProto SDK include (`settings.gradle.kts`, paired with `secp256k1-kmp-jni-android` in `:app`) — edit in `Petrel`, never here. |
| `:petrel-ozone-kotlin` | `../../Petrel/kotlin/ozone` | Cross-repo Ozone moderation lexicons include — edit in `Petrel`, never here. |
| `:petrel-catbird-kotlin` | `../../PetrelCatbird/kotlin` | Cross-repo Catbird overlay (`blue.catbird.{chat,partridge,circle}.*`) — edit in `PetrelCatbird`, never here. |

`:app` Kotlin sources live under `app/src/main/kotlin/blue/catbird/` split into `feature/{auth,home,chat,circles,composer,search,profile,thread,notifications,settings}`, `data`, `domain`, `mls`, `services`, `network`, `navigation`, `theme`, `di`, and `util`. Committed Pkl-generated brand tokens live in `app/src/generated/brand/kotlin/` and `app/src/main/assets/brand/tokens.json`.

## Build, Verify & Deploy Commands

Run from `android/Catbird/` (inside `ctl run --slot gradle -- ...` on shared machines):

```bash
# Fetch prebuilt SHA-256-verified MLS JNI libraries matching mlsffi/native-packaged-manifest.json
python3 mlsffi/mls_jni_bundle.py fetch

# CI-equivalent verification gates (.github/workflows/android-ci.yml)
bash scripts/lint-infra.sh                                                 # infra-lint job (actionlint, shellcheck, ruff)
(cd mlsffi && python3 -m unittest discover -s . -p 'test_*.py' -v && python3 manifest_paths.py check)
./gradlew :verifySiblingPins :petrel-kotlin:compileKotlin :petrel-ozone-kotlin:compileKotlin :petrel-catbird-kotlin:compileKotlin
./gradlew :mlsffi:verifyMlsJniBundle :app:verifyLocalizedComposeStrings :app:ktlintCheck :baselineprofile:ktlintCheck :app:detekt :baselineprofile:detekt :mlsffi:assembleDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin :mlsffi:lintDebug :app:lintDebug
./gradlew :mlsffi:verifyMlsJniBundle :app:assembleRelease :app:lintVitalRelease -PcatbirdAllowDebugReleaseSigning=true  # android-r8-release-smoke (CI uses ephemeral keystore + -PcatbirdRequireReleaseSigning=true)
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugNativeUnitTest -PcatbirdEnableNativeTests=true   # host JNA + MlsffiArtifactCoherenceTest (+ Golden50 when CATBIRD_GOLDEN_50_DIR set)
./gradlew :app:connectedAndroidTest                                      # emulator/device UI tests

# Auto-format Kotlin (:app and :baselineprofile; excludes generated :mlsffi and brand sources)
./gradlew :app:ktlintFormat :baselineprofile:ktlintFormat

# Regenerate brand tokens after editing ../../docs/brand/tokens/*.pkl
./gradlew :app:postProcessBrandTokens -PcatbirdRegenerateBrandTokens=true

# Deploy & inspect debug APK on connected device/emulator
./gradlew :app:installDebug
adb shell am start -n blue.catbird.debug/blue.catbird.MainActivity
./scripts/catbird-logs.sh --filter MLSRust
```

### Release Signing & Provenance (`.github/workflows/release-android.yml`)
- Release tasks (`assembleRelease`, `bundleRelease`, `packageRelease`, `signReleaseBundle`) **fail closed** unless all four credentials (`storeFile`, `storePassword`, `keyAlias`, `keyPassword` in gitignored `keystore.properties` or `CATBIRD_RELEASE_*` env vars) exist. Pass `-PcatbirdAllowDebugReleaseSigning=true` only for local `~/.android/debug.keystore` testing (never ship); CI enforces `-PcatbirdRequireReleaseSigning=true`.
- Annotated `v*.*.*` tags gate on reusable `android-ci.yml` + `secret-hygiene.yml`, build signed AAB/APK artifacts in the protected `android-release` environment, verify both signatures (`scripts/verify_release_signatures.py`), emit `SHA256SUMS.txt` + SLSA provenance (`actions/attest-build-provenance`), and publish a GitHub Release. Use `release-android-dry-run.yml` for throwaway-keystore rehearsals.
- Verify local release APK and AAB signatures (checks `apksigner --min-sdk-version 26`, `jarsigner -verify -strict`, and matching certificate SHA-256 digests; pass `--keystore` + `--key-alias` + `--storepass-env` or `--expected-sha256` to pin a specific certificate):
  ```bash
  python3 scripts/verify_release_signatures.py \
    --apk app/build/outputs/apk/release/app-release.apk \
    --aab app/build/outputs/bundle/release/app-release.aab
  ```
- Monotonic `versionCode` (`scripts/derive_release_version.py`): `(X*10000 + Y*100 + Z)*1000 + channel` (`100+N` alpha, `200+N` beta, `300+N` rc, `999` final; `X <= 209`, `Y/Z/N <= 99`).

## Rust JNI Bridge (`:mlsffi`)

`mlsffi/` is **generated** from `../../catbird-mls` (OpenMLS `0.10.0-rc.1`, hybrid PQ suite `0x0010` `MLKEM768X25519`, feature `labyrinth`). Never hand-edit `catbird_mls.kt`, `.so` files, or `CatbirdMlsContractVersion.kt`. `:mlsffi:verifyMlsJniBundle` runs before every `merge*JniLibFolders` task.

After committed/checkpointed changes in `catbird-mls`, `catbird-atproto`, or `labyrinth` (with aligned `sibling-repos.lock.json`):
```bash
(cd mlsffi && CMAKE_POLICY_VERSION_MINIMUM=3.5 ctl run --slot cargo -- ./regenerate.sh)
(cd mlsffi && CMAKE_POLICY_VERSION_MINIMUM=3.5 python3 manifest_paths.py check --verify)
ctl run --slot gradle -- ./gradlew :mlsffi:verifyMlsJniBundle :mlsffi:assembleDebug
(cd mlsffi && python3 mls_jni_bundle.py pack --out /tmp/mls-jni-pack)  # publish mls-jni-<build_id> release asset for CI
```
Every regeneration mints a new `build_id`; publish the `mls-jni-<build_id>` GitHub Release printed by `mls_jni_bundle.py pack` before pushing or CI `.github/actions/provision-mls-jnilibs` will fail. Details: [mlsffi/README.md](mlsffi/README.md).

## Architecture (Compose + MLS + Partridge + Circles)

- **UI, Accessibility & Reduce Motion ([DESIGN.md](DESIGN.md)):** Material 3 Expressive (`MaterialExpressiveTheme`, `CatbirdMotionTransitions` honoring `reduceMotion` with pure crossfade + `sizeTransform = null`), Light/Dim/True Black themes, high contrast (4.5:1 text / 3:1 control boundaries). Reserve `>= 48 x 48 dp` (`minimumInteractiveComponentSize()`) with `>= 8 dp` gutters on all interactive controls (including compact `320dp` `2x`). Expose **one accessible action per choice row** (`.toggleable`/`.selectable` on the row container; `onCheckedChange = null` / `onClick = null` on inner `Switch`/`RadioButton`).
- **MLS platform layer (`app/.../mls/`):** `MlsSdkManager` owns one UniFFI `CatbirdMlsClient` per account: Spaces gate (`I15`), default-off opt-in (`ctl #2`: zero MLS/Spaces network calls or SQLite files until explicit opt-in), Nest push-gateway registration, invite links, and Partridge backup/restore. `MLSInitializer` drives `I9` (`prepareForBackground()` / `resumeFromBackground()`). `AuthRepository.initializeMLSCore()` passes verified `granted_scopes`, DID-document PDS endpoint, and read-only `com.atproto.space.listSpaces` probe as `MlsSessionEvidence` (missing evidence fails closed).
- **Storage & non-destructive sign-out:** Rust owns `filesDir/catbird-mls/<accountDidHash>.db`, shared with `CatbirdFirebaseMessagingService` (`processPushNotification` under 2 s timeout). Sign-out retains per-account encrypted SQLCipher databases on device, and encrypted MLS chat never silently falls back to unencrypted Bluesky DMs.
- **Partridge cutover & OAuth scopes (`blue.catbird.partridge.*`):** `MlsSdkManager.REQUIRED_SPACES_OAUTH_SCOPES` enforces explicit `space:blue.catbird.partridge.{mailbox,conversation}?...` and create-only `blue.catbird.chat.{device,deviceRevocation}` grants (upgraded via Nest `/auth/upgrade`, with post-OAuth hybrid-PQ QR handoff and `S4` security alerts). Keep synchronized across `catbird-mls`, `nest`, `CatbirdMLSCore`, `catmos`, and Android. (Sibling Rust repo checkout remains `joshlacal/labyrinth` in `sibling-repos.lock.json`.)
- **Circles, Recovery & Push/Anti-Spam:** Opt-in encrypted Circles (`CirclesScreen`, `blue.catbird.circle`) gate on `/auth/upgrade` + capability probe. `AndroidKeyStoreBridge` retains replacement recovery codes until explicit user confirmation (`recoveryNeedsAttention`). FCM wakes register via `blue.catbird.push.registerKey` → `blue.catbird.chat.registerPushGateway`; notifications and feeds enforce Catbird's cloak/spam-label shield, automated-funnel reply sinking, and thread self-URI cycle guards.
- **Auth (`data/auth/`):** Confidential OAuth via Nest gateway (`beginGatewayLogin` in Chrome Custom Tabs → `gatewayHandleCallback`, persisted in `AndroidGatewaySessionStore` + `SessionManager`).

## Coding Style, Testing, Security & Commits

- **Style:** 4-space indent (`ktlint_official`), immutable `val` data classes, explicit public return types, stateless entry composables backed by Hilt ViewModels, lowercase-underscore resources (`ic_`, `img_`, `bg_`).
- **Tests:** JUnit4 + MockK + Robolectric in `app/src/test`; Espresso + Compose UI Test + UiAutomator in `app/src/androidTest`.
- **Secrets:** Never commit `local.properties`, `keystore.properties`, `google-services.json`, `*.keystore`/`*.jks`/`*.p12`, or credentials (`bash scripts/check-secret-hygiene.sh --tracked`).
- **Commits:** Conventional Commits (`feat:`, `fix:`, `chore:`, `docs:`) in imperative present tense via `jj`, followed immediately by `jj new`.
