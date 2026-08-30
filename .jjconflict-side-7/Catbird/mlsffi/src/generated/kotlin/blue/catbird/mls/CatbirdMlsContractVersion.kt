// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ b5fd63ac
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = 3

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "b5fd63ac"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "8b118c61cfaad8152ff1db5bc49771e4f4073fb0ad43a1e2eed5059f8edc126a"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
arm64-v8a 35816632 e011c2ce30502b11c8af2c115c0e5b7ee64d48b1adcb7956a11b85642e63d4c3
armeabi-v7a 26496888 3d46542ba518bc84c0e0fb8108a87b8996a244788621ba3d569bdbedc0e13319
x86 40338292 6506a5a17a5e8c917fb1e289a3027abb330ff0b01bd457d5f6e4c88d28ae2208
x86_64 38192816 05bbb562efea129cbc1ffdd026e629bda003b22e5e176d27216d2db38a5a9d99
"""
