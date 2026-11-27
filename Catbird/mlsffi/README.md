# mlsffi

`android/Catbird/mlsffi` is a generated Android wrapper around the shared `catbird-mls` Rust crate.

## Canonical source

- Rust / UniFFI source of truth: `../../../catbird-mls`
- Kotlin package emitted by UniFFI: `blue.catbird.mls`
- Native library packaged into this module: `libcatbird_mls.so`

Do not hand-edit `src/main/kotlin/blue/catbird/mls/catbird_mls.kt`. Regenerate it from the Rust crate instead.

## Regenerate artifacts

```bash
./regenerate.sh
```

That command builds all four ABIs and the UniFFI Kotlin bindings with `catbird-mls/build-android.sh` (features `labyrinth`; never `sim`), verifies the build receipt, strips debug info, applies the Kotlin exception-field compatibility patch (`patch_clean_chat_bindings.py`), records the packaged receipt, and finally runs `emit-contract-version.sh` to write `src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt` (source revision, bindings SHA-256, per-ABI sizes and hashes). The libraries, bindings, contract constant and both receipts are tracked; regenerate them together, never copy them piecemeal.

Checkpoint source changes in the Rust and Android repositories before regenerating. The wrapper uses the Rust checkout's pinned toolchain (`scripts/rust-env.sh` when present) and locked dependency graph. Set `CATBIRD_MLS_DIR` to an isolated checkout when needed; the same path supplies the binary, bindings, and source contract version. Export `CMAKE_POLICY_VERSION_MINIMUM=3.5` if CMake 4.x rejects a native dependency.

`native-build-manifest.json` records the source revision, source and lock hashes, UniFFI version, NDK tools, packaging scripts, and the four fresh ABI outputs. `native-packaged-manifest.json` links to that receipt and records the stripped libraries and final Kotlin bytes. Modified source/scripts, missing outputs, partial ABI bundles, and mismatched output hashes fail validation. The contract emitter accepts only a verified complete bundle inside a regeneration invocation. These receipts establish artifact provenance; actual device tests establish runtime behavior.

Verify the tracked bundle without rebuilding:

```bash
python3 manifest_paths.py check --verify
```

The receipts record input locations relative to the workspace root (the directory holding `android/` and the sibling `catbird-mls/`), and NDK tools as `<android-sdk>/…`; `regenerate.sh` rewrites the generator's absolute paths that way (`manifest_paths.py relativize`). `check` fails on any absolute path, home directory or retired scratch-checkout name, and `--verify` expands the recorded inputs and runs `catbird-mls/scripts/native-artifact-manifest.py verify-android` against them for both receipts.

### Reproduce the Petrel-backed bundle

Use the following sibling source revisions with the wrapper above. The build uses Android NDK `30.0.16248370`, Rust `1.99.1`, and the native SDK’s committed Cargo lockfile.

| Checkout | Revision |
| --- | --- |
| catbird-mls | `ae1f1a1605912e0d4c8287aaac299f167ef0ee45` |
| Petrel | `76bf7c8beb83fbb861183d04948fa5a061698772` |
| PetrelCatbird | `7658265cdc4eebd6cbb37b30fc1f385892168b19` |
| catbird-atproto | `aed64f2c6decd58696f482b9d024dafc407d3aa2` |
| labyrinth | `9e457eff07373969de4240b849a900e46d42a122` |

The linked receipts record the four packaged libraries, their Kotlin bindings, and the build inputs for the federated Android app. The runtime crate graph uses Petrel Rust.

For a diagnostic partial ABI build, call `catbird-mls/build-android.sh --abi arm64-v8a --no-sync-android-module` directly. The packaged wrapper rejects partial builds.

## Validate

```bash
cd ..
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :mlsffi:assembleDebug
```
