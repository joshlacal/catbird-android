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

**Status (2026-11-08):** the tracked complete four-ABI bundle is the unsealed Task 4 R4 candidate built from exact `catbird-mls@085e8a7435c2b1c61189040e626b680f7572559f` (R4 signed Space denial), `catbird-atproto@49c6fdb00671ffe96e58e3b5ebec7d5e6532f51f` and `labyrinth@f771b9c26558ce6a39ed87c657dc8bd6e331d94a`. The schema-2 build receipt records build ID `0ae8aef9-94e2-46d7-9bb6-aa728b4a8168` and input identity `a45d3818361a64a53f4899e61c39fe039b829c91db7dfa28e199f08f73a47a65`; `native-packaged-manifest.json` records the stripped outputs and verifies as a complete bundle. This candidate is neither sealed nor release-qualified.

For a diagnostic partial ABI build, call `catbird-mls/build-android.sh --abi arm64-v8a --no-sync-android-module` directly. The packaged wrapper rejects partial builds.

## Validate

```bash
cd ..
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :mlsffi:assembleDebug
```
