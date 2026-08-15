# Catbird Android

Native Android client for [Bluesky](https://bsky.app) with end-to-end encrypted MLS group chat. Part of the Catbird+Petrel workspace; sibling of the iOS client (`Catbird/`), the Rust MLS core (`catbird-mls/`), and the delivery service (`mls-ds/`).

## Modules

| Module | Path | Purpose |
|---|---|---|
| `:app` | `app/` | Compose UI, ViewModels, Hilt DI, MLS platform layer, Room+SQLCipher storage |
| `:mlsffi` | `mlsffi/` | UniFFI Kotlin bindings + `libcatbird_mls.so` for the Rust `catbird-mls` crate |
| `:petrel-kotlin` | `../../Petrel/kotlin` (cross-repo include) | Generated AT Protocol SDK (`app.bsky`, `com.atproto`, `chat.bsky`) |
| `:petrel-catbird-kotlin` | `../../PetrelCatbird/kotlin` (cross-repo include) | Generated Catbird lexicons (`blue.catbird.*`, MLS chat types) |

## Build

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew :app:compileDebugKotlin   # build
JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew :app:testDebugUnitTest    # tests
./gradlew :app:installDebug                                                   # deploy to device/emulator
```

Generated code (Petrel modules, `mlsffi/src/main/kotlin/blue/catbird/mls/catbird_mls.kt`) is never hand-edited — regenerate from lexicons / the Rust crate. See `CLAUDE.md` for the full contributor rules, architecture notes, and known issues.
