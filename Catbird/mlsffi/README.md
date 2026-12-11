# mlsffi

`android/Catbird/mlsffi` is a generated Android wrapper around the shared `catbird-mls` Rust crate.

## Canonical source

- Rust / UniFFI source of truth: `../../../catbird-mls`
- Kotlin package emitted by UniFFI: `blue.catbird.mls`
- Native library packaged into this module: `libcatbird_mls.so`

Do not hand-edit `src/main/kotlin/blue/catbird/mls/catbird_mls.kt`. Regenerate it from the Rust crate instead.

## Regenerate artifacts

```bash
CMAKE_POLICY_VERSION_MINIMUM=3.5 ./regenerate.sh
```

That command builds all four ABIs and the UniFFI Kotlin bindings with `catbird-mls/build-android.sh` (features `labyrinth`; never `sim`), verifies the build receipt, strips debug info, applies the Kotlin exception-field compatibility patch (`patch_clean_chat_bindings.py`), records the packaged receipt, and finally runs `emit-contract-version.sh` to write `src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt` (source revision, bindings SHA-256, per-ABI sizes and hashes). The public repository tracks the bindings, contract constant and both receipts. Gradle verifies each locally generated JNI library against its packaged digest before packaging.

Checkpoint source changes in the Rust and Android repositories before regenerating. The wrapper uses the Rust checkout's pinned toolchain (`scripts/rust-env.sh` when present) and locked dependency graph. Set `CATBIRD_MLS_DIR` to an isolated checkout when needed; the same path supplies the binary, bindings, and source contract version. Export `CMAKE_POLICY_VERSION_MINIMUM=3.5` if CMake 4.x rejects a native dependency.

`native-build-manifest.json` records the source revision, source and lock hashes, UniFFI version, NDK tools, packaging scripts, and the four fresh ABI outputs. `native-packaged-manifest.json` links to that receipt and records the stripped libraries and final Kotlin bytes. Modified source/scripts, missing outputs, partial ABI bundles, and mismatched output hashes fail validation. The contract emitter accepts only a verified complete bundle inside a regeneration invocation. These receipts establish artifact provenance; actual device tests establish runtime behavior.

### Prebuilt bundle (CI and fresh checkouts)

`mls_jni_bundle.py` moves the four stripped libraries without rebuilding Rust. The committed `native-packaged-manifest.json` is the trust anchor: nothing is installed unless every file matches its recorded size and SHA-256.

```bash
python3 mls_jni_bundle.py fetch    # download release mls-jni-<build_id> and install verified libs (no-op if already installed)
python3 mls_jni_bundle.py verify   # check installed libs against the manifest
python3 mls_jni_bundle.py pack --out <dir>   # maintainer, after regenerate.sh: write the deterministic bundle and print the gh release command
```

Each regen writes a new `build_id`, so it needs a new bundle release before CI (`.github/actions/provision-mls-jnilibs`) can pass. `pack` never publishes.

Verify the locally generated bundle:

```bash
CMAKE_POLICY_VERSION_MINIMUM=3.5 python3 manifest_paths.py check --verify
```

The receipts record input locations relative to the workspace root (the directory holding `android/` and the sibling `catbird-mls/`), and NDK tools as `<android-sdk>/…`; `regenerate.sh` rewrites the generator's absolute paths that way (`manifest_paths.py relativize`). `check` fails on any absolute path, home directory or retired scratch-checkout name, and `--verify` expands the recorded inputs and runs `catbird-mls/scripts/native-artifact-manifest.py verify-android` against them for both receipts.

### Reproduce the Petrel-backed bundle

The Android [sibling lockfile](../sibling-repos.lock.json) identifies the exact Petrel, PetrelCatbird, catbird-mls, catbird-atproto and labyrinth revisions for this checkout. From the Gradle project root, a fresh standalone environment can prepare these with `python3 scripts/checkout-siblings.py --workspace-root ../.. --profile native`. In a shared development workspace, compare the existing siblings with the lockfile before building.

Use the NDK and Rust versions recorded in the lockfile. The [native build receipt](native-build-manifest.json) identifies the compiler, source revision, enabled features and dependency file hashes for this bundle. After regenerating, use the packaged receipt to verify the stripped libraries and Kotlin bindings.

To stage all four ABIs without updating the app, use `catbird-mls/build-android.sh --no-sync-android-module`.

## Validate

```bash
cd ..
./gradlew :mlsffi:assembleDebug
```

The app instrumentation suite covers encrypted account storage, signed background delivery, and a post-quantum Labyrinth pairing round trip. The fixture guide explains the second SDK checkout and how to run each test against its intended native library. [Android protocol test library](test-fixture/README.md)
