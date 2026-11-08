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
python3 ../../../catbird-mls/scripts/native-artifact-manifest.py verify-android \
  --manifest native-packaged-manifest.json --root . --require-complete
```

**Status (2026-11-08):** the tracked complete four-ABI bundle is the unsealed Task 4 R4 candidate built from exact `catbird-mls@85d25801a538d82c85d11213d4aafaef213afa58`, `catbird-atproto@49c6fdb00671ffe96e58e3b5ebec7d5e6532f51f` and `labyrinth@f771b9c26558ce6a39ed87c657dc8bd6e331d94a`. The schema-2 build receipt records build ID `b0df2c7c-09ad-4511-ae38-0b50db88d19c` and input identity `3987d62347a651ef8d7863a20e00c5317113f4118385bca728431aa1510c100c`; `native-packaged-manifest.json` records the stripped outputs and verifies as a complete bundle. This candidate is neither sealed nor release-qualified.

For a diagnostic partial ABI build, call `catbird-mls/build-android.sh --abi arm64-v8a --no-sync-android-module` directly. The packaged wrapper rejects partial builds.

## Validate

```bash
cd ..
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :mlsffi:assembleDebug
```
