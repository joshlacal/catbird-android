# mlsffi

`android/Catbird/mlsffi` is a generated Android wrapper around the shared `catbird-mls` Rust crate (OpenMLS `0.10.0-rc.1` hybrid post-quantum ciphersuite `0x0010` `MLKEM768X25519`, Partridge `blue.catbird.partridge.*` encrypted message-history backups, and encrypted Circles crypto).

## Canonical source

- Rust / UniFFI source of truth: `../../../catbird-mls`
- Kotlin package emitted by UniFFI: `blue.catbird.mls`
- Native library packaged into this module: `libcatbird_mls.so` (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`)

Do not hand-edit `src/main/kotlin/blue/catbird/mls/catbird_mls.kt` or `src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt`. Regenerate them from the Rust crate instead.

## Regenerate artifacts

```bash
CMAKE_POLICY_VERSION_MINIMUM=3.5 ./regenerate.sh
```

That command builds all four ABIs and the UniFFI Kotlin bindings with `catbird-mls/build-android.sh` (Cargo feature `labyrinth` enabling Partridge backup/recovery support; never `sim`), verifies the build receipt, strips debug info, applies the Kotlin exception-field compatibility patch (`patch_clean_chat_bindings.py`), records `native-packaged-manifest.json`, and runs `emit-contract-version.sh` to write `src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt` (source revision, bindings SHA-256, per-ABI sizes and hashes). The public repository tracks the bindings, contract constant, and both receipts.

In Gradle, `:mlsffi:verifyMlsJniBundle` (`mlsffi/build.gradle.kts`) runs automatically before every `merge*JniLibFolders` task (and explicitly in CI) to verify that all four `src/main/jniLibs/<abi>/libcatbird_mls.so` binaries and `src/main/kotlin/blue/catbird/mls/catbird_mls.kt` match the exact byte lengths and SHA-256 digests recorded in `native-packaged-manifest.json`.

Checkpoint source changes in the Rust and Android repositories (and update `../sibling-repos.lock.json` if sibling revisions moved) before regenerating. The wrapper uses the Rust checkout's pinned toolchain (`scripts/rust-env.sh` when present) and locked dependency graph. Set `CATBIRD_MLS_DIR` to an isolated checkout when needed; the same path supplies the binary, bindings, and source contract version. Export `CMAKE_POLICY_VERSION_MINIMUM=3.5` if CMake 4.x rejects a native dependency (such as `audiopus_sys`).

`native-build-manifest.json` records the source revision, source and lock hashes, UniFFI version, NDK tools, packaging scripts, and the four fresh ABI outputs. `native-packaged-manifest.json` links to that receipt and records the stripped libraries and final Kotlin bytes. Modified source/scripts, missing outputs, partial ABI bundles, and mismatched output hashes fail validation. The contract emitter accepts only a verified complete bundle inside a regeneration invocation. These receipts establish artifact provenance; actual device tests establish runtime behavior.

### Prebuilt bundle (CI and fresh checkouts)

`mls_jni_bundle.py` installs or packages the four stripped `.so` libraries without rebuilding Rust. The committed `native-packaged-manifest.json` is the trust anchor: nothing is installed unless every file matches its recorded byte size and SHA-256 digest.

```bash
python3 mls_jni_bundle.py fetch              # download GitHub Release mls-jni-<build_id> and install verified libs (no-op if already valid)
python3 mls_jni_bundle.py verify             # verify installed libs against native-packaged-manifest.json
python3 mls_jni_bundle.py pack --out <dir>   # maintainer, after regenerate.sh: write the deterministic bundle and print the gh release command
```

Each regeneration writes a new `build_id` into `native-packaged-manifest.json`, so you must publish the corresponding `mls-jni-<build_id>` GitHub Release asset (`gh release create ... --repo joshlacal/catbird-android`) before CI's `.github/actions/provision-mls-jnilibs` step can pass. `pack` never publishes automatically.

For an offline source check in `android/Catbird/mlsffi`, run the following before building the native libraries.

```bash
python3 ../scripts/verify-ci-dependencies.py checkouts --strict
python3 manifest_paths.py check --sources
```

The first command checks the sibling commits against the lock. The second compares the recorded SDK revision to that lock and hashes the path-package files listed in the two receipts. It accepts inherited workspace files such as `../Cargo.lock` within a sibling. It needs neither Cargo nor the Android SDK. Use the full verification below for newly added files, resolved features, build tools, and the resulting libraries.

Verify the locally generated bundle and receipt path portability:

```bash
CMAKE_POLICY_VERSION_MINIMUM=3.5 python3 manifest_paths.py check --verify
```

The receipts record input locations relative to the workspace root (the directory holding `android/` and sibling `catbird-mls/`), and NDK tools as `<android-sdk>/…`; `regenerate.sh` rewrites absolute paths accordingly (`manifest_paths.py relativize`). `check` fails on any absolute path, home directory, or retired scratch-checkout name, and `--verify` expands the recorded inputs and runs `catbird-mls/scripts/native-artifact-manifest.py verify-android` against them for both receipts.

### Reproduce the Petrel-backed bundle

The Android [sibling lockfile](../sibling-repos.lock.json) identifies the exact `Petrel`, `PetrelCatbird`, `catbird-mls`, `catbird-atproto`, and `labyrinth` (the Rust repository backing Partridge `blue.catbird.partridge.*` archives) revisions for this checkout. From the Gradle project root (`android/Catbird`), a fresh standalone environment can prepare all native siblings with `python3 scripts/checkout-siblings.py --workspace-root ../.. --profile native`. In a shared development workspace, verify sibling revisions with `./gradlew :verifySiblingPins -PcatbirdStrictSiblingPins=true` before building.

Use the NDK and Rust versions recorded in `sibling-repos.lock.json`. The [native build receipt](native-build-manifest.json) identifies the compiler, source revision, enabled features, and dependency file hashes for this bundle.

To stage all four ABIs without updating the Android module in place, run `catbird-mls/build-android.sh --no-sync-android-module`.

## Validate

```bash
cd ..
./gradlew :mlsffi:verifyMlsJniBundle :mlsffi:assembleDebug
```

The app instrumentation suite covers encrypted SQLCipher account storage, signed background delivery, encrypted Circle posts, and a post-quantum Partridge (`blue.catbird.partridge.*`) device-pairing round trip. The fixture guide explains the host/Android test-fixture library (`libcatbird_android_fixture`) and how to run each suite against its intended native library. [Android protocol test library](test-fixture/README.md)
