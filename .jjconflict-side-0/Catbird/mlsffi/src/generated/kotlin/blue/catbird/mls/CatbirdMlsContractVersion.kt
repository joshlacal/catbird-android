// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ 1166cc60
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "1166cc60"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "3b790a21df09e74cd81ddb879181dd2d690989ee8cb4e5f3f70fb9a0704e3e29"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 43418352 a782bfd3ecd5b8892a88e2366f9aee5d48a50a46e6ce7443c222ad57bbad4acd
armeabi-v7a 32398688 9517677711c70bba16776b0f40c2c51731e908c0dcf2c7b7f87a96cf58b54b2a
x86 50429756 59bcd25a341cf1ae1849f7b0cfa6819530f441fbfc494959965f98c190877322
x86_64 46788320 9e6528d6c4dbadbcf6c952c11b3e8960347a5e173f265482b2fbe62d21bb26e7
"""
