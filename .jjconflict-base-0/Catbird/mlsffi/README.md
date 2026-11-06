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

**Status (2026-11-06):** the tracked complete four-ABI bundle is the unsealed Task 4 R3 candidate built from exact `catbird-mls@f609cd3413eff8dc291f25e607290627c16c4a0e`, `catbird-atproto@971fd048b4ab2128b8d5b2c35f1be7885abfa1ce` and `labyrinth@276c0972a05eb96f87509e8916e0e51ac46ac154`. The schema-2 build receipt records build ID `74cbaf8c-c2ac-4704-bdff-98f05d6c8af7` and input identity `76c245d1653583a221299d921f033463452f2b4c09e0c165395fe362b65a50c2`; `native-packaged-manifest.json` records the stripped outputs and verifies as a complete bundle. This candidate is neither sealed nor release-qualified.

For a diagnostic partial ABI build, call `catbird-mls/build-android.sh --abi arm64-v8a --no-sync-android-module` directly. The packaged wrapper rejects partial builds.

## Validate

```bash
cd ..
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :mlsffi:assembleDebug
```
